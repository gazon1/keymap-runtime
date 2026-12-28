package io.github.gazon1.keymap.core

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class KeymapResolverTest {
    private val global = ScopeDefinition(
        id = ScopeId("global"),
        parentId = null,
        bindings =
            listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            ),
    )
    private val child = ScopeDefinition(
        id = ScopeId("task-list"),
        parentId = ScopeId("global"),
        bindings = listOf(Binding(parseKeySequence("Enter"), ActionId.of("tasks.editLocal"))),
    )
    private val config = KeymapConfig(listOf(global, child), prefixTimeoutMillis = 500)

    private val globalPath = ScopePath(listOf(ScopeId("global")))
    private val childPath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list")))

    private fun stroke(notation: String): KeyStroke = parseKeySequence(notation).strokes.first()

    @Test
    fun `should match the deepest scope that declares a candidate`() {
        val match = KeymapResolver.resolve(config, childPath, emptyList(), stroke("Enter"))

        match?.scopeId shouldBe ScopeId("task-list")
        match?.actionId shouldBe ActionId.of("tasks.editLocal")
        match?.hasLongerCandidates shouldBe false
    }

    @Test
    fun `should fall back to an ancestor when the deepest scope has no candidate`() {
        val match = KeymapResolver.resolve(config, childPath, emptyList(), stroke("Ctrl+K"))

        match?.scopeId shouldBe ScopeId("global")
        match?.actionId shouldBe ActionId.of("tasks.create")
    }

    @Test
    fun `should ignore an ancestor candidate once a deeper scope matched`() {
        val match =
            KeymapResolver.resolve(
                config = config,
                scopePath = childPath,
                matchedStrokes = listOf(stroke("Space")),
                stroke = stroke("t"),
                ownerScopeId = ScopeId("task-list"),
            )

        match shouldBe null
    }

    @Test
    fun `should report a complete binding that is also a prefix`() {
        val match = KeymapResolver.resolve(config, globalPath, emptyList(), stroke("Space"))

        match?.scopeId shouldBe ScopeId("global")
        match?.actionId shouldBe ActionId.of("help.open")
        match?.hasLongerCandidates shouldBe true
    }

    @Test
    fun `should not match an unknown stroke`() {
        KeymapResolver.resolve(config, globalPath, emptyList(), stroke("F7")) shouldBe null
    }

    @Test
    fun `should list the continuations of the deepest scope`() {
        KeymapResolver.continuations(config, globalPath, listOf(stroke("Space")))
            .map { it.toNotation() } shouldContainExactly listOf("Space t c")
    }

    @Test
    fun `should find the fallback action of the scope that owns the sequence`() {
        KeymapResolver.fallbackAction(config, ScopeId("global"), parseKeySequence("Space")) shouldBe
            ActionId.of("help.open")
        KeymapResolver.fallbackAction(config, ScopeId("task-list"), parseKeySequence("Space")) shouldBe
            null
    }

    @Test
    fun `should resolve identical inputs to identical results`() {
        val first = KeymapResolver.resolve(config, childPath, emptyList(), stroke("Enter"))
        val second = KeymapResolver.resolve(config, childPath, emptyList(), stroke("Enter"))

        first shouldBe second
    }
}
