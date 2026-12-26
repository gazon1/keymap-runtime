# Core API and Keyboard Semantics

Status: proposed public contract for the first implementation.
Scope: `keymap-core` semantics. This document deliberately specifies behavior before committing to implementation details. Names and signatures below are Kotlin API sketches; follow-up implementation issues may refine naming without changing the contract.

## 1. Design principles

1. Core is platform-neutral Kotlin. No Compose, Android, AWT, Swing, Koin, navigation, persistence, or application command types.
2. A binding maps a sequence to an opaque action ID. Core never stores callbacks or executes actions.
3. Input processing is deterministic: the same configuration, context, event stream, and clock values produce the same outcomes.
4. A host owns focus and context lifecycle. Core only receives context identity and cancellation requests.
5. An unmatched event is not claimed by the keymap and remains available to normal text/input handling.
6. Configuration is immutable once published. Runtime operations are serialized (see §10).

## 2. Key identity, modifiers, and normalization

### Decision: logical key identity is the MVP identity

A key stroke represents the logical key produced by the platform keyboard event after the platform adapter applies the host's keyboard-layout interpretation. It does not represent a physical keyboard position.

Rationale: application shortcuts such as `Ctrl+K` should follow the character/key meaning users see for their active layout. Physical-position bindings can be considered later as a separate, explicit identity mode; they must not be silently mixed with logical bindings.

Core must not use platform key enums. Use a stable value type:

```kotlin
@JvmInline
value class KeyId(val value: String) {
    init { require(value.isNotBlank()) }
}

enum class Modifier {
    CTRL, ALT, SHIFT, META
}

data class KeyStroke(
    val key: KeyId,
    val modifiers: Set<Modifier> = emptySet(),
)
```

The adapter maps native keys to stable identifiers (for example `"Key.K"`, `"ArrowLeft"`, `"Enter"`, `"Space"`). The identifier namespace and canonical names are owned by this library; adapters must use the same canonical spelling. Unknown platform keys may be represented by a namespaced identifier only if the adapter can provide a stable logical meaning; otherwise the event is not offered to the runtime.

Normalization rules:

- Modifier collections are mathematical sets; order is irrelevant.
- Duplicate modifiers collapse to one modifier.
- Equality compares canonical key ID and the exact normalized modifier set.
- `CTRL+K` and `CTRL+SHIFT+K` are distinct strokes. Core does not infer that Shift is redundant from character case.
- Lock-state modifiers (Caps Lock, Num Lock, Scroll Lock) are not part of the shortcut modifier set.
- AltGraph is not normalized to `CTRL+ALT`; the adapter must either expose a distinct supported representation in a future API or decline to translate that event as an ordinary Ctrl+Alt chord. This avoids accidental shortcut activation while typing.
- A modifier key pressed alone is not a shortcut stroke in the MVP.

A chord is one `KeyStroke`: simultaneous modifiers plus one non-modifier key. A sequence is an ordered, non-empty list of strokes:

```kotlin
@JvmInline
value class KeySequence private constructor(val strokes: List<KeyStroke>) {
    companion object {
        fun of(first: KeyStroke, vararg rest: KeyStroke): KeySequence =
            KeySequence(listOf(first) + rest)
    }
}
```

A one-stroke shortcut is a sequence of length one. A leader key is not a special core concept: it is simply the first stroke of a longer sequence.

## 3. Keyboard event phases and repeat policy

The adapter translates native events to a neutral event model:

```kotlin
enum class KeyEventPhase { DOWN, UP }

data class KeyInputEvent(
    val id: InputEventId,
    val stroke: KeyStroke,
    val phase: KeyEventPhase,
    val isRepeat: Boolean,
    val timestampMillis: Long,
)
```

`InputEventId` is a host-generated identity for one native event delivery, not a key code or timestamp. It must remain the same if the adapter routes the same native event through more than one Compose propagation phase. It must differ for a later physical press, including a later press of the same key.

Rules:

- Only the initial `DOWN` (`isRepeat == false`) advances a sequence.
- Repeated `DOWN` events do not advance or resolve bindings.
- `UP` does not advance a sequence and is returned as not claimed by the core. Release-sensitive bindings are out of scope.
- A repeated event or `UP` must not accidentally cancel a pending sequence.
- The runtime remembers recently processed event IDs for the active processing window and ignores a duplicate ID. The adapter should still route a native event through one chosen phase; deduplication is a final safety net, not permission to process it in both preview and bubble handlers.
- The core never sees Compose/Android/AWT event objects. The adapter extracts the neutral fields and preserves event identity.

The core outcome must distinguish whether the event was claimed. The Compose adapter consumes an event only when the core explicitly reports it claimed. Unmatched, ignored-repeat, and key-up events are not consumed.

## 4. Action IDs and bindings

A binding target is an opaque, non-empty identifier:

```kotlin
@JvmInline
value class ActionId(val value: String) {
    init { require(value.isNotBlank()) }
}

data class Binding(
    val sequence: KeySequence,
    val actionId: ActionId,
    val scopeId: ScopeId,
)
```

The ID is compared by exact string equality. Core does not validate whether the host has registered the action, whether it is enabled, or what it does. The host resolves the returned ID through its own command/action registry.

No command interface, callback, suspend function, UI label, availability predicate, or business object is stored in the core configuration.

## 5. Scope tree, active path, precedence, and shadowing

A scope has a stable ID and zero or one parent. The configuration defines a rooted forest (normally one root global scope); parent references must exist and cycles are invalid.

```kotlin
@JvmInline
value class ScopeId(val value: String)

data class ScopeDefinition(
    val id: ScopeId,
    val parentId: ScopeId?,
)
```

The host supplies the active scope path in **most-specific to least-specific** order, including applicable ancestors. For example:

```kotlin
val activePath = listOf(
    ScopeId("task-editor"),
    ScopeId("task-list"),
    ScopeId("global"),
)
```

This is an explicit context snapshot, not a Compose modifier traversal order. The path must be a valid ancestor chain in the configured scope tree; unknown IDs, duplicates, or an invalid parent relationship produce an invalid-context outcome and do not mutate pending sequence state.

Resolution precedence is deterministic:

1. Search the active path from most-specific to least-specific.
2. At the first scope with an eligible matching continuation, that scope owns the match; do not merge candidates from less-specific scopes.
3. Within a scope, a sequence has at most one binding (enforced by validation).
4. A descendant binding may intentionally shadow a binding with the same sequence in an ancestor. The descendant wins when active; the ancestor remains available when the descendant is not active.

A binding in an unrelated/inactive scope is never considered. Scope path changes are context changes and cancel pending sequences (§9).

Example: global `Ctrl+K` maps to `"search"`; task-editor `Ctrl+K` maps to `"insert-link"`. In task-editor the latter wins; in another scope the global action can still resolve.

## 6. Prefix, timeout, and fallback semantics

A sequence may be both a complete binding and a prefix of a longer binding. This is a valid configuration, not a conflict.

**Decision: defer a shorter complete binding while a longer candidate exists.** The shorter action is not fired immediately. The runtime returns pending and starts a timeout using the configured sequence timeout.

Example:

- `Space` → `"open-command-menu"`
- `Space, T, C` → `"task.complete"`

After `Space`, the result is pending because the longer binding may still complete. If `T`, then `C` arrive before the deadline, resolve `"task.complete"`. If no continuation arrives before the deadline, resolve `"open-command-menu"`.

Timeout behavior:

- The timeout duration is a runtime configuration value, positive and finite; the initial default is 1,000 ms. The host may choose another value.
- The deadline is based on the timestamp of the first stroke that made the sequence pending, not extended by each continuation.
- The host supplies monotonic timestamps in milliseconds. Core does not read wall-clock time.
- Expiration is evaluated when the host calls `advanceTime(nowMillis)` or processes an event whose timestamp is at or beyond the deadline. A timer/scheduler is the host/adapter's responsibility.
- If the deadline expires and a shorter complete binding is waiting, emit that action as resolved and clear pending state. If no complete binding is waiting, cancel the pending sequence with timeout reason.
- An event exactly at the deadline is late: timeout is applied before that event is considered.

