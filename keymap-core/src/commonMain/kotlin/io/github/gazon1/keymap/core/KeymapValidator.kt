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
        validateShadowing(config, diagnostics)

        return ValidationResult(diagnostics.sortedWith(DIAGNOSTIC_ORDER))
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
            scope.bindings.groupBy { it.sequence }.forEach { (sequence, bindings) ->
                if (bindings.size > 1) {
                    diagnostics += KeymapDiagnostic(
                        severity = DiagnosticSeverity.ERROR,
                        kind = ConflictKind.DUPLICATE_SEQUENCE,
                        scopeId = scope.id,
                        sequence = sequence,
                        message = "Sequence '${sequence.describe()}' is bound " +
                            "${bindings.size} times in scope " +
                            "'${scope.id.value}'",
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
                    message = "Binding '${binding.sequence.describe()}' in scope " +
                        "'${scope.id.value}' shadows an " +
                        "identical ancestor binding",
                )
            }
        }
    }
}

/**
 * Order of the diagnostics of a validation.
 *
 * The order is deterministic: scope path, then sequence, then kind, then
 * message.
 */
internal val DIAGNOSTIC_ORDER: Comparator<KeymapDiagnostic> =
    compareBy(
        { it.scopeId?.value ?: "" },
        { it.sequence?.describe() ?: "" },
        { it.kind.name },
        { it.message },
    )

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
