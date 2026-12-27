# Core API and Keyboard Semantics

Status: Accepted for the first implementation.

This document turns the architecture overview into an implementation contract.
It specifies a small model and synchronous API rather than a large public DSL.
Names below are proposed public names; implementation may refine naming
without changing these semantics.

## 1. Decisions

| Topic | Decision |
|---|---|
| Key identity | Logical, layout-aware key identity. Bindings describe produced keys, not physical keyboard positions. |
| Platform boundary | Core owns neutral value types and named key tokens. Adapters translate Compose/Android/AWT events. |
| Event phases | Core receives normalized initial key-down events only. Key-up updates adapter modifier bookkeeping. |
| Auto-repeat | Repeated key-down events do not advance sequences and are unclaimed. |
| Chord | One non-modifier key plus a normalized modifier set. Modifier-only chords are invalid in v1. |
| Sequence | Ordered, non-empty list of strokes. Order matters; modifier order does not. |
| Binding target | Opaque, non-empty action ID. No command object, callback, label, or executor in core. |
| Scope path | Explicit root-to-leaf list supplied by the host for every event. |
| Scope precedence | Resolve deepest active scope first. The first scope with a matching candidate wins; ancestors are fallback only if no deeper candidate matches. |
| Shadowing | Identical child binding shadows its ancestor and produces a warning, not an error. |
| Prefix | A complete binding that prefixes a longer binding waits for the longer sequence or timeout. |
| Invalid continuation | Resolve a pending shorter binding, if present, and leave the invalid stroke unclaimed. Never replay it internally. |
| Context changes | Change in opaque host context identity cancels pending input before the next event is processed. |
| Config replacement | Validate complete immutable config, then replace synchronously. Successful replacement cancels pending input. |
| Concurrency | Runtime is single-thread-confined. Host serializes event, cancellation, time, and config calls. No cross-thread safety is promised. |

## 2. Platform-neutral key model

Core must not expose android.view.KeyEvent, Compose Key, java.awt.event.KeyEvent,
Swing types, or platform key codes.

Proposed public model:

    @JvmInline
    value class KeyId private constructor(val value: String) {
        companion object {
            fun named(value: String): KeyId
            fun character(codePoint: Int): KeyId
        }
    }

    enum class Modifier { CTRL, ALT, SHIFT, META }

    data class KeyStroke(
        val key: KeyId,
        val modifiers: Set<Modifier> = emptySet(),
    )

    data class KeySequence(val strokes: List<KeyStroke>)

Construction rules:
- KeyId.named accepts only documented stable tokens such as ENTER, ESCAPE,
  SPACE, ARROW_LEFT, and F1; aliases normalize to canonical tokens.
- KeyId.character accepts exactly one valid Unicode scalar value, excluding
  UTF-16 surrogate values and invalid integers.
- A stroke key cannot itself be a modifier key.
- Modifier sets are mathematical sets; insertion order is irrelevant.
- A sequence contains at least one stroke.
- Character identity is the Unicode scalar value. Do not case-fold.
- Stroke and sequence equality are structural.
- Platform modifier aliases are normalized by the adapter (for example, the
  platform command modifier maps to META).

Printable keys are logical characters after platform keyboard-layout
translation. A binding to lowercase z follows the active layout. Core does not
implement layout translation. Physical-position bindings (the same physical
key regardless of layout) are out of scope for v1. Adapters must not silently
substitute physical identity for logical identity.

A chord is one KeyStroke. There is no mutable pressed-keys matcher in the core
public model. The adapter tracks held modifiers and emits a normalized stroke
on non-modifier key-down.

## 3. Keyboard event contract

    @JvmInline
    value class InputEventId(val value: Long)

    data class KeyInput(
        val eventId: InputEventId,
        val stroke: KeyStroke,
        val isRepeat: Boolean = false,
    )

The adapter assigns monotonically increasing IDs within its event stream.
One physical key-down observed through Compose preview/bubble or multiple
observation points must reach core at most once. The adapter chooses one
observation point or deduplicates before calling core; core must not share a
mutable matcher between phases.

Rules:
1. Only initial key-down events are candidates for resolution.
2. Key-up updates adapter modifier bookkeeping; it is not submitted as a stroke.
3. Auto-repeat never advances or resolves a sequence and is unclaimed.
4. Duplicate event IDs are ignored and unclaimed. Runtime identity tracking
   must be bounded; the adapter still guarantees one submission.
5. Text input/IME composition is not shortcut input. Do not synthesize strokes
   from committed text.
6. Core does not consume UI events. Its result exposes a claimed flag; adapter
   consumes only when explicitly claimed.

## 4. Scope model and resolution

    @JvmInline
    value class ScopeId(val value: String)

    @JvmInline
    value class ActionId private constructor(val value: String) {
        companion object {
            fun of(value: String): ActionId // rejects blank values
        }
    }

    data class ScopePath(val ids: List<ScopeId>)

    data class Binding(
        val sequence: KeySequence,
        val actionId: ActionId,
    )

    data class ScopeDefinition(
        val id: ScopeId,
        val parentId: ScopeId?,
        val bindings: List<Binding>,
    )

    data class KeymapConfig(
        val scopes: List<ScopeDefinition>,
        val prefixTimeoutMillis: Long,
    )