Invalid continuation behavior:

- If the current pending path has a waiting complete binding and the next stroke does not continue any longer candidate, resolve the waiting shorter binding, clear the old pending path, and reprocess the same new stroke once from the root under the same configuration and context. Return both effects in one result (the fallback action and the new stroke's outcome); never drop or process the new stroke twice.
- If there is no waiting complete binding, cancel the pending path as invalid continuation and reprocess the new stroke once from the root.
- If reprocessing finds no match, the new stroke remains unclaimed even though the old sequence was cancelled.
- No recursive retry loop is allowed: the stroke is reprocessed at most once.

## 7. Result algebra

Use a sealed result model so callers must handle all outcomes explicitly. Suggested shape:

```kotlin
sealed interface KeymapResult {
    val eventClaimed: Boolean

    data class Unmatched(
        override val eventClaimed: Boolean = false,
    ) : KeymapResult

    data class Pending(
        val entered: KeySequence,
        val waitingActionId: ActionId?,
        val deadlineMillis: Long,
        override val eventClaimed: Boolean = true,
    ) : KeymapResult

    data class Resolved(
        val actionId: ActionId,
        val completedSequence: KeySequence,
        val fallbackActionId: ActionId? = null,
        override val eventClaimed: Boolean = true,
    ) : KeymapResult

    data class Cancelled(
        val reason: CancellationReason,
        val fallbackActionId: ActionId? = null,
        override val eventClaimed: Boolean,
    ) : KeymapResult

    data class Invalid(
        val reason: InvalidReason,
        override val eventClaimed: Boolean = false,
    ) : KeymapResult
}
```

The exact representation may use a list of effects instead of `fallbackActionId` if needed, but it must preserve both outcomes when an invalid continuation first resolves a shorter binding and then reprocesses the new stroke.

Semantics:

- `Unmatched`: no active binding prefix or complete binding matched; event is not claimed.
- `Pending`: a prefix matched and more input may complete it; event is claimed.
- `Resolved`: a binding completed; event is claimed.
- `Cancelled`: an in-progress sequence ended without a new completion, with an explicit reason; claim status reflects whether the triggering event was consumed by the keymap.
- `Invalid`: malformed host input/configuration context or invalid operation; no action is invoked. Invalid results are not a substitute for ordinary unmatched input.

Suggested reasons:

```kotlin
enum class CancellationReason {
    TIMEOUT,
    INVALID_CONTINUATION,
    CONTEXT_CHANGED,
    CONFIGURATION_REPLACED,
    HOST_CANCELLED,
}

enum class InvalidReason {
    INVALID_CONTEXT_PATH,
    NON_MONOTONIC_TIMESTAMP,
    INVALID_CONFIGURATION,
}
```

A host-facing API may expose a result containing an ordered list of effects, which is the preferred shape if multiple effects are produced by one input event:

```kotlin
data class KeymapUpdate(
    val effects: List<KeymapEffect>,
    val eventClaimed: Boolean,
)
```

Effects include `Pending`, `Resolved(actionId)`, and `Cancelled(reason)`. Ordering is significant: on invalid continuation, fallback resolution/cancellation precedes the reprocessed stroke's pending/resolved effect.

## 8. Conflict categories and validation

Configuration validation returns diagnostics; invalid configurations are never published.

Errors (publication rejected):

- `DUPLICATE_BINDING`: same normalized sequence is declared more than once in the same scope, even if action IDs match.
- `UNKNOWN_SCOPE`: binding references an undefined scope.
- `INVALID_SCOPE_TREE`: duplicate scope IDs, missing parent, or cycle.
- `AMBIGUOUS_SCOPE_PATH`: scope definitions cannot form a deterministic ancestor path.
- `INVALID_SEQUENCE`: empty sequence or invalid key/modifier representation.
- `INVALID_TIMEOUT`: timeout is zero, negative, or not representable as a finite duration.

Non-errors / diagnostics:

- `PREFIX_OVERLAP`: one binding is a prefix of another in the same effective scope chain. This is supported and follows §6; it may be reported as informational.
- `SHADOWED_BINDING`: a descendant binding has the same sequence as an ancestor binding. This is intentional and deterministic (§5); report as a warning/information, not an error.
- Same sequence in unrelated scopes is not a conflict because those scopes cannot be active in the same valid path.

Validation must be deterministic and return stable diagnostics (stable ordering by scope path, sequence, and category). It must not silently pick one of two duplicate bindings. The host may display diagnostics, but presentation is outside core.

## 9. Context identity and cancellation

The host provides a context identity token that represents the current focus-owner/context lifecycle, in addition to the active scope path:

```kotlin
@JvmInline
value class ContextToken(val value: String)
```

The token is opaque to core and compared by exact equality. The host must change it whenever the effective input context changes, including focus owner change, dialog open/close, editor mode change, or another lifecycle boundary where continuing a partially entered sequence would be unsafe. A scope-path change also counts as a context change even if the token was accidentally reused.

On context identity or active path change:

- cancel pending sequence before processing any new event;
- clear the pending deadline and any Which-key/introspection state derived from that sequence;
- do not resolve a waiting shorter binding as part of this cancellation (context changes are explicit cancellation, not timeout);
- process a later event only against the new context.

The host can explicitly cancel with `cancelPending(HOST_CANCELLED)`. Closing a dialog or changing focus is not inferred by core; the host must report it.

## 10. Runtime threading and snapshot replacement

**Decision: serialized, single-owner runtime; no internally concurrent event processing in the first release.**

All calls that mutate or observe runtime sequence state—event processing, time advancement, cancellation, context update, and configuration replacement—must be made on one owner dispatcher/thread. The runtime is not thread-safe and must document this clearly. This is a deliberate simpler contract for UI keyboard input and avoids implying lock-free or cross-thread guarantees that are not required by the first consumer.

The host must serialize calls. If configuration originates on another thread, validate/build the candidate there if desired, then enqueue replacement on the owner dispatcher. The replacement takes effect at one serialized boundary.

Configuration rules:

- Configurations are immutable values. Runtime never exposes mutable internal collections.
- A replacement is fully validated before it is accepted.
- A rejected replacement leaves the active snapshot and pending state unchanged.
- An accepted replacement swaps the entire snapshot as one operation and cancels pending input with `CONFIGURATION_REPLACED`.
- The next event processed after replacement sees the new snapshot; no event may observe a partially updated configuration.
- A sequence started under an old snapshot cannot be completed using the new snapshot.
- Snapshot versions are monotonically increasing runtime-assigned numbers (or an equivalent identity) useful for diagnostics; hosts must not mutate a published snapshot.

This is serialized atomicity, not a promise of concurrent thread-safe access. A future multi-threaded API would require a separate design and tests.

## 11. Public API sketch

The following is a shape, not a final source-compatible API:

```kotlin
data class KeymapConfig(
    val scopes: List<ScopeDefinition>,
    val bindings: List<Binding>,
    val sequenceTimeoutMillis: Long = 1_000,
)

data class ValidationReport(
    val errors: List<ValidationDiagnostic>,
    val warnings: List<ValidationDiagnostic>,
) {
    val isValid: Boolean get() = errors.isEmpty()
}

interface KeymapRuntime {
    val snapshotVersion: Long

    fun replaceConfig(config: KeymapConfig): ConfigReplaceResult

    fun setContext(
        contextToken: ContextToken,
        activeScopePath: List<ScopeId>,
        nowMillis: Long,
    ): KeymapUpdate

    fun process(event: KeyInputEvent): KeymapUpdate

    fun advanceTime(nowMillis: Long): KeymapUpdate

    fun cancelPending(
        reason: CancellationReason = CancellationReason.HOST_CANCELLED,
    ): KeymapUpdate
}

fun validate(config: KeymapConfig): ValidationReport
```

`ConfigReplaceResult` distinguishes accepted replacement (new version and cancellation effect if any) from rejected validation diagnostics. The factory/constructor and exact collection types are implementation choices, provided the observable semantics above remain unchanged.

## 12. Required examples

### One-stroke shortcut

```kotlin
Binding(
    sequence = KeySequence.of(KeyStroke(KeyId("Key.K"), setOf(Modifier.CTRL))),
    actionId = ActionId("search.open"),
    scopeId = ScopeId("global"),
)
```

A single initial Ctrl+K key-down resolves `search.open`.

### Modifier chord

```kotlin
KeyStroke(
    key = KeyId("Key.P"),
    modifiers = setOf(Modifier.CTRL, Modifier.SHIFT),
)
```

Ctrl+Shift+P is one stroke, not a three-stroke sequence. Modifier order does not affect equality.

### Leader sequence

```kotlin
KeySequence.of(
    KeyStroke(KeyId("Space")),
    KeyStroke(KeyId("Key.T")),
    KeyStroke(KeyId("Key.C")),
)
```

Space → T → C is an ordered sequence. “Leader” is host terminology only.

### Nested local scope

Global `Ctrl+K → search.open`; task-editor `Ctrl+K → editor.insert-link`. With active path `[task-editor, global]`, the task-editor binding wins. With `[global]`, the global binding wins.

### Complete binding that is also a prefix

Bindings `Space → menu.open` and `Space, T → task.list` coexist. Space returns pending with `waitingActionId = menu.open`; T before deadline resolves `task.list`; timeout resolves `menu.open`.

### Duplicate/ambiguous binding rejected

Two bindings with the same normalized sequence in the same scope are a `DUPLICATE_BINDING` error. `validate(config).isValid` is false and `replaceConfig(config)` rejects the candidate; the old snapshot remains active.

### Cancellation after context change

After Space creates pending state in `ContextToken("task-list")`, the host changes to `ContextToken("task-editor")` and supplies the new path. The runtime emits `Cancelled(CONTEXT_CHANGED)`; a later T is processed from a clean state and cannot complete the old sequence.

### Cancellation after config replacement

After Space creates pending state under snapshot version 4, the host replaces the configuration. The runtime accepts the complete new config as version 5, emits `Cancelled(CONFIGURATION_REPLACED)`, and a later T is matched only against version 5.

### Invalid continuation and reprocessing

With `Space → menu.open` and `Space, T → task.list`, after Space then X, the runtime resolves `menu.open` and reprocesses X from the root exactly once. If X has no root binding, the ordered effects are `Resolved(menu.open)` then `Unmatched`; X is not consumed.

## 13. Explicitly deferred questions

These questions do not block the first implementation because the MVP contract above chooses conservative behavior:

1. **Physical-key bindings:** whether to add a second explicit physical identity mode (for example scan-code/position based) and how it coexists with logical bindings.
2. **AltGraph bindings:** whether to add a first-class AltGraph modifier rather than declining ambiguous Ctrl+Alt translation.
3. **Key-up/release bindings:** no release-sensitive actions in the first release.
4. **Multiple bindings per action:** host may map several sequences to one action ID, but core does not provide reverse lookup or preference editing.
5. **Multiple simultaneous active roots:** the model can represent a forest, but the first consumer should use one active ancestor path. Parallel independent keymap layers would need explicit precedence before being supported.
6. **Runtime concurrency:** no cross-thread safety in v1; any future concurrent API requires a separate contract and stress tests.
7. **Timeout default tuning:** 1,000 ms is the initial default, not a claim that it is optimal for every application or accessibility need.

## 14. Implementation guardrails

- Keep the model/resolver headless and deterministic; pass time explicitly.
- Keep Compose event extraction and consumption in the adapter.
- Do not request focus or use focus APIs in core.
- Do not store callbacks or application command objects in bindings.
- Do not infer scope precedence from modifier order.
- Do not silently resolve duplicate same-scope bindings.
- Do not process the same input event twice through preview/bubble.
- Do not complete pending sequences across context or snapshot boundaries.
- Add tests for every normative rule before treating this contract as implemented.
