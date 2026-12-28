package io.github.gazon1.keymap.core

/**
 * Validator for [KeymapConfig] snapshots.
 *
 * Validation reports every finding it can detect in one pass; a configuration
 * is accepted when it contains no error diagnostics.
 */
public object KeymapValidator {
    /**
     * Validates a configuration.
     *
     * @param config configuration to validate.
     * @return all findings in deterministic order: scope path, then sequence, then kind.
     */
    public fun validate(config: KeymapConfig): ValidationResult {
        val diagnostics = mutableListOf<KeymapDiagnostic>()

        validateScopeTree(config, diagnostics)
        validateTimeout(config, diagnostics)
        validateBindings(config, diagnostics)
        validatePrefixBindings(config, diagnostics)
        validateShadowing(config, diagnostics)

        return ValidationResult(diagnostics.sortedWith(diagnosticOrder(config)))
    }

    private fun validateScopeTree(
        config: KeymapConfig,
        diagnostics: MutableList<KeymapDiagnostic>,
    ) {
        val duplicates = config.scopes.groupBy { it.id }.filterValues { it.size > 1 }.keys
        duplicates.sortedBy { it.value }.forEach { scopeId ->
            diagnostics += KeymapDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                kind = ConflictKind.INVALID_SCOPE_TREE,
                scopeId = scopeId,
                sequence = null,
                message = "Scope id '${scopeId.value}' is declared more than once",
            )
        }

        config.scopes.filter { it.id.value.isBlank() }.forEach {
            diagnostics += KeymapDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                kind = ConflictKind.INVALID_SCOPE_TREE,
                scopeId = it.id,
                sequence = null,
                message = "Scope id must not be blank",
            )
        }

        val knownScopes = config.scopes.map { it.id }.toSet()
        config.scopes.forEach { scope ->
            val parentId = scope.parentId
            if (parentId != null && parentId !in knownScopes) {
                diagnostics += KeymapDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    kind = ConflictKind.INVALID_SCOPE_TREE,
                    scopeId = scope.id,
                    sequence = null,
                    message = "Parent scope '${parentId.value}' of scope " +
                        "'${scope.id.value}' is not declared",
                )
            }
        }

        val roots = config.scopes.filter { it.parentId == null }
        if (roots.size != 1) {
            diagnostics += KeymapDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                kind = ConflictKind.INVALID_SCOPE_TREE,
                scopeId = null,
                sequence = null,
                message = "A configuration must declare exactly one root scope, " +
                    "found ${roots.size}",
            )
        }

        config.scopes.forEach { scope ->
            if (scope.id in scope.ancestors(config)) {
                diagnostics += KeymapDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    kind = ConflictKind.INVALID_SCOPE_TREE,
                    scopeId = scope.id,
                    sequence = null,
                    message = "Scope '${scope.id.value}' is part of a cycle",
                )
            }
        }
    }

    private fun validateTimeout(config: KeymapConfig, diagnostics: MutableList<KeymapDiagnostic>) {
        if (config.prefixTimeoutMillis <= 0) {
            diagnostics += KeymapDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                kind = ConflictKind.INVALID_BINDING,
                scopeId = null,
                sequence = null,
                message = "Prefix timeout must be positive, was ${config.prefixTimeoutMillis}",
            )
        }
    }

    private fun validateBindings(config: KeymapConfig, diagnostics: MutableList<KeymapDiagnostic>) {
        config.scopes.forEach { scope ->
            scope.bindings.filter { it.sequence.strokes.isEmpty() }.forEach {
                diagnostics += KeymapDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    kind = ConflictKind.INVALID_BINDING,
                    scopeId = scope.id,
                    sequence = it.sequence,
                    message = "A binding of scope '${scope.id.value}' has an empty key sequence",
                )
            }
            scope.bindings.groupBy { it.sequence }.forEach { (sequence, bindings) ->
                if (bindings.size > 1) {
                    val actions = bindings.map { it.actionId.value }.distinct().joinToString(", ")
                    diagnostics += KeymapDiagnostic(
                        severity = DiagnosticSeverity.ERROR,
                        kind = ConflictKind.DUPLICATE_SEQUENCE,
                        scopeId = scope.id,
                        sequence = sequence,
                        message = "Sequence '${sequence.toNotation()}' is bound " +
                            "${bindings.size} times in scope " +
                            "'${scope.id.value}' to actions $actions",
                    )
                }
            }
        }
    }

    private fun validateShadowing(
        config: KeymapConfig,
        diagnostics: MutableList<KeymapDiagnostic>,
    ) {
        config.scopes.forEach { scope ->
            val ancestorSequences = scope.ancestors(config)
                .flatMap { ancestor -> config.scope(ancestor)?.bindings.orEmpty() }
                .map { it.sequence }
                .toSet()
            scope.bindings.filter { it.sequence in ancestorSequences }.forEach { binding ->
                diagnostics += KeymapDiagnostic(
                    severity = DiagnosticSeverity.WARNING,
                    kind = ConflictKind.SHADOWS_ANCESTOR,
                    scopeId = scope.id,
                    sequence = binding.sequence,
                    message = "Binding '${binding.sequence.toNotation()}' in scope " +
                        "'${scope.id.value}' shadows an " +
                        "identical ancestor binding",
                )
            }
        }
    }

    private fun validatePrefixBindings(
        config: KeymapConfig,
        diagnostics: MutableList<KeymapDiagnostic>,
    ) {
        config.scopes.forEach { scope ->
            val sequences = scope.bindings.map { it.sequence }.distinct()
            sequences.forEach { shorter ->
                if (shorter.strokes.isEmpty()) return@forEach
                val prefixed = sequences.any { longer ->
                    longer.strokes.size > shorter.strokes.size && longer.startsWith(shorter)
                }
                if (prefixed) {
                    diagnostics += KeymapDiagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        kind = ConflictKind.PREFIX_BINDING,
                        scopeId = scope.id,
                        sequence = shorter,
                        message = "Binding '${shorter.toNotation()}' in scope " +
                            "'${scope.id.value}' prefixes another binding of the same scope",
                    )
                }
            }
        }
    }
}

