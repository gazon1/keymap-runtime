# Public API of the Keymap Runtime

Status: Implemented by issue #10. The normative runtime semantics stay in
[Core API and Keyboard Semantics](api-contract.md); this document describes the
consumer facing surface that sits on top of it.

The public API is split over two artifacts:

- `keymap-core` — pure Kotlin model, validator, runtime, and the declarative
  DSL. No Compose, no Android, no AWT.
- `keymap-compose` — the Compose Multiplatform adapter. Depends on core,
  never the other way round.

Both artifacts target Android and JVM Desktop only.

## 1. Declarative keymap DSL

### 1.1 Entry points

```kotlin
package io.github.gazon1.keymap.core.dsl

public fun keymap(
    prefixTimeoutMillis: Long = KeymapConfig.DEFAULT_PREFIX_TIMEOUT_MILLIS,
    block: KeymapBuilderScope.() -> Unit,
): KeymapConfig

public fun keymapDraft(
    prefixTimeoutMillis: Long = KeymapConfig.DEFAULT_PREFIX_TIMEOUT_MILLIS,
    block: KeymapBuilderScope.() -> Unit,
): KeymapDraft
```

`keymap { }` is the fail fast variant for declarations that ship with the
application: an invalid declaration throws `IllegalArgumentException` with the
diagnostic message. `keymapDraft { }` is the tolerant variant: invalid
declarations are skipped and reported as diagnostics, so a host can reject the
whole draft and keep the previously active configuration.

Both variants build the very same immutable `KeymapConfig` that the runtime
consumes. The DSL is a builder over the core model, never a second
configuration representation.

### 1.2 Scopes, bindings, and sequences

```kotlin
public class KeymapBuilderScope internal constructor() {
    public fun scope(id: String, parent: String? = null, block: ScopeBuilderScope.() -> Unit)
}

public class ScopeBuilderScope internal constructor(...) {
    public fun bind(keys: String, action: String)
    public fun bind(sequence: KeySequence, action: String)
    public fun bind(sequence: KeySequence, action: ActionId)
    public fun sequence(prefix: String, block: SequenceBuilderScope.() -> Unit)
}

public class SequenceBuilderScope internal constructor(...) {
    public fun bind(keys: String, action: String)
    public fun bind(sequence: KeySequence, action: String)
    public fun bind(sequence: KeySequence, action: ActionId)
    public fun sequence(prefix: String, block: SequenceBuilderScope.() -> Unit)
}
```

Example:

```kotlin
val defaults = keymap {
    scope("global") {
        bind("Ctrl+K", action = "tasks.create")
        sequence("Space") {
            bind("t c", action = "tasks.complete")
        }
    }

    scope("task-list", parent = "global") {
        bind("Enter", action = "tasks.edit")
    }
}
```

Rationale:

- `bind` accepts the compact textual notation (`"Ctrl+K"`, `"Space t c"`) for
  readability and typed `KeySequence` values for hosts that build strokes
  programmatically. Both produce the same binding.
- `sequence(prefix) { }` expresses a local leader without naming any
  application concept: the block declares the continuation of the prefix, so
  `sequence("Space") { bind("t c", action = "tasks.complete") }` declares the
  binding `"Space t c"`. Nested `sequence` blocks compose prefixes.
- Only opaque action identifiers are bound. The library has no command
  registry, no callback, and no executor.
- Timeout behaviour is not a DSL concept: the timeout is a property of the
  configuration, and the prefix/timeout semantics stay exactly as specified in
  section 5 of the API contract.

### 1.3 Building a configuration from runtime data

The DSL is not the only way to build a configuration. Settings, a database, or a
network response are described by plain data:

```kotlin
public sealed interface BindingSpec {
    public val action: String

    public data class ByNotation(
        public val keys: String,
        override public val action: String,
    ) : BindingSpec

    public data class BySequence(
        public val sequence: KeySequence,
        override public val action: String,
    ) : BindingSpec
}

public data class ScopeSpec(
    public val id: String,
    public val parent: String? = null,
    public val bindings: List<BindingSpec> = emptyList(),
)

public data class KeymapSpec(
    public val prefixTimeoutMillis: Long = KeymapConfig.DEFAULT_PREFIX_TIMEOUT_MILLIS,
    public val scopes: List<ScopeSpec> = emptyList(),
)

public fun keymapFrom(spec: KeymapSpec): KeymapDraft
```

`keymapFrom` reports invalid declarations as diagnostics and skips them, so a
host can reject the whole draft. The produced `KeymapDraft` holds the same
`KeymapConfig` type that the DSL produces:

