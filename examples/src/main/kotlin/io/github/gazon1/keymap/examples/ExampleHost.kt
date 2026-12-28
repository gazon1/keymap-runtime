package io.github.gazon1.keymap.examples

import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.InputEventId
import io.github.gazon1.keymap.core.KeyInput
import io.github.gazon1.keymap.core.KeyStroke
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.parseKeySequence

/**
 * Host owned dispatcher that maps opaque action identifiers to behaviour.
 *
 * The library never executes actions: the application owns the mapping.
 */
class ActionDispatcher {
    private val handlers: MutableMap<String, () -> Unit> = mutableMapOf()

    /** Registers the behaviour of an action identifier. */
    fun on(
        action: String,
        handler: () -> Unit,
    ) {
        handlers[action] = handler
    }

    /** Executes the behaviour registered for the action identifier, if any. */
    fun dispatch(action: ActionId) {
        handlers[action.value]?.invoke()
    }
}

/**
 * Minimal host that drives a [KeymapRuntime] the way an application would.
 *
 * The host owns the scope path, the context identity, the clock, and the
 * dispatching of the resolved actions.
 */
class ExampleHost(
    val runtime: KeymapRuntime,
    val dispatcher: ActionDispatcher = ActionDispatcher(),
    scopePath: ScopePath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list"))),
    context: ContextId = ContextId("task-list"),
) {
    /**
     * The active scope path.
     *
     * The host updates it when the active scope changes, for example when the
     * user opens another screen.
     */
    var scopePath: ScopePath = scopePath

    /**
     * The opaque context identity.
     *
     * The host updates it when the effective focus owner changes, so that a
     * pending sequence never crosses two contexts.
     */
    var context: ContextId = context

    private var lastEventId: Long = 0L

    /** Presses a single key stroke written in the compact textual notation. */
    fun press(
        notation: String,
        nowMillis: Long,
    ): KeymapResult {
        val stroke = parseKeySequence(notation).strokes.first()
        return submit(stroke, nowMillis)
    }

    /** Presses a single key stroke. */
    fun submit(
        stroke: KeyStroke,
        nowMillis: Long,
    ): KeymapResult {
        lastEventId += 1
        // The host advances the clock before the event is submitted: an
        // expired sequence is resolved and dispatched first, so the result
        // of the event never depends on the outcome of the expired sequence
        // and the event is never lost.
        dispatch(runtime.advanceTime(nowMillis))
        val result =
            runtime.process(
                input = KeyInput(eventId = InputEventId(lastEventId), stroke = stroke),
                scopePath = scopePath,
                context = context,
                nowMillis = nowMillis,
            )
        dispatch(result)
        return result
    }

    /** Advances the clock, for example to let a pending sequence expire. */
    fun advanceTime(nowMillis: Long): KeymapResult {
        val result = runtime.advanceTime(nowMillis)
        dispatch(result)
        return result
    }

    private fun dispatch(result: KeymapResult) {
        when (result) {
            is KeymapResult.Resolved -> {
                dispatcher.dispatch(result.actionId)
            }

            is KeymapResult.ContextChanged -> {
                result.cancellation.fallbackActionId?.let(dispatcher::dispatch)
                dispatch(result.current)
            }

            is KeymapResult.Cancelled -> {
                result.fallbackActionId?.let(dispatcher::dispatch)
            }

            else -> {
                Unit
            }
        }
    }
}
