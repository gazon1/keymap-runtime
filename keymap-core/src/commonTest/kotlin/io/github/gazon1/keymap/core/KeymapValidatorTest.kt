package io.github.gazon1.keymap.core

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class KeymapValidatorTest {
    private val global = ScopeDefinition(
        id = ScopeId("global"),
        parentId = null,
        bindings = listOf(
            Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
        ),
    )

    @Test
    fun `should accept a valid configuration`() {
        KeymapValidator.validate(KeymapConfig(listOf(global))).isValid shouldBe true
    }

    @Test
    fun `should reject duplicated sequences in one scope`() {
        val scope = global.copy(
            bindings = global.bindings +
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.other")),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

        result.isValid shouldBe false
        result.errors.map { it.kind } shouldContainExactly listOf(ConflictKind.DUPLICATE_SEQUENCE)
    }

    @Test
    fun `should reject an invalid scope tree`() {
        val orphan = ScopeDefinition(ScopeId("tasks"), ScopeId("missing"), emptyList())
        val twoRoots = ScopeDefinition(ScopeId("other"), null, emptyList())

        val result = KeymapValidator.validate(KeymapConfig(listOf(global, orphan, twoRoots)))

        result.isValid shouldBe false
        result.errors.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.INVALID_SCOPE_TREE)
    }

    @Test
    fun `should reject a non positive prefix timeout`() {
        val result = KeymapValidator.validate(KeymapConfig(listOf(global), prefixTimeoutMillis = 0))

        result.isValid shouldBe false
        result.errors.map { it.kind } shouldContainExactly listOf(ConflictKind.INVALID_BINDING)
    }

    @Test
    fun `should warn about a shadowed ancestor binding`() {
        val child = ScopeDefinition(
            id = ScopeId("task-list"),
            parentId = ScopeId("global"),
            bindings = listOf(Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.edit"))),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(global, child)))

        result.isValid shouldBe true
        result.warnings.map { it.kind } shouldContainExactly listOf(ConflictKind.SHADOWS_ANCESTOR)
    }
}