```kotlin
public data class KeymapDraft(
    public val config: KeymapConfig,
    public val diagnostics: List<KeymapDiagnostic>,
) {
    public val isValid: Boolean
}
```

No user binding change requires editing source code, regenerating Kotlin, or
recompiling the application.

## 2. Sequence runtime

The runtime processes one normalized key-down event at a time and keeps the
state of a pending sequence between the events.

```kotlin
package io.github.gazon1.keymap.core

public interface KeymapRuntime {
    public fun process(
        input: KeyInput,
        scopePath: ScopePath,
        context: ContextId,
        nowMillis: Long,
    ): KeymapResult

    public fun advanceTime(nowMillis: Long): KeymapResult
    public fun cancel(): KeymapResult
    public fun replaceConfig(config: KeymapConfig): ValidationResult

    public val configVersion: Long
    public val activeConfig: KeymapConfig
    public val pending: PendingSequence?
    public fun continuationCandidates(): List<KeySequence>
}
```

### 2.1 Results

| Result | Meaning | Claims the event |
|---|---|---|
| `Unmatched` | No binding of the active path matched. | no |
| `Pending` | A prefix was matched and the runtime waits for a continuation. | yes |
| `Resolved` | A binding was resolved and the host dispatches the action. | yes |
| `Cancelled` | The pending sequence was cancelled. `fallbackActionId` carries the action of the shorter complete binding, if there is one. | no |
| `InvalidInput` | The event was rejected, for example because its identifier was already used. | no |
| `ContextChanged` | The context changed: `cancellation` describes the old pending sequence and `current` is the result of the current event. | delegates to `current` |

The `claimed` flag always describes the current input event. A fallback action
belongs to an earlier event: the host dispatches it separately and leaves the
current event to the regular input handling. The runtime never replays an
event.

### 2.2 Host responsibilities

- The host owns the monotonic clock. The runtime never reads a clock itself.
- The host calls `advanceTime(nowMillis)` before it submits an event whose
  timestamp is at or beyond the deadline of a pending sequence. The runtime
  protects itself against a host that does not: it cancels the expired
  sequence and reports its fallback, and the current event is not processed.
- The host dispatches the fallback action of a cancellation or of a timeout.
  The runtime resolves the action identifier and never executes it.
- The host calls `cancel()` when a pending sequence became irrelevant.
- The runtime is single-thread confined: the host serializes `process`,
  `advanceTime`, `cancel`, and `replaceConfig`.

### 2.3 Prefix, timeout, and cancellation

- A binding that is complete and the prefix of a longer binding waits for the
  longer sequence. The timeout resolves the shorter binding.
- A continuation stays in the scope that started the sequence: a deeper scope
  keeps the whole sequence, and an ancestor scope never continues it.
- An invalid continuation cancels the pending sequence. The current stroke is
  not claimed and never replayed.
- A change of the context identity or of the active scope path cancels the
  pending sequence before the current event is evaluated.
- A published configuration cancels the pending sequence.
- Every successful continuation that stays pending establishes a new deadline.

## 3. Compose integration API

```kotlin
package io.github.gazon1.keymap.compose

public fun Modifier.keymapHandler(
    runtime: KeymapRuntime,
    scopePath: ScopePath,
    context: ContextId,
    onAction: (ActionId) -> Unit,
    nowMillis: () -> Long = ::monotonicNowMillis,
): Modifier

public fun monotonicNowMillis(): Long
```

Usage:

```kotlin
Column(
    modifier = Modifier
        .focusRequester(focusRequester)
        .keymapHandler(
            runtime = runtime,
            scopePath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list"))),
            context = ContextId("task-list"),
            onAction = { actionId -> dispatcher.dispatch(actionId) },
        ),
) {
    // ...
}
```

Host responsibilities:

- The host owns the runtime instance and keeps it confined to one thread.
- The host supplies the active scope path and the opaque context identity, and
  updates them when the effective focus owner or interaction context changes.
- The host maps the resolved action identifier to application behaviour. The
  adapter never executes anything.
- The host owns focus. The adapter never requests, moves, or restores focus.

Adapter guarantees:

- The modifier observes key events in the preview phase only, so one physical
  key press reaches the runtime at most once, also when the subtree observes
  the event in the bubble phase.
- Only claimed events are consumed; every other event stays available to the
  regular input handling of the subtree.
- Key-up events are never submitted to the runtime. They only mark a key as
  released, so that the next key-down of the same key is an initial press and
  not an auto-repeat.
- An auto-repeat is submitted as a repeat. The runtime ignores it, so it never
  advances a sequence and never claims the event.
- Text input and IME composition never produce a shortcut stroke: the adapter
  only observes key events and never synthesizes a stroke from committed text.
