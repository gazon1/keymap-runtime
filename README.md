# Keymap Runtime

A Kotlin Multiplatform runtime for declarative, hierarchical keyboard keymaps.

The library resolves key chords and key sequences against nested scopes, manages
in-progress sequences, and exposes runtime keymap updates. It does **not** own
application commands, business logic, persistence, or focus policy.

## Quick start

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

The action identifiers are opaque strings. The application owns the mapping
from an action identifier to a command, the persistence of the user settings,
and the focus lifecycle. See the
[Consumer Integration Guide](docs/consumer-guide.md) for the complete workflow,
and the [examples](examples) for compile tested scenarios.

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
- iOS and Native targets.

## Project structure

- `keymap-core/` — pure Kotlin model, validator, runtime, and declarative DSL.
- `keymap-compose/` — Compose Multiplatform adapter; it depends on the core,
  never the other way round.
- `examples/` — executable usage examples, compile tested against the public API.
- `docs/` — architecture, API contract, public API, and consumer guide.

## Documentation

- [Architecture](docs/architecture.md) — the design contract.
- [Core API and Keyboard Semantics](docs/api-contract.md) — the normative
  runtime semantics.
- [Public API](docs/public-api.md) — the consumer facing API surface.
- [Consumer Integration Guide](docs/consumer-guide.md) — how an application
  integrates the runtime.

## Status

Early-stage project. Public API and runtime semantics are not stable yet.
See [Architecture](docs/architecture.md) for the current design contract.

## Build

```bash
./gradlew build
```

The build covers the Android and the JVM Desktop targets.

## License

MIT — see [LICENSE](LICENSE).

## JitPack

The library is published as two separate modules. Add JitPack to dependency
resolution and select the modules your application uses:

```kotlin
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://jitpack.io")
    }
}

dependencies {
    implementation("com.github.gazon1.keymap-runtime:keymap-core:<version>")
    implementation("com.github.gazon1.keymap-runtime:keymap-compose:<version>")
}
```

Use an immutable release tag such as `v0.1.0` as the dependency version.
See [Releases](docs/releases.md) for the automated release and publication
policy.
