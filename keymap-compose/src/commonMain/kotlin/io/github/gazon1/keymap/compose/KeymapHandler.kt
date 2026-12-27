package io.github.gazon1.keymap.compose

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
import androidx.compose.ui.platform.debugInspectorInfo
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.InputEventId
import io.github.gazon1.keymap.core.KeyId
import io.github.gazon1.keymap.core.KeyInput
import io.github.gazon1.keymap.core.KeyStroke
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.Modifier as KeyModifier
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
 * Pending sequences are cancelled when the modifier leaves the composition.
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

    DisposableEffect(bridge) {
        bridge.bind(
            onAction = { actionId -> currentOnAction(actionId) },
            nowMillis = { currentNowMillis() },
        )
        onDispose { bridge.detach() }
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
 * Adapter between the Compose key events and the keymap runtime.
 *
 * The bridge owns the state of one attachment: the identifier of the last
 * submitted event, the keys that are currently held down, and the job that
 * resolves an expired pending sequence.
 *
 * @param runtime runtime that resolves the key events.
 */
internal class KeymapEventBridge(private val runtime: KeymapRuntime) {
    private var lastEventId: Long = 0L
    private var timeoutJob: Job? = null
    private var detached: Boolean = false
    private var context: ContextId? = null
    private val pressedKeys: MutableSet<Key> = mutableSetOf()
    private var onAction: (ActionId) -> Unit = {}
    private var nowMillis: () -> Long = { 0L }

    /**
     * Binds the callbacks of the host.
     *
     * The bridge keeps the callbacks instead of a snapshot of them, so a
     * timeout that is already scheduled calls the callback that is current
     * when it fires.
     *
     * @param onAction callback of a resolved action.
     * @param nowMillis provider of the current monotonic time in milliseconds.
     */
    fun bind(
        onAction: (ActionId) -> Unit,
        nowMillis: () -> Long,
    ) {
        this.onAction = onAction
        this.nowMillis = nowMillis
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
        if (this.context != null && this.context != context) {
            pressedKeys.clear()
        }
        this.context = context
        if (!pressedKeys.add(key)) {
            // The key is already held down, so the event is an auto repeat. It
            // neither advances a sequence nor cancels a pending timeout.
            return false
        }
        val stroke = stroke ?: return false

        val now = nowMillis()
        // An expired sequence is resolved before the new event is processed: the
        // fallback of the expired sequence is dispatched first, and the new
        // event is processed against an empty sequence state.
        dispatchTimeout(runtime.advanceTime(now))
        val result = runtime.process(
            input = KeyInput(eventId = nextEventId(), stroke = stroke),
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
        cancelTimeout()
        pressedKeys.clear()
        runtime.cancel()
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
            scheduleTimeout(result.deadlineMillis, scope)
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
        deadlineMillis: Long,
        scope: CoroutineScope,
    ) {
        cancelTimeout()
        val delayMillis = (deadlineMillis - nowMillis()).coerceAtLeast(0L)
        timeoutJob = scope.launch {
            delay(delayMillis)
            timeoutJob = null
            dispatchTimeout(runtime.advanceTime(nowMillis()))
        }
    }

    private fun dispatchTimeout(result: KeymapResult) {
        when (result) {
            is KeymapResult.Resolved -> onAction(result.actionId)
            is KeymapResult.Cancelled -> result.fallbackActionId?.let(onAction)
            else -> Unit
        }
    }

    private fun keepsPending(result: KeymapResult): Boolean = when (effectiveResult(result)) {
        is KeymapResult.Pending -> true
        is KeymapResult.InvalidInput -> true
        else -> false
    }

    private fun effectiveResult(result: KeymapResult): KeymapResult =
        if (result is KeymapResult.ContextChanged) effectiveResult(result.current) else result

    private fun nextEventId(): InputEventId {
        lastEventId += 1
        return InputEventId(lastEventId)
    }
}

/**
 * Translates a Compose key event into a normalized core stroke.
 *
 * @return the normalized stroke, or null when the event does not produce one.
 */
internal fun KeyEvent.toKeyStroke(): KeyStroke? {
    val key = characterKey() ?: return null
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

private fun KeyEvent.characterKey(): KeyId? {
    val codePoint = utf16CodePoint
    if (codePoint > 0) {
        return try {
            KeyId.character(codePoint)
        } catch (error: IllegalArgumentException) {
            null
        }
    }
    return key.toNamedKey()
}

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
