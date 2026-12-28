package io.github.gazon1.keymap.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.debugInspectorInfo
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.KeyId
import io.github.gazon1.keymap.core.KeyInput
import io.github.gazon1.keymap.core.KeySequence
import io.github.gazon1.keymap.core.KeyStroke
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.Modifier as KeyModifier
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/**
 * Attaches a [KeymapRuntime] to a Compose subtree.
 *
 * The modifier observes key events in the preview phase, so one physical key
 * press reaches the runtime at most once. Only events that the runtime claims
 * are consumed; every other event stays available to the regular input
 * handling of the subtree.
 *
 * The modifier never acquires, moves, or restores focus. The host owns the
 * active scope path and the context identity, and it decides what an action
 * identifier means.
 *
 * Pending sequences are cancelled when the modifier leaves the composition,
 * when the host publishes a new context identity or scope path, and when the
 * window loses the focus: a window that loses the focus may never deliver the
 * key release of a held key. A composition without a window has no focus
 * state, and the focus is then not tracked at all.
 *
 * @param runtime runtime that resolves the key events.
 * @param scopePath root-to-leaf path of the currently active scopes.
 * @param context opaque host context identity.
 * @param onAction invoked with the action identifier resolved by the runtime.
 * @param nowMillis provider of the current monotonic time in milliseconds.
 * @return modifier that routes key events into the runtime.
 */
public fun Modifier.keymapHandler(
    runtime: KeymapRuntime,
    scopePath: ScopePath,
    context: ContextId,
    onAction: (ActionId) -> Unit,
    nowMillis: () -> Long = ::monotonicNowMillis,
): Modifier = composed(
    inspectorInfo = debugInspectorInfo { name = "keymapHandler" },
) {
    val bridge = remember(runtime) { KeymapEventBridge(runtime) }
    val scope = rememberCoroutineScope()
    val currentOnAction by rememberUpdatedState(onAction)
    val currentNowMillis by rememberUpdatedState(nowMillis)
    val currentContext by rememberUpdatedState(context)
    val currentScopePath by rememberUpdatedState(scopePath)
    // The window focus state is the signal that both supported platforms
    // provide when a key release is lost, for example because the window lost
    // the focus while a key was held down. A composition without a window has
    // no focus state, and the focus is then not tracked at all.
    val windowFocused = currentWindowFocus()

    DisposableEffect(bridge) {
        bridge.bind(
            onAction = { actionId -> currentOnAction(actionId) },
            nowMillis = { currentNowMillis() },
            currentHostState = { KeymapHostState(currentContext, currentScopePath) },
        )
        onDispose { bridge.detach() }
    }

    DisposableEffect(bridge, context, scopePath) {
        bridge.updateHostContext(context, scopePath)
        onDispose { }
    }

    DisposableEffect(bridge, windowFocused) {
        windowFocused?.let { bridge.updateWindowFocus(it) }
        onDispose { }
    }

    onPreviewKeyEvent { event ->
        bridge.handle(event, scopePath, context, scope)
    }
}

/**
 * Current monotonic time in milliseconds.
 *
 * The value is measured against a single mark that is taken when the clock of
 * the process is created, so it never goes backwards and is not related to
 * wall-clock time.
 *
 * @return current monotonic time in milliseconds.
 */
public fun monotonicNowMillis(): Long = ProcessClock.nowMillis()

private val ProcessClock = MonotonicClock(TimeSource.Monotonic)

/**
 * Focus state of the window that hosts the composition.
 *
 * The window information is not available in every composition. The window
 * information of Compose 1.11 is a static composition local whose default
 * value fails with an `IllegalStateException` when nothing provides it, so a
 * composition without a window, for example a preview or a headless
 * composition, fails as soon as the window information is read.
 *
 * The adapter therefore provides a default of its own. A default is used only
 * when no other provider of the window information exists, so a composition
 * with a window keeps the window information of the platform. The default is
 * recognized by its identity and marks a composition that has no window, for
 * which the focus state stays unknown: such a composition must not be
 * treated as a window that lost the focus.
 *
 * @return whether the window has the focus, or null when the composition has
 *   no window at all.
 */
