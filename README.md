# Keymap Runtime

A Kotlin Multiplatform runtime for declarative, hierarchical keyboard keymaps.

The library resolves key chords and key sequences against nested scopes, manages
in-progress sequences, and exposes runtime keymap updates. It does **not** own
application commands, business logic, persistence, or focus policy.

## Scope

- Pure Kotlin keymap model and resolver.
- Chords, multi-stroke sequences, leader-key patterns, and nested scopes.
- Explicit precedence and prefix/timeout semantics.
- Cancellation of pending sequences when the host context changes.
- Immutable configuration snapshots and validated runtime replacement.
- Compose Multiplatform adapter for Android and JVM Desktop.

## Non-goals

- Application command registry or command dispatcher.
- Navigation, screen lifecycle, or focus restoration policy.
- Persistence of user preferences.
- A built-in settings editor or Which-key UI.
- Full Vim/Emacs emulation, user scripting, or plugin execution.

## Project structure

- `keymap-core/` — pure Kotlin multiplatform library: key model, validator,
  runtime, and the declarative DSL. Targets Android and JVM Desktop.
- `keymap-compose/` — Compose Multiplatform adapter. Depends on `keymap-core`,
  never the other way round.
- `examples/` — executable, compile tested usage examples.
- `docs/` — architecture, the normative API contract, and the public API
  description.

## Usage

Declare the built-in keymap with the DSL:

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

val runtime = DefaultKeymapRuntime(defaults)
```

Attach the runtime to a Compose subtree. The host owns the scope path, the
context identity, and the mapping of action identifiers to behaviour:

```kotlin
Column(
    modifier = Modifier.keymapHandler(
        runtime = runtime,
        scopePath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list"))),
        context = ContextId("task-list"),
        onAction = { actionId -> dispatcher.dispatch(actionId) },
    ),
) {
    // ...
}
```

User bindings are described as data and published without recompiling the
application:

```kotlin
val draft = keymapFrom(loadUserSettings())
val validation = runtime.replaceConfig(draft.config)
```

The public API is described in [Public API](docs/public-api.md); the runtime
semantics are fixed by [Core API and Keyboard Semantics](docs/api-contract.md).

## Status

Early-stage project. Public API and runtime semantics are not stable yet.
See [Architecture](docs/architecture.md) for the current design contract.

## Build

```bash
./gradlew build
```

The build targets Android and JVM Desktop only. Android artifacts are produced
by `:keymap-core:assembleDebug` and `:keymap-compose:assembleDebug`, the desktop
tests run as `:keymap-core:jvmTest` and `:keymap-compose:jvmTest`.

## License

MIT — see [LICENSE](LICENSE).
