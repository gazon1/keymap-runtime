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

The declarations are checked while they are collected, and the resulting
configuration is validated as a whole. `keymap { }` throws on every error of
the resulting configuration, for example a duplicate binding, an invalid scope
tree, or a non-positive prefix timeout. `keymapDraft { }` reports the errors
of the declarations and of the resulting configuration as diagnostics, and
`isValid` is false when either of them contains an error. A warning never
makes a configuration invalid.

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

It applies the same validation as `keymapDraft { }`: the diagnostics of the
draft cover the declarations and the resulting configuration, and the same
declarations produce the same configuration and the same diagnostics through
both paths.

No user binding change requires editing source code, regenerating Kotlin, or
recompiling the application.

## 2. Compose integration API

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
  key press reaches the runtime at most once.
- Only claimed events are consumed; every other event stays available to the
  regular input handling of the subtree.
- Key-up events are not submitted to the runtime, and an auto-repeat is
  detected by the keys that are currently held down: a repeated key-down does
  not advance a sequence and does not cancel a pending timeout.
- When the modifier leaves the composition, the pending sequence is cancelled
  and the pending timeout job is disposed.
- A pending sequence never survives a change of the context identity or of the
  scope path: the adapter cancels the pending sequence and the pending timeout
  as soon as the host publishes a new context or scope path, without waiting
  for the next key event, and the outcome of the abandoned sequence is not
  dispatched.
- A window that loses the focus may never deliver the key release of a held
  key. The adapter therefore forgets the held keys, the pending timeout, and
  the pending sequence when the window loses the focus, so that a later
  independent press of the same key is not mistaken for an auto-repeat.
- A composition without a window, for example a preview or a headless
  composition, has no focus state at all. The adapter keeps working there and
  does not track the focus of such a composition.
- A pending sequence is resolved by the timeout of the host supplied monotonic
  clock, never by wall-clock time.
- An expired pending sequence is resolved before the next key event is
  processed: the adapter advances the runtime clock, dispatches the outcome of
  the expired sequence, and only then submits the new event. A change of the
  context identity or of the scope path takes precedence over that timeout: the
  pending sequence is cancelled first, and the fallback of the abandoned
  sequence is not dispatched.

Lifecycle boundaries:

| Boundary | Behaviour |
|---|---|
| Attach | The modifier starts observing key events of the subtree. |
| Detach | The pending sequence is cancelled and the timeout job is disposed. |
| Context change | The host passes a new `ContextId` or a new scope path; the adapter cancels the pending sequence and the pending timeout right away. |
| Window focus loss | The adapter forgets the held keys and cancels the pending sequence and the pending timeout. |
| Timeout | The adapter calls `advanceTime`, which resolves or cancels the pending sequence. |
| Configuration replacement | The host calls `runtime.replaceConfig`; a successful replacement cancels the pending sequence. |

## 3. Live reconfiguration workflow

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
  lets a host detect that the active configuration changed.

## 4. Introspection for host owned user interfaces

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

### 4.1 Stateless resolution

The runtime resolves every stroke against the deepest scope of the active path
that declares a candidate. The same rule is available without any runtime
state, so that hosts and tests can resolve a stroke against a snapshot
directly:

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

- `resolve` returns the match of the deepest scope that declares a candidate
  for the given stroke. `actionId` is set when the matched sequence is
  complete, and `hasLongerCandidates` tells the caller that the prefix waits
  for a longer sequence.
- `ownerScopeId` restricts the search to a single scope. The runtime resolves
  every stroke against the whole active path, so it passes no owner; a host
  that keeps a sequence inside one scope can pass that scope instead.
- `continuations` lists the sequences that would continue the given prefix.
- `fallbackAction` returns the action of a complete binding of the scope that
  owns a pending sequence. It is the fallback of a timeout and of an invalid
  continuation.

## 5. Deviations from the API contract

The implementation follows [Core API and Keyboard Semantics](api-contract.md).
The following points deserve an explicit note.

1. **A timeout is resolved before the next event is processed.** The contract
   describes `ContextChanged(cancellation, current)` for a context change
   only, and the implementation follows that rule: `ContextChanged` is never
   used for an expired sequence. The adapter resolves an expired sequence in a
   separate step before it submits the next event. It calls `advanceTime` with
   the current host time, dispatches the resolved action or the fallback of
   the cancelled sequence, and only then processes the new event against an
   empty sequence state. The claimed flag of the new event therefore never
   depends on the outcome of the expired sequence, and a fallback of a
   shorter complete binding is never lost. A change of the context identity
   or of the scope path is applied before that timeout: the pending sequence
   is cancelled, and the fallback of the abandoned sequence is not dispatched.
2. **Diagnostics of a rejected replacement** are returned by
   `replaceConfig` in the same order as the validation of the initial
   configuration: scope path, then sequence, then diagnostic kind.
3. **Naming.** The contract lists proposed names. The implementation uses
   `KeymapConfig`, `ScopeDefinition`, `Binding`, `KeymapRuntime`,
   `DefaultKeymapRuntime`, `KeymapValidator`, and `KeymapIntrospection`; the
   semantics of each of them are the ones fixed by the contract.

## 6. Examples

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