@Composable
internal fun currentWindowFocus(): Boolean? {
    val windowInfo = remember { WindowInfoHolder() }
    CompositionLocalProvider(LocalWindowInfo providesDefault NoWindowInfo) {
        windowInfo.value = LocalWindowInfo.current
    }
    return windowInfo.value.takeIf { it !== NoWindowInfo }?.isWindowFocused
}

/**
 * Holder of the window information of a composition.
 */
private class WindowInfoHolder {
    var value: WindowInfo? = null
}

/**
 * Window information of a composition that has no window.
 *
 * The value is only a marker: it tells the adapter that the composition has
 * no window, so that the focus state stays unknown.
 */
private object NoWindowInfo : WindowInfo {
    override val isWindowFocused: Boolean = false
}

/**
 * Adapter between the Compose key events and the keymap runtime.
 *
 * The bridge owns the state of one attachment: the keys that are currently
 * held down, the host state the pending sequence belongs to, and the job that
 * resolves an expired pending sequence.
 *
 * @param runtime runtime that resolves the key events.
 */
internal class KeymapEventBridge(private val runtime: KeymapRuntime) {
    private var timeoutJob: Job? = null
    private var detached: Boolean = false
    private var hostState: KeymapHostState? = null
    private var hadWindowFocus: Boolean = false
    private val pressedKeys: MutableSet<Key> = mutableSetOf()
    private var onAction: (ActionId) -> Unit = {}
    private var nowMillis: () -> Long = { 0L }
    private var currentHostState: () -> KeymapHostState = { KeymapHostState.UNATTACHED }

    /**
     * Binds the callbacks of the host.
     *
     * The bridge keeps the callbacks instead of a snapshot of them, so a
     * timeout that is already scheduled calls the callback that is current
     * when it fires. The host state is read the same way, so a timeout that
     * fires after the host changed its context does not dispatch the outcome
     * of the abandoned sequence.
     *
     * @param onAction callback of a resolved action.
     * @param nowMillis provider of the current monotonic time in milliseconds.
     * @param currentHostState provider of the host state of the composition.
     */
    fun bind(
        onAction: (ActionId) -> Unit,
        nowMillis: () -> Long,
        currentHostState: () -> KeymapHostState = { KeymapHostState.UNATTACHED },
    ) {
        this.onAction = onAction
        this.nowMillis = nowMillis
        this.currentHostState = currentHostState
    }

    /**
     * Updates the host state the pending sequence belongs to.
     *
     * A pending sequence never survives a change of the context identity or
     * of the scope path, even when no key event arrives after the change. The
     * pending sequence is therefore cancelled as soon as the host state
     * changes, and its outcome is not dispatched.
     *
     * The first update only records the host state: attaching the bridge must
     * not cancel anything. Updating the bridge with the same host state again
     * does nothing.
     *
     * @param context opaque host context identity.
     * @param scopePath root-to-leaf path of the currently active scopes.
     */
    fun updateHostContext(
        context: ContextId,
        scopePath: ScopePath,
    ) {
        val state = KeymapHostState(context, scopePath)
        val previous = hostState
        hostState = state
        if (previous == null || previous == state) {
            return
        }
        resetPendingState()
    }

    /**
     * Updates the focus state of the window the bridge is attached to.
     *
     * A window that loses the focus may never deliver the key release of a
     * held key. The held keys, the pending timeout, and the pending sequence
     * are therefore reset when the window loses the focus, so that a later
     * independent press of the same key is not mistaken for an auto repeat.
     *
     * @param focused whether the window currently has the focus.
     */
    fun updateWindowFocus(focused: Boolean) {
        if (focused) {
            hadWindowFocus = true
            return
        }
        if (!hadWindowFocus) {
            return
        }
        hadWindowFocus = false
        resetPendingState()
    }