The config defines exactly one root and a tree in which every non-root scope
has exactly one parent. The host supplies a non-empty root-to-leaf path. Every
ID must exist and each adjacent pair must be a declared parent-child pair.
Invalid paths are rejected; the runtime never infers them from Compose
modifier order.

For each stroke, resolution walks the active path from leaf to root. At each
scope it finds bindings whose next stroke matches the input and whose earlier
strokes match pending state. The first scope with any candidate wins. Ancestor
candidates are ignored after a deeper scope matches. A child with no matching
candidate falls back to its parent. Sibling scopes cannot be active together.

## 5. Prefix and timeout semantics

Example bindings:

    bind(sequence("SPACE"), action("help.open"))
    bind(sequence("SPACE", "t", "c"), action("task.complete"))

After SPACE, return Pending rather than resolving help.open. Then:
- T followed by C before the deadline resolves task.complete.
- Timeout while the current prefix is also complete resolves help.open.
- Timeout on a prefix with no complete binding cancels it.
- A longer candidate that becomes impossible does not extend the deadline.

Use a monotonic clock supplied by the host or a core clock abstraction; never
use wall-clock time. The deadline starts when a pending prefix becomes active.
A successful continuation that remains pending establishes a new deadline.
An event at or after the deadline is processed only after timeout resolution;
the host calls advanceTime(nowMillis) before submitting that event.

Prefix relationships are not validation conflicts. A shorter binding with no
longer descendants resolves immediately. A shorter binding with longer
descendants waits for the configured timeout.

## 6. Results, cancellation, and public operations

    sealed interface KeymapResult {
        val claimed: Boolean

        data object Unmatched : KeymapResult
        data class Pending(
            val sequence: KeySequence,
            val deadlineMillis: Long,
        ) : KeymapResult
        data class Resolved(
            val actionId: ActionId,
            val matchedSequence: KeySequence,
        ) : KeymapResult
        data class Cancelled(
            val reason: CancelReason,
            val fallbackActionId: ActionId? = null,
        ) : KeymapResult
        data class InvalidInput(val reason: InvalidInputReason) : KeymapResult
        data class ContextChanged(
            val cancellation: Cancelled,
            val current: KeymapResult,
        ) : KeymapResult // claimed delegates to current.claimed
    }

    enum class CancelReason {
        HOST_REQUEST, CONTEXT_CHANGED, CONFIG_REPLACED,
        TIMEOUT_WITHOUT_FALLBACK, INVALID_CONTINUATION
    }

    enum class InvalidInputReason {
        INVALID_SCOPE_PATH, DUPLICATE_EVENT_ID
    }

    @JvmInline
    value class ContextId(val value: String)

    interface KeymapRuntime {
        fun process(
            input: KeyInput,
            scopePath: ScopePath,
            context: ContextId,
            nowMillis: Long,
        ): KeymapResult

        fun advanceTime(nowMillis: Long): KeymapResult
        fun cancel(): KeymapResult
        fun replaceConfig(config: KeymapConfig): ValidationResult
    }

ContextId is an opaque host identity; core does not interpret screen names.
Equality determines whether context is unchanged. Host changes it whenever
effective focus owner or active interaction context changes in a way that
invalidates pending shortcuts. The host also supplies the active scope path.

Cancellation rules:
- Context change cancels old pending input before considering the new event.
  process returns ContextChanged(cancellation, current), where cancellation
  describes the old pending sequence and current is the result of processing
  this event against an empty sequence state. ContextChanged.claimed delegates
  to current.claimed, so the adapter has an unambiguous consumption decision.
- Successful config replacement cancels pending input. Rejected replacement
  leaves active config and pending state unchanged.
- Explicit host cancellation clears pending input.
- Invalid continuation never processes an event twice. If a shorter complete
  binding was pending, return Cancelled(INVALID_CONTINUATION, fallbackActionId)
  and leave the current stroke unclaimed. Otherwise return Cancelled with no
  fallback and leave the current stroke unclaimed. Never internally replay it.
- Timeout with a shorter complete binding resolves that action. Timeout without
  one returns Cancelled(TIMEOUT_WITHOUT_FALLBACK).

The claimed flag always describes the current input event. Pending and Resolved
claim the event that completed or extended the prefix; Unmatched, InvalidInput,
and Cancelled do not claim the current event. A Cancelled result may carry a
fallbackActionId: this resolves the previously claimed shorter prefix, but does
not consume the current invalid continuation. The host dispatches that fallback
action separately and leaves the current event available to normal input
handling. Core never replays input into a text field or another handler.

