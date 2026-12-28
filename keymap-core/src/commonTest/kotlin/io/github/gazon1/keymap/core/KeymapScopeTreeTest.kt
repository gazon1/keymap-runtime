package io.github.gazon1.keymap.core

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class KeymapScopeTreeTest {
    private val global = ScopeDefinition(
        id = ScopeId("global"),
        parentId = null,
        bindings = listOf(Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create"))),
    )

    @Test
    fun `should reject a configuration without a root`() {
        val orphan = ScopeDefinition(ScopeId("tasks"), ScopeId("missing"), emptyList())

        val result = KeymapValidator.validate(KeymapConfig(listOf(orphan)))

        result.isValid shouldBe false
        result.errors.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.INVALID_SCOPE_TREE)
    }

    @Test
    fun `should reject several roots`() {
        val secondRoot = ScopeDefinition(ScopeId("other"), null, emptyList())

        val result = KeymapValidator.validate(KeymapConfig(listOf(global, secondRoot)))

        result.isValid shouldBe false
        result.errors.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.INVALID_SCOPE_TREE)
    }

    @Test
    fun `should reject a cycle in the scope tree`() {
        val first = ScopeDefinition(ScopeId("first"), ScopeId("second"), emptyList())
        val second = ScopeDefinition(ScopeId("second"), ScopeId("first"), emptyList())

        val result = KeymapValidator.validate(KeymapConfig(listOf(global, first, second)))

        result.isValid shouldBe false
        result.errors.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.INVALID_SCOPE_TREE)
    }

    @Test
    fun `should reject a duplicated scope id`() {
        val duplicate = ScopeDefinition(ScopeId("global"), null, emptyList())

        val result = KeymapValidator.validate(KeymapConfig(listOf(global, duplicate)))

        result.isValid shouldBe false
        result.errors.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.INVALID_SCOPE_TREE)
    }

    @Test
    fun `should reject a blank scope id`() {
        val blank = ScopeDefinition(ScopeId("  "), null, emptyList())

        val result = KeymapValidator.validate(KeymapConfig(listOf(global, blank)))

        result.isValid shouldBe false
        result.errors.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.INVALID_SCOPE_TREE)
    }

    @Test
    fun `should accept a prefix relationship`() {
        val scope = global.copy(
            bindings =
                global.bindings +
                    Binding(parseKeySequence("Ctrl+K p"), ActionId.of("tasks.createAll")),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

        result.isValid shouldBe true
        result.errors shouldBe emptyList()
        result.warnings.map { it.kind } shouldContainExactly
            listOf(ConflictKind.PREFIX_BINDING)
    }

    @Test
    fun `should report the conflicting actions of a duplicated binding`() {
        val scope = global.copy(
            bindings =
                global.bindings +
                    Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.open")),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

        result.errors.single().message shouldBe
            "Sequence 'Ctrl+K' is bound 2 times in scope 'global' to actions " +
            "tasks.create, tasks.open"
    }
}