    /**
     * Routes one Compose key event into the runtime.
     *
     * @param event observed key event.
     * @param scopePath root-to-leaf path of the currently active scopes.
     * @param context opaque host context identity.
     * @param scope scope that hosts the job of a pending timeout.
     * @return whether the runtime claimed the event.
     */
    fun handle(
        event: KeyEvent,
        scopePath: ScopePath,
        context: ContextId,
        scope: CoroutineScope,
    ): Boolean {
        val stroke = if (event.type == KeyEventType.KeyDown) event.toKeyStroke() else null
        return handleKey(event.type, event.key, stroke, scopePath, context, scope)
    }

    internal fun handleKey(
        type: KeyEventType,
        key: Key,
        stroke: KeyStroke?,
        scopePath: ScopePath,
        context: ContextId,
        scope: CoroutineScope,
    ): Boolean {
        if (detached) {
            // The bridge is detached, so it neither submits events nor
            // schedules a timeout for a host that is already gone.
            return false
        }
        if (type == KeyEventType.KeyUp) {
            pressedKeys.remove(key)
            return false
        }
        if (type != KeyEventType.KeyDown) {
            return false
        }
        val now = nowMillis()
        // A change of the host state cancels the pending sequence before the
        // timeout of that sequence is resolved: the fallback of a sequence
        // that belongs to the previous context must not be dispatched.
        updateHostContext(context, scopePath)
        // An expired sequence is resolved before the new event is processed:
        // the fallback of the expired sequence is dispatched first, and the
        // new event is processed against an empty sequence state.
        dispatchTimeout(runtime.advanceTime(now))
        if (!pressedKeys.add(key)) {
            // The key is already held down, so the event is an auto repeat. It
            // neither advances a sequence nor cancels a pending timeout.
            return false
        }
        val stroke = stroke ?: return false
        val result = runtime.process(
            input = KeyInput(eventId = KeymapEventIds.next(), stroke = stroke),
            scopePath = scopePath,
            context = context,
            nowMillis = now,
        )
        val claimed = dispatch(result, scope)
        if (!keepsPending(result)) {
            cancelTimeout()
        }
        return claimed
    }

    /**
     * Cancels the job of a pending timeout.
     */
    fun cancelTimeout() {
        timeoutJob?.cancel()
        timeoutJob = null
    }

    /**
     * Resets the state that belongs to the abandoned pending sequence.
     *
     * The pending timeout is cancelled, the held keys are forgotten, and the
     * pending sequence of the runtime is cancelled. The outcome of the
     * abandoned sequence is not dispatched.
     */
    private fun resetPendingState() {
        cancelTimeout()
        pressedKeys.clear()
        runtime.cancel()
    }

    /**
     * Detaches the bridge from the runtime.
     *
     * The pending timeout is cancelled and the pending sequence of the runtime
     * is cancelled as well. Detaching twice has no additional effect.
     */
    fun detach() {
        if (detached) {
            return
        }
        detached = true
        resetPendingState()
    }

    internal fun dispatch(
        result: KeymapResult,
        scope: CoroutineScope,
    ): Boolean = when (result) {
        is KeymapResult.Resolved -> {
            onAction(result.actionId)
            true
        }

        is KeymapResult.Pending -> {
            scheduleTimeout(result.sequence, result.deadlineMillis, scope)
            true
        }

        is KeymapResult.ContextChanged -> {
            result.cancellation.fallbackActionId?.let(onAction)
            dispatch(result.current, scope)
        }

        is KeymapResult.Cancelled -> {
            result.fallbackActionId?.let(onAction)
            false
        }

        is KeymapResult.InvalidInput -> false
        KeymapResult.Unmatched -> false
    }