## 7. Conflict analysis and validation

    enum class DiagnosticSeverity { ERROR, WARNING }

    enum class ConflictKind {
        DUPLICATE_SEQUENCE, EMPTY_ACTION_ID, INVALID_SCOPE_TREE,
        INVALID_BINDING, SHADOWS_ANCESTOR, PREFIX_BINDING
    }

    data class KeymapDiagnostic(
        val severity: DiagnosticSeverity,
        val kind: ConflictKind,
        val scopeId: ScopeId?,
        val sequence: KeySequence?,
        val message: String,
    )

    data class ValidationResult(val diagnostics: List<KeymapDiagnostic>) {
        val isValid: Boolean // true iff there are no ERROR diagnostics
    }

Validation returns all diagnostics in deterministic order: scope path, then
sequence lexicographically, then diagnostic kind.

Errors reject replacement:
- Duplicate identical sequence in the same scope, even with equal action IDs.
  Config order must not decide which declaration wins.
- Blank action ID or malformed key/stroke/sequence.
- Invalid tree: missing parent, multiple parents, duplicate IDs, cycle, or
  anything other than exactly one root.
- Non-positive prefix timeout.
- Invalid scope IDs or malformed binding definitions.

Warnings accept replacement:
- A child binding shadows an identical ancestor binding.
- A binding of one scope prefixes a longer binding of the same scope. One
  warning is reported per prefixed binding, with the scope of the binding and
  the shorter sequence. This is informational, not ambiguous, because prefix
  behavior is specified in section 5.

Identical sequences in sibling scopes are valid because siblings cannot be
active on one valid path. Different sequences sharing a prefix are valid; a
prefix relation inside one scope is reported as a PREFIX_BINDING warning.
Two action IDs on one exact sequence in one scope are an error.

## 8. Snapshot replacement and threading

Config objects are immutable after construction. Runtime construction validates
the initial config. replaceConfig validates the entire candidate before
publication. Success switches to the new config as one synchronous operation
and clears pending sequence state. Failure retains the previous config and
pending state.

Runtime is not thread-safe in v1. It is confined to one thread or serialized
dispatcher chosen by the host. Calls to process, advanceTime, cancel, and
replaceConfig must be serialized. A synchronous event observes exactly one
config because replacement cannot interleave on the confined thread.

Expose a monotonically increasing config version for diagnostics and
introspection, but do not allow callers to mutate a snapshot. Host owns
persistence and constructs a complete new config for settings changes.

No locks, atomic references, coroutine dependency, Flow, or platform
dispatcher are required in core v1. Cross-thread access requires a separate
decision and explicit tests; do not silently add partial thread safety.

## 9. Required examples

### One-stroke shortcut

    bind(sequence(KeyStroke(KeyId.named("ESCAPE"))), action("dialog.close"))

A matching initial Escape key-down resolves immediately.

### Modifier chord

    bind(sequence(KeyStroke(
        key = KeyId.character('k'.code),
        modifiers = setOf(Modifier.CTRL, Modifier.SHIFT),
    )), action("search.focus"))

The adapter emits one normalized Ctrl+Shift+K stroke. Modifier ordering is
irrelevant.

### Leader sequence

    bind(sequence(
        KeyStroke(KeyId.named("SPACE")),
        KeyStroke(KeyId.character('t'.code)),
        KeyStroke(KeyId.character('c'.code)),
    ), action("task.complete"))

Space starts a pending sequence; T and C complete it within their timeouts.

### Nested local scope

    ScopePath(listOf(globalScope, tasksScope, taskEditorScope))

If tasks and task-editor both bind Ctrl+Enter, task-editor wins. If
task-editor has no matching candidate, resolution may fall back to tasks and
then global.

### Complete binding that is also a prefix

    bind(sequence("SPACE"), action("help.open"))
    bind(sequence("SPACE", "t", "c"), action("task.complete"))

Space returns Pending. Timeout resolves help.open; Space-T-C resolves
task.complete.

### Duplicate binding rejected

    bind(sequence("CTRL", "K"), action("search.open"))
    bind(sequence("CTRL", "K"), action("task.complete")) // same scope: ERROR

Validation reports DUPLICATE_SEQUENCE. replaceConfig rejects the candidate
and leaves the active config untouched.

### Cancellation on context change/config replacement

    runtime.process(space, path, context = taskList, nowMillis = 100)
    // Pending(SPACE)
    runtime.process(t, path, context = taskEditor, nowMillis = 150)
    // Old prefix is cancelled; T is processed from a clean state.

    runtime.process(space, path, context = taskList, nowMillis = 200)
    // Pending(SPACE)
    runtime.replaceConfig(updatedConfig)
    // Pending SPACE is cancelled; next event uses the new config.

## 10. Open questions and v1 exclusions

Explicitly deferred rather than guessed:
1. Physical-position bindings as an opt-in second key identity.
2. Modifier-only gestures, such as double-tap Shift.
3. Key-up bindings or hold/release actions.
4. First-class multiple alternative sequences per action (separate bindings
   already express this).
5. Concurrent callers rather than single-thread confinement.
6. Whether adapter results need richer independent reporting of prefix
   consumption and current-event consumption on invalid-continuation fallback.

Out of scope for v1: application command registry, callback execution,
persistence, focus management, Which-key UI, full Vim modes, OS-global
shortcuts, and iOS/Native targets.
