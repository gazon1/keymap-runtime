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
    fun `should reject a binding whose sequence was emptied after construction`() {
        val strokes = mutableListOf(KeyStroke(KeyId.character('k'.code)))
        val sequence = KeySequence(strokes)
        strokes.clear()
        val scope = global.copy(
            bindings = listOf(Binding(sequence, ActionId.of("tasks.create"))),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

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

    @Test
    fun `should order diagnostics by the scope hierarchy and not by the scope id`() {
        val root = ScopeDefinition(
            id = ScopeId("z-root"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
            ),
        )
        val child = ScopeDefinition(
            id = ScopeId("a-child"),
            parentId = ScopeId("z-root"),
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+J"), ActionId.of("tasks.open")),
                Binding(parseKeySequence("Ctrl+J"), ActionId.of("tasks.open")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(root, child)))

        result.diagnostics.map { it.scopeId?.value } shouldContainExactly
            listOf("z-root", "a-child")
    }

    @Test
    fun `should order diagnostics the same way for any order of the scope declarations`() {
        val root = ScopeDefinition(
            id = ScopeId("z-root"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
            ),
        )
        val child = ScopeDefinition(
            id = ScopeId("a-child"),
            parentId = ScopeId("z-root"),
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+J"), ActionId.of("tasks.open")),
                Binding(parseKeySequence("Ctrl+J"), ActionId.of("tasks.open")),
            ),
        )

        val declared = KeymapValidator.validate(KeymapConfig(listOf(root, child))).diagnostics
        val permuted = KeymapValidator.validate(KeymapConfig(listOf(child, root))).diagnostics

        permuted.map { it.scopeId?.value } shouldContainExactly
            listOf("z-root", "a-child")
        permuted shouldBe declared
    }

    @Test
    fun `should order diagnostics of one scope by sequence and then by kind`() {
        val root = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
            ),
        )
        val child = ScopeDefinition(
            id = ScopeId("task-list"),
            parentId = ScopeId("global"),
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.edit")),
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.edit")),
                Binding(parseKeySequence("Ctrl+J"), ActionId.of("tasks.open")),
                Binding(parseKeySequence("Ctrl+J"), ActionId.of("tasks.open")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(root, child)))

        result.diagnostics.map { it.kind } shouldContainExactly listOf(
            ConflictKind.DUPLICATE_SEQUENCE,
            ConflictKind.DUPLICATE_SEQUENCE,
            ConflictKind.SHADOWS_ANCESTOR,
            ConflictKind.SHADOWS_ANCESTOR,
        )
        result.diagnostics.map { it.sequence?.toNotation() } shouldContainExactly listOf(
            "Ctrl+J",
            "Ctrl+K",
            "Ctrl+K",
            "Ctrl+K",
        )
    }

    @Test
    fun `should order diagnostics of an invalid scope tree deterministically`() {
        val first = ScopeDefinition(ScopeId("first"), ScopeId("second"), emptyList())
        val second = ScopeDefinition(ScopeId("second"), ScopeId("first"), emptyList())
        val duplicate = ScopeDefinition(ScopeId("first"), ScopeId("second"), emptyList())
        val otherRoot = ScopeDefinition(ScopeId("other-root"), null, emptyList())
        val scopes = listOf(first, second, duplicate, otherRoot)

        val result = KeymapValidator.validate(KeymapConfig(scopes))
        val permuted = KeymapValidator.validate(KeymapConfig(scopes.reversed()))

        result.isValid shouldBe false
        result.errors.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.INVALID_SCOPE_TREE)
        permuted shouldBe result
        result.diagnostics.map { it.message } shouldBe
            KeymapValidator.validate(KeymapConfig(scopes)).diagnostics.map { it.message }
    }
}
