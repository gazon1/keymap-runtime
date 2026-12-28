package io.github.gazon1.keymap.core

/** Severity of a validation diagnostic. */
public enum class DiagnosticSeverity {
    ERROR,
    WARNING,
}

/** Kind of a validation diagnostic. */
public enum class ConflictKind {
    DUPLICATE_SEQUENCE,
    EMPTY_ACTION_ID,
    INVALID_SCOPE_TREE,
    INVALID_BINDING,
    SHADOWS_ANCESTOR,
    PREFIX_BINDING,
}

/**
 * A single validation finding.
 *
 * @property severity severity of the finding.
 * @property kind kind of the finding.
 * @property scopeId scope the finding belongs to, if any.
 * @property sequence sequence the finding belongs to, if any.
 * @property message human readable description.
 */
public data class KeymapDiagnostic(
    public val severity: DiagnosticSeverity,
    public val kind: ConflictKind,
    public val scopeId: ScopeId?,
    public val sequence: KeySequence?,
    public val message: String,
)

/**
 * Result of validating a configuration.
 *
 * @property diagnostics all findings, in deterministic order.
 */
public data class ValidationResult(public val diagnostics: List<KeymapDiagnostic>) {
    /** Whether the configuration is free of errors. */
    public val isValid: Boolean get() = diagnostics.none { it.severity == DiagnosticSeverity.ERROR }

    /** Errors of the configuration. */
    public val errors: List<KeymapDiagnostic> get() =
        diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }

    /** Warnings of the configuration. */
    public val warnings: List<KeymapDiagnostic> get() =
        diagnostics.filter { it.severity == DiagnosticSeverity.WARNING }
}
