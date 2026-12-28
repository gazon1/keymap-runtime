package io.github.gazon1.keymap.compose

import androidx.compose.ui.input.key.KeyEvent
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.ScopePath
import kotlinx.coroutines.CoroutineScope

/**
 * A host for key events that do not come from the Compose focus chain.
 *
 * [keymapHandler] observes the key events of a subtree, and a subtree only
 * sees the events of the focus chain: the node that holds the focus and its
 * ancestors. A window whose last focus owner has gone therefore has no chain
 * at all, and no handler in the tree is ever asked. Hosts that must answer a
 * key press in that situation — a window that reads every key, for example —
 * need an entry point that takes the events of the platform directly.
 *
 * This class is that entry point. It owns the same state as the modifier: the
 * keys that are currently held down, the pending sequence, and the timeout
 * that resolves it. An auto repeat never advances a sequence, a key release is
 * never submitted, and a pending sequence is cancelled when the host state
 * changes or when the host detaches.
 *
 * The host owns the runtime, the active scope path, and the context identity,
 * and it maps the resolved action identifier to the behaviour of the
 * application. This class never executes an action and never moves the focus.
 *
 * @param runtime runtime that resolves the key events.
 * @param scope scope that hosts the job of a pending timeout.
 * @param nowMillis provider of the current monotonic time in milliseconds.
 */
public class KeymapHost(
    runtime: KeymapRuntime,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = ::monotonicNowMillis,
) {
    private val bridge = KeymapEventBridge(runtime)
    private var action: (ActionId) -> Unit = {}

    init {
        bridge.bind(
            onAction = { actionId -> action(actionId) },
            nowMillis = { nowMillis() },
        )
    }

    /**
     * Puts the callback that answers a resolved action.
     *
     * The callback is read when the action is dispatched, not when it is
     * installed, so a host that changes its behaviour keeps answering with
     * the behaviour of the moment.
     *
     * @param handler callback of a resolved action identifier.
     */
    public fun onAction(handler: (ActionId) -> Unit) {
        action = handler
    }

    /**
     * Routes one key event of the platform into the runtime.
     *
     * @param event observed key event.
     * @param scopePath root-to-leaf path of the currently active scopes.
     * @param context opaque host context identity.
     * @return whether the runtime claimed the event. A claimed event belongs
     *   to the runtime and must not be handled again.
     */
    public fun handle(
        event: KeyEvent,
        scopePath: ScopePath,
        context: ContextId,
    ): Boolean = bridge.handle(event, scopePath, context, scope)

    /**
     * Detaches the host from the runtime.
     *
     * The pending timeout is cancelled and the pending sequence of the
     * runtime is cancelled as well. Detaching twice has no additional effect.
     */
    public fun detach() {
        bridge.detach()
    }
}