- The platform modifiers are normalized at the boundary of the adapter: the
  platform command modifier maps to `META`, and the order of the modifiers is
  irrelevant.
- When the modifier leaves the composition, the pending sequence is cancelled
  and the pending timeout job is disposed.
- A pending sequence is resolved by the timeout of the host supplied monotonic
  clock, never by wall-clock time.
- An expired pending sequence is resolved before the next key event is
  processed: the adapter advances the runtime clock, dispatches the outcome of
  the expired sequence, and only then submits the new event.
- The modifier never requests, moves, or restores focus.

Lifecycle boundaries:

| Boundary | Behaviour |
|---|---|
| Attach | The modifier starts observing key events of the subtree. |
| Detach | The pending sequence is cancelled and the timeout job is disposed. |
| Context change | The host passes a new `ContextId`; the runtime cancels the pending sequence before the next event, and the adapter forgets the keys that are still held. |
| Timeout | The adapter calls `advanceTime`, which resolves or cancels the pending sequence. |
| Configuration replacement | The host calls `runtime.replaceConfig`; a successful replacement cancels the pending sequence. |

## 4. Live reconfiguration workflow

The host owns persistence; the runtime only accepts complete candidate
configurations.

```kotlin
val runtime = DefaultKeymapRuntime(defaults)

// 1. Load built-in defaults and apply user overrides into a candidate spec.
val candidate: KeymapSpec = loadUserSettings()

// 2. Build the candidate and collect the diagnostics of invalid declarations.
val draft = keymapFrom(candidate)

// 3. Publish the candidate only when it is valid; the runtime validates again.
val validation = runtime.replaceConfig(draft.config)
if (!validation.isValid) {
    // The previous configuration and its pending state stay active.
    showDiagnostics(validation.diagnostics)
}
```

- Built-in defaults are declared with `keymap { }` in source code.
- User overrides are stored by the host and turned into a `KeymapSpec`.
- `replaceConfig` validates the complete candidate synchronously and publishes
  it as one atomic snapshot; the next event observes either the previous or the
  new configuration, never a mixture.
- A successful replacement takes effect immediately; no restart and no
  recompilation is needed.
- An invalid or conflicting candidate is rejected, and the last valid active
  configuration stays usable. Diagnostics are available to the host for a
  settings screen.
- `runtime.configVersion` increases with every published configuration, which
  lets a host detect that the active configuration changed. A rejected
  candidate does not increase it.
- A published configuration cancels a pending sequence: a prefix that started
  under the previous snapshot cannot complete under the new one. A rejected
  candidate keeps the pending sequence untouched.
- The diagnostics of a rejected candidate are stable and ordered: scope path,
  then sequence, then diagnostic kind. They name the conflicting scope paths
  and the conflicting action identifiers, so a settings screen can show what
  has to be fixed.

### 4.1 Concurrency contract

The runtime is single-thread confined in v1. The host serializes `process`,
`advanceTime`, `cancel`, and `replaceConfig`, for example with a dispatcher that
owns the runtime. The library adds no locks, no atomic references, and no
coroutine synchronization: a synchronous event always observes exactly one
configuration, because a replacement cannot interleave with it on the confined
thread. Cross-thread access needs a separate decision and is out of scope for
v1.

## 5. Resolution and introspection

### 5.1 Stateless resolution

The runtime resolves strokes against the deepest scope of the active path that
declares a candidate. The same rule is available without any runtime state, so
that hosts and tests can resolve a stroke against a snapshot directly:

```kotlin
package io.github.gazon1.keymap.core

public object KeymapResolver {
    public fun resolve(
        config: KeymapConfig,
        scopePath: ScopePath,
        matchedStrokes: List<KeyStroke>,
        stroke: KeyStroke,
        ownerScopeId: ScopeId? = null,
    ): KeymapMatch?

    public fun continuations(
        config: KeymapConfig,
        scopePath: ScopePath,
        matchedStrokes: List<KeyStroke>,
    ): List<KeySequence>

    public fun fallbackAction(
        config: KeymapConfig,
        scopeId: ScopeId,
        sequence: KeySequence,
    ): ActionId?
}

public data class KeymapMatch(
    public val scopeId: ScopeId,
    public val actionId: ActionId?,
    public val hasLongerCandidates: Boolean,
)
```

- `resolve` returns the match of the deepest scope that declares a candidate.
  `actionId` is set when the matched sequence is complete, and
  `hasLongerCandidates` tells the caller that the prefix waits for a longer
  sequence.
- `ownerScopeId` restricts the search to the scope that started a sequence.
  The continuation of a pending sequence never leaves its scope, so a deeper
  scope keeps the whole sequence.