    private fun scheduleTimeout(
        sequence: KeySequence,
        deadlineMillis: Long,
        scope: CoroutineScope,
    ) {
        cancelTimeout()
        val delayMillis = (deadlineMillis - nowMillis()).coerceAtLeast(0L)
        val scheduledHostState = currentHostState()
        timeoutJob = scope.launch {
            delay(delayMillis)
            // The job is finished, so the reference is cleared before the
            // timeout is scheduled again: the new job must not cancel the
            // coroutine that schedules it.
            timeoutJob = null
            if (currentHostState() != scheduledHostState) {
                // The host changed the context or the scope path while the
                // sequence was pending. The pending sequence does not survive
                // the change, so its outcome must not be dispatched.
                runtime.cancel()
                return@launch
            }
            val now = nowMillis()
            if (now < deadlineMillis &&
                runtime.isPending(sequence, deadlineMillis)
            ) {
                // The coroutine woke up before the host clock reached the
                // deadline. The timeout is checked again after the remaining
                // time, so that an early wake up cannot lose the timeout. The
                // deadline stays the same, and the check is only repeated
                // while the runtime still waits for the same sequence. The
                // host clock is monotonic and advances, so the repeated check
                // reaches the deadline.
                scheduleTimeout(sequence, deadlineMillis, scope)
                return@launch
            }
            dispatchTimeout(runtime.advanceTime(now))
        }
    }

    private fun dispatchTimeout(result: KeymapResult) {
        when (result) {
            is KeymapResult.Resolved -> onAction(result.actionId)
            is KeymapResult.Cancelled -> result.fallbackActionId?.let(onAction)
            else -> Unit
        }
    }

}

private fun keepsPending(result: KeymapResult): Boolean = when (effectiveResult(result)) {
    is KeymapResult.Pending -> true
    is KeymapResult.InvalidInput -> true
    else -> false
}

/**
 * Checks whether the runtime still waits for the given sequence.
 *
 * @param sequence sequence the timeout was scheduled for.
 * @param deadlineMillis deadline of the sequence.
 * @return whether the sequence is still pending.
 */
private fun KeymapRuntime.isPending(
    sequence: KeySequence,
    deadlineMillis: Long,
): Boolean {
    val pending = pending ?: return false
    return pending.sequence == sequence && pending.deadlineMillis == deadlineMillis
}

private fun effectiveResult(result: KeymapResult): KeymapResult =
    if (result is KeymapResult.ContextChanged) effectiveResult(result.current) else result

/**
 * Host state a pending sequence belongs to.
 *
 * @property context opaque host context identity.
 * @property scopePath root-to-leaf path of the currently active scopes.
 */
internal data class KeymapHostState(
    val context: ContextId,
    val scopePath: ScopePath,
) {
    companion object {
        /** Host state of a bridge that is not attached to a host yet. */
        val UNATTACHED: KeymapHostState =
            KeymapHostState(ContextId(""), ScopePath(listOf(ScopeId("unattached"))))
    }
}

/**
 * Translates a Compose key event into a normalized core stroke.
 *
 * The identity of the key is the logical symbol that the active layout
 * produces. The platforms report that symbol already modified by the meta
 * keys: a chord with the control key is reported as a control character, for
 * example 0x0B for Ctrl+K, and the named keys are reported as a control
 * character or as a space character. The adapter restores the identity of
 * the key and reports the held modifiers separately, so that a binding that
 * is written with the public notation describes the event of the platform.
 *
 * @return the normalized stroke, or null when the event does not produce one.
 */
internal fun KeyEvent.toKeyStroke(): KeyStroke? {
    val key = logicalKeyId(key, utf16CodePoint, isCtrlPressed) ?: return null
    val modifiers = buildSet {
        if (isCtrlPressed) {
            add(KeyModifier.CTRL)
        }
        if (isAltPressed) {
            add(KeyModifier.ALT)
        }
        if (isShiftPressed) {
            add(KeyModifier.SHIFT)
        }
        if (isMetaPressed) {
            add(KeyModifier.META)
        }
    }
    return KeyStroke(key, modifiers)
}

