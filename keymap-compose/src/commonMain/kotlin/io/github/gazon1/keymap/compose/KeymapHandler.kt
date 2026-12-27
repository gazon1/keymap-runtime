package io.github.gazon1.keymap.compose

import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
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
 * Key-up events only update the bookkeeping of the adapter: they mark a key as
 * released, so that the next key-down of the same key is an initial press and
 * not an auto-repeat. Key-up events are never submitted to the runtime.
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
    // The states are stable across recompositions, so the callbacks that are
    // captured by a scheduled timeout always call the current action and the
    // current clock of the host.
    val currentOnAction = rememberUpdatedState(onAction)
    val currentNowMillis = rememberUpdatedState(nowMillis)

    DisposableEffect(bridge, scopePath, context) {
        onDispose {
            bridge.detach()
        }
    }

    onPreviewKeyEvent { event ->
        bridge.handle(
            event = event.toKeymapInputEvent(),
            scopePath = scopePath,
            context = context,
            onAction = { actionId -> currentOnAction.value(actionId) },
            nowMillis = { currentNowMillis.value() },
            scope = scope,
        )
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
 * A key event of the adapter, independent of the platform event types.
 *
 * @property key platform key of the event.
 * @property codePoint Unicode code point of the produced character, or zero for
 *   a key that does not produce a character.
 * @property modifiers modifiers that were held while the key was produced.
 * @property type phase of the event.
 */
internal data class KeymapInputEvent(
    val key: Key,
    val codePoint: Int,
    val modifiers: Set<KeyModifier>,
    val type: KeyEventType,
)

/**
 * Translates a Compose key event into the neutral event of the adapter.
 *
 * @return the neutral event.
 */
internal fun KeyEvent.toKeymapInputEvent(): KeymapInputEvent =
    KeymapInputEvent(
        key = key,
        codePoint = utf16CodePoint,
        modifiers =
            buildSet {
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
            },
        type = type,
    )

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
    private val pressedKeys: MutableSet<Key> = mutableSetOf()
    private var lastScopePath: ScopePath? = null
    private var lastContext: ContextId? = null

    /**
     * Routes one key event into the runtime.
     *
     * @param event observed key event.
     * @param scopePath root-to-leaf path of the currently active scopes.
     * @param context opaque host context identity.
     * @param onAction callback of a resolved action.
     * @param nowMillis provider of the current monotonic time in milliseconds.
     * @param scope scope that hosts the job of a pending timeout.
     * @return whether the runtime claimed the event.
     */
    fun handle(
        event: KeymapInputEvent,
        scopePath: ScopePath,
        context: ContextId,
        onAction: (ActionId) -> Unit,
        nowMillis: () -> Long,
        scope: CoroutineScope,
    ): Boolean {
        if (scopePath != lastScopePath || context != lastContext) {
            pressedKeys.clear()
            lastScopePath = scopePath
            lastContext = context
        }
        if (event.type == KeyEventType.KeyUp) {
            pressedKeys.remove(event.key)
            return false
        }
        if (event.type != KeyEventType.KeyDown) {
            return false
        }
        val stroke = translateKeyEvent(event) ?: return false
        // A key that is already held down is an auto-repeat. It is submitted
        // with the repeat flag, so the runtime ignores it and does not claim it.
        val isRepeat = !pressedKeys.add(event.key)
        val now = nowMillis()
        // An expired sequence is resolved before the new event is processed, so
        // the fallback of the expired sequence is not lost.
        dispatchTimeout(runtime.advanceTime(now), onAction)
        val result =
            runtime.process(
                input = KeyInput(eventId = nextEventId(), stroke = stroke, isRepeat = isRepeat),
                scopePath = scopePath,
                context = context,
                nowMillis = now,
            )
        val claimed = dispatch(result, onAction, nowMillis, scope)
        if (!keepsPending(result)) {
            cancelTimeout()
        }
        return claimed
    }

    /**
     * Releases the resources of the bridge and cancels the pending sequence.
     *
     * Detaching is repeatable: every call cancels the pending sequence of the
     * runtime. The bridge stays usable after a detach, because the modifier
     * keeps the same bridge when it is recreated for a new scope path or a new
     * context, so a later detach has to clean up the runtime again.
     */
    fun detach() {
        cancelTimeout()
        pressedKeys.clear()
        runtime.cancel()
    }

    /**
     * Cancels the job of a pending timeout.
     */
    fun cancelTimeout() {
        timeoutJob?.cancel()
        timeoutJob = null
    }

    internal fun dispatch(
        result: KeymapResult,
        onAction: (ActionId) -> Unit,
        nowMillis: () -> Long,
        scope: CoroutineScope,
    ): Boolean = when (result) {
        is KeymapResult.Resolved -> {
            onAction(result.actionId)
            true
        }

        is KeymapResult.Pending -> {
            scheduleTimeout(result.deadlineMillis, nowMillis, onAction, scope)
            true
        }

        is KeymapResult.ContextChanged -> {
            result.cancellation.fallbackActionId?.let(onAction)
            dispatch(result.current, onAction, nowMillis, scope)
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
        nowMillis: () -> Long,
        onAction: (ActionId) -> Unit,
        scope: CoroutineScope,
    ) {
        cancelTimeout()
        val delayMillis = (deadlineMillis - nowMillis()).coerceAtLeast(0L)
        timeoutJob = scope.launch {
            delay(delayMillis)
            timeoutJob = null
            dispatchTimeout(runtime.advanceTime(nowMillis()), onAction)
        }
    }

    private fun dispatchTimeout(
        result: KeymapResult,
        onAction: (ActionId) -> Unit,
    ) {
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
 * Translates a key event of the adapter into a normalized core stroke.
 *
 * The platform modifiers are normalized at this boundary: the platform command
 * modifier maps to [KeyModifier.META], and the order of the modifiers is
 * irrelevant.
 *
 * @param event event of the adapter.
 * @return the normalized stroke, or null when the event does not produce one.
 */
internal fun translateKeyEvent(event: KeymapInputEvent): KeyStroke? {
    val key = event.characterKey() ?: return null
    return KeyStroke(key, event.modifiers)
}

private fun KeymapInputEvent.characterKey(): KeyId? {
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
