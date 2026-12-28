# Consumer Integration Guide

Status: Describes the implemented public API of the keymap runtime.

The keymap runtime resolves keyboard shortcuts against nested scopes. It owns
the keymap mechanics only. Everything around the keymap belongs to the
application that consumes it.

- The normative runtime semantics are fixed in
  [Core API and Keyboard Semantics](api-contract.md).
- The public API surface is described in [Public API of the Keymap Runtime](public-api.md).
- The architecture is described in [Architecture](architecture.md).

## 1. Artifacts and targets

| Artifact | Content | Targets |
|---|---|---|
| `keymap-core` | Model, validator, runtime, declarative DSL | Android, JVM Desktop |
| `keymap-compose` | Compose Multiplatform adapter | Android, JVM Desktop |

The core artifact is pure Kotlin: it has no dependency on Compose, on Android,
or on AWT. The adapter depends on the core and never the other way round.
There is no iOS or Native target.

## 2. Quick start

Declare the bindings with the declarative DSL and create a runtime:

```kotlin
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.dsl.keymap

val keymap = keymap(prefixTimeoutMillis = 500) {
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

val runtime = DefaultKeymapRuntime(keymap)
```

The action identifiers are opaque strings. The application decides what
"tasks.create" means:

```kotlin
val dispatcher = ActionDispatcher()
dispatcher.on("tasks.create") { createTask() }
```

## 3. Event consumption

The host submits one normalized key-down event at a time:

```kotlin
val result = runtime.process(
    input = KeyInput(eventId = InputEventId(nextId()), stroke = stroke),
    scopePath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list"))),
    context = ContextId("task-list"),
    nowMillis = clock.nowMillis(),
)

if (result.claimed) {
    // The runtime owns the event: do not forward it to a text field.
}
```

The rules of the event stream:

- Only initial key-down events are candidates for resolution. Key-up events
  update the modifier bookkeeping of the adapter and are never submitted.
- An auto-repeat never advances a sequence and is never claimed. The adapter
  detects a repeat as a key-down without a preceding key-up.
- A duplicated event identifier is ignored and reported as
  `InvalidInput(DUPLICATE_EVENT_ID)`, so one physical press is never applied
  twice.
- An unmatched event stays available: the adapter consumes it only when the
  runtime claims it, so text input and the native shortcuts of an editor keep
  working.
- Text input and IME composition never produce a shortcut stroke.

## 4. Time, timeouts, and cancellation

The runtime has no clock. The host owns a monotonic clock and advances the
runtime explicitly:

```kotlin
runtime.process(input, scopePath, context, nowMillis = 1_000L) // Pending
runtime.advanceTime(1_500L) // Resolved or Cancelled
```

- The deadline of a pending sequence starts when the prefix becomes active.
- A valid continuation that stays pending establishes a new deadline.
- The host calls `advanceTime` before it submits an event whose timestamp is at
  or beyond the deadline. The runtime also protects itself against a host that
  does not: it resolves the expired prefix and reports its fallback, so a late
  event never continues an expired sequence.
- A timeout resolves the shorter complete binding when there is one, and
  cancels the sequence otherwise.

Cancellation reasons:

| Reason | Trigger |
|---|---|
| `HOST_REQUEST` | The host called `cancel()`. |
| `CONTEXT_CHANGED` | The host changed the context identity or the scope path. |
| `CONFIG_REPLACED` | A new configuration was published. |
| `TIMEOUT_WITHOUT_FALLBACK` | The deadline expired and no complete binding existed. |
| `INVALID_CONTINUATION` | The continuation did not match the pending sequence. |

A cancellation never claims the current event. When it carries a
`fallbackActionId`, the action belongs to an earlier event: the host dispatches
it separately and leaves the current event to the regular input handling. The
runtime never replays an event.

## 5. Scope precedence

- The host supplies the active scope path explicitly, from the root scope to
  the deepest active scope. The runtime never infers it from the structure of
  the UI.
- Every stroke of a sequence is resolved against the active scope path: the
  deepest scope that declares a candidate for that stroke wins, and an
  ancestor scope is consulted only when the deeper scope declares no candidate
  for that stroke.
- A sibling scope is never active at the same time, so identical sequences in
  two siblings are valid.
- An identical binding in a child scope shadows the binding of its ancestor and
  produces a warning, not an error.

## 6. Concurrency

The runtime is single-thread confined. The host serializes `process`,
`advanceTime`, `cancel`, and `replaceConfig`, for example with a dispatcher that
owns the runtime:

```kotlin
private val runtimeDispatcher = Dispatchers.Main.immediate
```

The library adds no locks, no atomic references, and no coroutine
synchronization. A synchronous event observes exactly one configuration,
because a replacement cannot interleave with it on the confined thread. Cross
thread access is out of scope for v1.

## 7. Live reconfiguration

The host owns persistence and builds a complete candidate configuration. The
runtime validates the candidate before it publishes it:

```kotlin
val draft = keymapFrom(loadUserSettings())
val validation = runtime.replaceConfig(draft.config)
if (!validation.isValid) {
    showDiagnostics(validation.diagnostics)
}
```

- A published configuration takes effect on the next event. No restart and no
  recompilation of the application is needed.
- A published configuration cancels a pending sequence: a prefix that started
  under the previous configuration cannot complete under the new one.
- A rejected candidate keeps the active configuration and the pending sequence.
- `runtime.configVersion` grows with every published configuration.

User bindings are data, not compiled source: a change of the settings of the
user never requires generated Kotlin code.

## 8. Compose Multiplatform

Attach the runtime to a subtree with the adapter:

```kotlin
Column(
    modifier =
        Modifier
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

- The adapter observes the key events in the preview phase, so one physical
  press reaches the runtime at most once.
- The adapter consumes an event only when the runtime claims it.
- The adapter never requests, moves, or restores focus. The host owns the
  focus, the focus requester, and the traversal order.
- The adapter never executes an action: the host maps the action identifier to
  the behaviour of the application.
- The adapter cancels the pending sequence whenever it is detached from the
  composition, and when the host changes the context identity or the scope
  path. The cleanup is repeatable: an attachment that is recreated because the
  scope path or the context identity changed cancels the pending sequence
  again, so the final cleanup of the modifier cancels it as well.

## 9. Introspection for host owned user interfaces

The runtime exposes the data that a settings screen or a Which-key overlay
needs, but it never renders them:

```kotlin
KeymapIntrospection.scopes(runtime.activeConfig)
KeymapIntrospection.continuations(runtime.activeConfig, scopePath, prefix)
runtime.pending
runtime.continuationCandidates()
```

## 10. The consumer boundary

The library owns the keymap mechanics only. The following belongs to the
consumer:

| Concern | Owner |
|---|---|
| Command registry and command identifiers | Application |
| Command execution and command availability | Application |
| Dispatching of the resolved action identifiers | Application |
| Persistence of the user settings | Application |
| Focus acquisition, restoration, and traversal | Application |
| Command palette | Application |
| Settings editor and shortcut editor | Application |
| Which-key overlay | Application |
| Navigation | Application |

The library deliberately offers no callback, no command object, no executor,
and no storage. An application that only needs a few shortcuts can map the
action identifiers to its own functions; an application with a command palette
maps them to its own registry.

## 11. Verification

The core behavior is covered by headless common tests, and the adapter by
common tests of the adapter module. The examples of the `examples` module are
compile tested against the public API:

```bash
./gradlew build
```
