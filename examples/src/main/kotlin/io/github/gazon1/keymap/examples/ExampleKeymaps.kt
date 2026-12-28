package io.github.gazon1.keymap.examples

import io.github.gazon1.keymap.core.KeymapConfig
import io.github.gazon1.keymap.core.dsl.keymap

/**
 * Built-in defaults of the example application.
 *
 * The declarations use the declarative DSL, but they describe nothing but key
 * strokes and opaque action identifiers: the application decides what
 * "tasks.create" means.
 */
val defaultKeymap: KeymapConfig =
    keymap(prefixTimeoutMillis = 500) {
        scope("global") {
            bind("Ctrl+K", action = "tasks.create")
            bind("Ctrl+Shift+K", action = "tasks.createAll")
            bind("Space", action = "help.open")

            sequence("Space") {
                bind("t c", action = "tasks.complete")
                bind("t d", action = "tasks.delete")
            }
        }

        scope("task-list", parent = "global") {
            bind("Enter", action = "tasks.edit")

            sequence("g") {
                bind("n", action = "tasks.new")
                bind("d", action = "tasks.duplicate")
            }
        }
    }

/**
 * A minimal keymap with one chord and one nested scope.
 *
 * The chord belongs to the root scope, so it stays available in every nested
 * scope, while the nested scope declares its own binding.
 */
val minimalKeymap: KeymapConfig =
    keymap {
        scope("global") {
            bind("Ctrl+S", action = "app.save")
        }

        scope("task-list", parent = "global") {
            bind("Enter", action = "tasks.edit")
        }
    }
