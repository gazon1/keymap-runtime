package io.github.gazon1.keymap.examples

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.gazon1.keymap.compose.keymapHandler
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.ScopePath

/**
 * Attaches the runtime to a Compose subtree.
 *
 * The host supplies the runtime, the active scope path, and the opaque
 * context identity. The adapter never acquires focus, never restores focus,
 * and never decides which action identifier means what: [onAction] is the
 * single place where the application maps action identifiers to behaviour.
 *
 * @param runtime runtime that resolves the key events.
 * @param scopePath root-to-leaf path of the currently active scopes.
 * @param context opaque host context identity.
 * @param onAction invoked with the action identifier resolved by the runtime.
 */
@Composable
fun TaskListScreen(
    runtime: KeymapRuntime,
    scopePath: ScopePath,
    context: ContextId,
    onAction: (ActionId) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .keymapHandler(
                    runtime = runtime,
                    scopePath = scopePath,
                    context = context,
                    onAction = onAction,
                ),
    ) {
        BasicText("Focus a text field and press Ctrl+K")
    }
}
