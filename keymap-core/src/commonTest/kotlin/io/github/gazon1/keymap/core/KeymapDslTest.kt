package io.github.gazon1.keymap.core

import io.github.gazon1.keymap.core.dsl.BindingSpec
import io.github.gazon1.keymap.core.dsl.KeymapSpec
import io.github.gazon1.keymap.core.dsl.ScopeSpec
import io.github.gazon1.keymap.core.dsl.keymap
import io.github.gazon1.keymap.core.dsl.keymapDraft
import io.github.gazon1.keymap.core.dsl.keymapFrom
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertFailsWith

class KeymapDslTest {
    private val defaults = keymap(prefixTimeoutMillis = 500) {
        scope("global") {
            bind("Ctrl+K", action = "tasks.create")
            bind("Space", action = "help.open")

            sequence("Space") {
                bind("t c", action = "tasks.complete")
            }
        }

        scope("task-list", parent = "global") {
            bind("Enter", action = "tasks.edit")
        }
    }

    @Test
    fun `should build the declared scopes and bindings`() {
        defaults.scopes.map { it.id.value } shouldContainExactly listOf("global", "task-list")
        defaults.scopes.first().bindings.map { it.sequence.toNotation() } shouldContainExactly
            listOf("Ctrl+K", "Space", "Space t c")
        defaults.scopes.first().bindings.map { it.actionId.value } shouldContainExactly
            listOf("tasks.create", "help.open", "tasks.complete")
        defaults.scopes.last().parentId shouldBe ScopeId("global")
        defaults.prefixTimeoutMillis shouldBe 500
    }

    @Test
    fun `should build the same configuration from runtime data`() {
        val fromData = keymapFrom(
            KeymapSpec(
                prefixTimeoutMillis = 500,
                scopes = listOf(
                    ScopeSpec(
                        id = "global",
                        bindings = listOf(
                            BindingSpec.ByNotation("Ctrl+K", "tasks.create"),
                            BindingSpec.ByNotation("Space", "help.open"),
                            BindingSpec.ByNotation("Space t c", "tasks.complete"),
                        ),
                    ),
                    ScopeSpec(
                        id = "task-list",
                        parent = "global",
                        bindings = listOf(BindingSpec.ByNotation("Enter", "tasks.edit")),
                    ),
                ),
            ),
        )

        fromData.isValid shouldBe true
        fromData.config shouldBe defaults
    }

    @Test
    fun `should report invalid declarations of a draft`() {
        val draft = keymapDraft {
            scope("global") {
                bind("Hyper+K", action = "tasks.create")
                bind("Ctrl+K", action = "")
            }
        }

        draft.isValid shouldBe false
        draft.diagnostics.map { it.kind } shouldContainExactly
            listOf(ConflictKind.INVALID_BINDING, ConflictKind.EMPTY_ACTION_ID)
        draft.config.scopes.single().bindings shouldBe emptyList()
    }

    @Test
    fun `should fail fast on invalid declarations of the strict builder`() {
        assertFailsWith<IllegalArgumentException> {
            keymap {
                scope("global") {
                    bind("Hyper+K", action = "tasks.create")
                }
            }
        }
    }

    @Test
    fun `should fail fast on a duplicate scope declaration`() {
        assertFailsWith<IllegalArgumentException> {
            keymap {
                scope("global") {
                    bind("Ctrl+K", action = "tasks.create")
                }
                scope("global") {
                    bind("Ctrl+J", action = "tasks.open")
                }
            }
        }
    }

    @Test
    fun `should report a duplicate scope declaration of a draft and keep the first one`() {
        val draft = keymapDraft {
            scope("global") {
                bind("Ctrl+K", action = "tasks.create")
            }
            scope("global") {
                bind("Ctrl+J", action = "tasks.open")
            }
        }

        draft.isValid shouldBe false
        draft.diagnostics.map { it.kind } shouldContainExactly listOf(ConflictKind.INVALID_SCOPE_TREE)
        draft.config.scopes.single().bindings.map { it.actionId.value } shouldContainExactly
            listOf("tasks.create")
    }

    @Test
    fun `should not merge a repeated scope declaration with another parent`() {
        val draft = keymapDraft {
            scope("global") {
                bind("Ctrl+K", action = "tasks.create")
            }
            scope("child", parent = "global") {
                bind("Enter", action = "tasks.edit")
            }
            scope("global", parent = "child") {
                bind("Ctrl+J", action = "tasks.open")
            }
        }

        draft.isValid shouldBe false
        draft.config.scope(ScopeId("global"))?.parentId shouldBe null
        draft.config.scope(ScopeId("global"))?.bindings?.map { it.actionId.value } shouldContainExactly
            listOf("tasks.create")
        draft.config.scope(ScopeId("child"))?.parentId shouldBe ScopeId("global")
    }

    @Test
    fun `should report duplicate scope ids of a specification`() {
        val draft = keymapFrom(
            KeymapSpec(
                scopes = listOf(
                    ScopeSpec(
                        id = "global",
                        bindings = listOf(BindingSpec.ByNotation("Ctrl+K", "tasks.create")),
                    ),
                    ScopeSpec(
                        id = "global",
                        bindings = listOf(BindingSpec.ByNotation("Ctrl+J", "tasks.open")),
                    ),
                ),
            ),
        )

        draft.isValid shouldBe false
        draft.diagnostics.map { it.kind } shouldContainExactly listOf(ConflictKind.INVALID_SCOPE_TREE)
        draft.config.scopes.single().bindings.map { it.actionId.value } shouldContainExactly
            listOf("tasks.create")
    }
}