- `continuations` lists the sequences that would continue the given prefix.
- `fallbackAction` returns the action of a complete binding of the scope that
  owns a pending sequence. It is the fallback of a timeout and of an invalid
  continuation.

### 5.2 Introspection for host owned user interfaces

The runtime exposes stable information for a shortcut settings screen or a
Which-key style overlay. The library does not implement those interfaces.

```kotlin
package io.github.gazon1.keymap.core

public object KeymapIntrospection {
    public fun scopes(config: KeymapConfig): List<ScopeInfo>
    public fun scope(config: KeymapConfig, scopeId: ScopeId): ScopeInfo?
    public fun continuations(
        config: KeymapConfig,
        scopePath: ScopePath,
        prefix: KeySequence,
    ): List<KeySequence>
}

public data class ScopeInfo(
    public val id: ScopeId,
    public val parentId: ScopeId?,
    public val bindings: List<BindingInfo>,
)

public data class BindingInfo(
    public val sequence: KeySequence,
    public val actionId: ActionId,
    public val notation: String,
)
```

The runtime itself exposes the state that a Which-key overlay needs:

```kotlin
public interface KeymapRuntime {
    public val configVersion: Long
    public val activeConfig: KeymapConfig
    public val pending: PendingSequence?
    public fun continuationCandidates(): List<KeySequence>
}
```

- `KeymapIntrospection.scopes` describes the scope tree and the bindings of
  every scope, including the compact notation of each binding, which is what a
  settings screen renders.
- `continuationCandidates` lists the sequences that would continue the pending
  prefix; the deepest active scope that declares a continuation wins, exactly
  like during resolution.
- `pending` exposes the matched prefix, its scope, and its deadline.

## 6. Deviations from the API contract

The implementation follows [Core API and Keyboard Semantics](api-contract.md).
The following points deserve an explicit note.

1. **Prefix relations are not reported as diagnostics.** Section 7 of the
   contract mentions a prefix warning as informational. The validator does not
   emit it, because the prefix behaviour is fully specified and a warning per
   prefix pair would be noise. The contract stays authoritative; only the
   diagnostic is omitted.
2. **A timeout is resolved before the next event is processed.** The contract
   describes `ContextChanged(cancellation, current)` for a context change
   only, and the implementation follows that rule: `ContextChanged` is never
   used for an expired sequence. The adapter resolves an expired sequence in a
   separate step before it submits the next event. It calls `advanceTime` with
   the current host time, dispatches the resolved action or the fallback of
   the cancelled sequence, and only then processes the new event against an
   empty sequence state. The claimed flag of the new event therefore never
   depends on the outcome of the expired sequence, and a fallback of a
   shorter complete binding is never lost.
3. **Diagnostics of a rejected replacement** are returned by
   `replaceConfig` in the same order as the validation of the initial
   configuration: scope path, then sequence, then diagnostic kind.
4. **Naming.** The contract lists proposed names. The implementation uses
   `KeymapConfig`, `ScopeDefinition`, `Binding`, `KeymapRuntime`,
   `DefaultKeymapRuntime`, `KeymapValidator`, and `KeymapIntrospection`; the
   semantics of each of them are the ones fixed by the contract.
5. **A continuation stays in the scope that started the sequence.** The
   contract describes the precedence per stroke. The implementation keeps the
   whole sequence in the scope that matched its first stroke, so a deeper scope
   is never continued by an ancestor scope and the fallback of a pending
   sequence is always the complete binding of that scope.

## 7. Examples

The `examples` module contains compile tested scenarios for every required case:

| Scenario | Function |
|---|---|
| Compact global keymap with chords and sequences | `KeymapExamples.compactGlobalKeymap()` |
| Nested scopes and local leader | `KeymapExamples.nestedScopesAndLocalLeader()` |
| Prefix binding that is also a prefix of a longer sequence | `KeymapExamples.prefixBinding()` |
| Configuration built from user settings | `KeymapExamples.configurationFromUserSettings()` |
| Host owned action dispatcher | `KeymapExamples.hostOwnedDispatcher()` |
| Compose attachment | `ComposeAttachmentExample.TaskListScreen` |
| Live update of a binding | `KeymapExamples.liveUpdate()` |
| Rejected invalid user configuration | `KeymapExamples.invalidUserConfiguration()` |
| Minimal pure core keymap with a nested scope | `KeymapSequenceExamples.minimalCoreKeymap()` |
| Invalid continuation with the fallback of the earlier prefix | `KeymapSequenceExamples.invalidContinuation()` |
| Context change that cancels a pending sequence | `KeymapSequenceExamples.contextChange()` |
| Diagnostics of a duplicated binding | `KeymapSequenceExamples.duplicateBindingDiagnostics()` |