/**
 * Logical identity of the key of a platform event.
 *
 * The named keys keep their identity on every platform, because the
 * platforms report them as a control character or as a space character. Every
 * other key is identified by the character that the active layout produces.
 * The control modifier encodes a letter as a control character, so the
 * letter is restored before the character is used as the identity.
 *
 * @param key key of the platform event.
 * @param codePoint character that the platform reported for the key.
 * @param ctrlPressed whether the control modifier was held with the key.
 * @return identity of the key, or null when the event describes no character
 *   that a binding can use.
 */
internal fun logicalKeyId(
    key: Key,
    codePoint: Int,
    ctrlPressed: Boolean,
): KeyId? {
    key.toNamedKey()?.let { return it }
    if (codePoint <= 0) {
        return null
    }
    val logicalCodePoint = if (ctrlPressed) codePoint.withoutControlModifier() else codePoint
    if (!logicalCodePoint.isLogicalCharacter()) {
        return null
    }
    return try {
        KeyId.character(logicalCodePoint)
    } catch (error: IllegalArgumentException) {
        null
    }
}

/**
 * Restores the letter that the control modifier encoded.
 *
 * The control characters 0x01..0x1A encode the letters A..Z, so the chord
 * Ctrl+K is reported as 0x0B. Some platforms report the plain letter
 * instead. Both forms describe the same key, and the letter is normalized to
 * its uppercase form, so that the chord has the same identity on every
 * platform.
 */
private fun Int.withoutControlModifier(): Int = when {
    this in CONTROL_LETTER_FIRST..CONTROL_LETTER_LAST ->
        this + (LETTER_A - CONTROL_LETTER_FIRST)

    this in 'a'.code..'z'.code -> this - ('a'.code - LETTER_A)
    else -> this
}

/**
 * Whether the code point describes a character that a binding can use.
 *
 * The control characters and the delete character are reported for keys that
 * produce no character of their own, and they never identify a key.
 */
private fun Int.isLogicalCharacter(): Boolean =
    this >= FIRST_LOGICAL_CHARACTER && this != DELETE_CHARACTER

/** First code point of the control characters that encode a letter. */
private const val CONTROL_LETTER_FIRST = 0x01

/** Last code point of the control characters that encode a letter. */
private const val CONTROL_LETTER_LAST = 0x1A

/** Code point of the letter A. */
private const val LETTER_A = 'A'.code

/** First code point of the characters that a binding can use. */
private const val FIRST_LOGICAL_CHARACTER = 0x20

/** Code point of the delete character. */
private const val DELETE_CHARACTER = 0x7F

private fun Key.toNamedKey(): KeyId? {
    val token = when (this) {
        Key.Enter -> "ENTER"
        Key.Escape -> "ESCAPE"
        Key.Spacebar -> "SPACE"
        Key.Tab -> "TAB"
        Key.Backspace -> "BACKSPACE"
        Key.Delete -> "DELETE"
        Key.Insert -> "INSERT"
        Key.MoveHome -> "HOME"
        Key.MoveEnd -> "END"
        Key.PageUp -> "PAGE_UP"
        Key.PageDown -> "PAGE_DOWN"
        Key.DirectionUp -> "ARROW_UP"
        Key.DirectionDown -> "ARROW_DOWN"
        Key.DirectionLeft -> "ARROW_LEFT"
        Key.DirectionRight -> "ARROW_RIGHT"
        Key.F1 -> "F1"
        Key.F2 -> "F2"
        Key.F3 -> "F3"
        Key.F4 -> "F4"
        Key.F5 -> "F5"
        Key.F6 -> "F6"
        Key.F7 -> "F7"
        Key.F8 -> "F8"
        Key.F9 -> "F9"
        Key.F10 -> "F10"
        Key.F11 -> "F11"
        Key.F12 -> "F12"
        else -> return null
    }
    return KeyId.named(token)
}