/**
 * Order of the diagnostics of a validation.
 *
 * The order is deterministic: scope path, then sequence, then kind, then
 * message. The scope path is the path of the scope in the scope tree of the
 * configuration, so a parent scope is reported before its descendants and the
 * order does not depend on the order of the declarations.
 *
 * @param config configuration the diagnostics belong to.
 * @return comparator that orders the diagnostics of the configuration.
 */
private fun diagnosticOrder(config: KeymapConfig): Comparator<KeymapDiagnostic> {
    val paths = config.scopePaths()
    return Comparator { first, second ->
        val byScope = compareScopePaths(paths.pathOf(first), paths.pathOf(second))
        val bySequence = (first.sequence?.describe() ?: "")
            .compareTo(second.sequence?.describe() ?: "")
        val byKind = first.kind.name.compareTo(second.kind.name)
        val byMessage = first.message.compareTo(second.message)
        listOf(byScope, bySequence, byKind, byMessage).firstOrNull { it != 0 } ?: 0
    }
}

private fun Map<ScopeId, List<ScopeId>>.pathOf(diagnostic: KeymapDiagnostic): List<ScopeId> =
    diagnostic.scopeId?.let { scopeId -> this[scopeId] ?: listOf(scopeId) }.orEmpty()

/**
 * Path of every scope of the configuration, from the root scope to the scope.
 *
 * The path does not depend on the order of the declarations: a scope that is
 * declared more than once is resolved to a single parent, and the walk stops
 * at a scope that is visited already, so a cycle cannot make it loop.
 *
 * @return path of every declared scope by identifier.
 */
private fun KeymapConfig.scopePaths(): Map<ScopeId, List<ScopeId>> {
    val parents = canonicalParents()
    val paths = mutableMapOf<ScopeId, List<ScopeId>>()
    scopes.forEach { scope -> paths[scope.id] = scopePath(scope.id, parents) }
    return paths
}

private fun KeymapConfig.canonicalParents(): Map<ScopeId, ScopeId?> {
    val parents = mutableMapOf<ScopeId, ScopeId?>()
    scopes.forEach { scope ->
        if (!parents.containsKey(scope.id)) {
            parents[scope.id] = scope.parentId
            return@forEach
        }
        val current = parents[scope.id]
        parents[scope.id] = when {
            current == null -> null
            scope.parentId == null -> null
            scope.parentId.value < current.value -> scope.parentId
            else -> current
        }
    }
    return parents
}

private fun scopePath(id: ScopeId, parents: Map<ScopeId, ScopeId?>): List<ScopeId> {
    val chain = mutableListOf<ScopeId>()
    val visited = mutableSetOf<ScopeId>()
    var current: ScopeId? = id
    while (current != null && visited.add(current)) {
        chain += current
        current = parents[current]
    }
    return chain.reversed()
}

private fun compareScopePaths(left: List<ScopeId>, right: List<ScopeId>): Int {
    val shared = minOf(left.size, right.size)
    for (index in 0 until shared) {
        val byId = left[index].value.compareTo(right[index].value)
        if (byId != 0) return byId
    }
    return left.size.compareTo(right.size)
}

/**
 * Validates this configuration.
 *
 * @return all findings of the configuration.
 */
public fun KeymapConfig.validate(): ValidationResult = KeymapValidator.validate(this)

internal fun ScopeDefinition.ancestors(config: KeymapConfig): List<ScopeId> {
    val result = mutableListOf<ScopeId>()
    var current = parentId
    val visited = mutableSetOf<ScopeId>()
    while (current != null && visited.add(current)) {
        result += current
        current = config.scope(current)?.parentId
    }
    return result
}

internal fun KeySequence.describe(): String = strokes.joinToString(" ") { stroke ->
    val modifiers = stroke.modifiers.sortedBy { it.name }.joinToString("+") { it.name.lowercase() }
    val key = stroke.key.value
    if (modifiers.isEmpty()) key else "$modifiers+$key"
}
