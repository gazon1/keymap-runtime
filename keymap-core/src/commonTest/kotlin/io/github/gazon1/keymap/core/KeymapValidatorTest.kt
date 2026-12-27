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

    @Test
    fun `should warn about a binding that prefixes another binding of the same scope`() {
        val scope = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

        result.isValid shouldBe true
        result.errors.size shouldBe 0
        result.warnings.map { it.kind } shouldContainExactly listOf(ConflictKind.PREFIX_BINDING)
        result.warnings.map { it.severity } shouldContainExactly
            listOf(DiagnosticSeverity.WARNING)
        result.warnings.map { it.scopeId } shouldContainExactly listOf(ScopeId("global"))
        result.warnings.map { it.sequence?.toNotation() } shouldContainExactly listOf("Space")
    }

    @Test
    fun `should warn once per prefixed binding`() {
        val scope = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                Binding(parseKeySequence("Space t"), ActionId.of("tasks.open")),
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
                Binding(parseKeySequence("Space x"), ActionId.of("tasks.cancel")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

        result.warnings.map { it.kind }.distinct() shouldContainExactly
            listOf(ConflictKind.PREFIX_BINDING)
        result.warnings.map { it.sequence?.toNotation() } shouldContainExactly
            listOf("Space", "Space t")
    }

    @Test
    fun `should not warn about sequences without a prefix relation`() {
        val scope = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                Binding(parseKeySequence("Ctrl+J"), ActionId.of("tasks.open")),
                Binding(parseKeySequence("Alt+K"), ActionId.of("tasks.edit")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

        result.isValid shouldBe true
        result.warnings.map { it.kind } shouldContainExactly emptyList<ConflictKind>()
    }

    @Test
    fun `should not report a prefix relation between identical sequences`() {
        val scope = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Space t"), ActionId.of("tasks.open")),
                Binding(parseKeySequence("Space t"), ActionId.of("tasks.edit")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(scope)))

        result.isValid shouldBe false
        result.errors.map { it.kind } shouldContainExactly listOf(ConflictKind.DUPLICATE_SEQUENCE)
        result.warnings.map { it.kind } shouldContainExactly emptyList<ConflictKind>()
    }

    @Test
    fun `should not report a prefix relation between different scopes`() {
        val root = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(Binding(parseKeySequence("Space"), ActionId.of("help.open"))),
        )
        val child = ScopeDefinition(
            id = ScopeId("task-list"),
            parentId = ScopeId("global"),
            bindings = listOf(
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(root, child)))

        result.isValid shouldBe true
        result.warnings.map { it.kind } shouldContainExactly emptyList<ConflictKind>()
    }

    @Test
    fun `should not report a prefix relation between sibling scopes`() {
        val root = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(Binding(parseKeySequence("Space"), ActionId.of("help.open"))),
        )
        val first = ScopeDefinition(
            id = ScopeId("task-list"),
            parentId = ScopeId("global"),
            bindings = listOf(
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            ),
        )
        val second = ScopeDefinition(
            id = ScopeId("settings"),
            parentId = ScopeId("global"),
            bindings = listOf(
                Binding(parseKeySequence("Space t c"), ActionId.of("settings.complete")),
            ),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(root, first, second)))

        result.isValid shouldBe true
        result.warnings.map { it.kind } shouldContainExactly emptyList<ConflictKind>()
    }

    @Test
    fun `should keep the other diagnostics next to a prefix warning`() {
        val root = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.edit")),
                Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            ),
        )
        val child = ScopeDefinition(
            id = ScopeId("task-list"),
            parentId = ScopeId("global"),
            bindings = listOf(Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.editLocal"))),
        )

        val result = KeymapValidator.validate(KeymapConfig(listOf(root, child)))

        result.isValid shouldBe false
        result.errors.map { it.kind } shouldContainExactly listOf(ConflictKind.DUPLICATE_SEQUENCE)
        result.warnings.map { it.kind } shouldContainExactly listOf(
            ConflictKind.PREFIX_BINDING,
            ConflictKind.SHADOWS_ANCESTOR,
        )
        result.warnings.map { it.scopeId?.value } shouldContainExactly listOf("global", "task-list")
    }

    @Test
    fun `should report the prefix warnings the same way for any order of the declarations`() {
        val root = ScopeDefinition(
            id = ScopeId("global"),
            parentId = null,
            bindings = listOf(
                Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
                Binding(parseKeySequence("Space x"), ActionId.of("tasks.cancel")),
            ),
        )
        val child = ScopeDefinition(
            id = ScopeId("task-list"),
            parentId = ScopeId("global"),
            bindings = listOf(
                Binding(parseKeySequence("Enter"), ActionId.of("tasks.editLocal")),
                Binding(parseKeySequence("Enter a"), ActionId.of("tasks.editAll")),
            ),
        )

        val declared = KeymapValidator.validate(KeymapConfig(listOf(root, child))).diagnostics
        val permutedScopes = KeymapValidator.validate(KeymapConfig(listOf(child, root))).diagnostics
        val permutedBindings = KeymapValidator.validate(
            KeymapConfig(listOf(root.copy(bindings = root.bindings.reversed()), child)),
        ).diagnostics

        declared.map { it.kind } shouldContainExactly listOf(
            ConflictKind.PREFIX_BINDING,
            ConflictKind.PREFIX_BINDING,
        )
        permutedScopes shouldBe declared
        permutedBindings shouldBe declared
    }
}
