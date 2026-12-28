package io.github.gazon1.keymap.consumer

import androidx.compose.ui.Modifier
import io.github.gazon1.keymap.compose.keymapHandler
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.dsl.keymap

public fun jitpackConsumerSmoke(): Modifier {
    val config = keymap {
        scope("global") {
            bind("Ctrl+K", action = "tasks.create")
        }
    }
    val runtime = DefaultKeymapRuntime(config)
    return Modifier.keymapHandler(
        runtime = runtime,
        scopePath = ScopePath(listOf(ScopeId("global"))),
        context = ContextId("jitpack-consumer"),
        onAction = {},
    )
}
