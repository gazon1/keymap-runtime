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

- `lib/` — current KMP library module; its module boundaries will be refined
  as the core/Compose artifact contract is established.
- `examples/` — executable usage examples.
- `docs/` — architecture and API decisions.

## Status

Early-stage project. Public API and runtime semantics are not stable yet.
See [Architecture](docs/architecture.md) for the current design contract.

## Build

```bash
./gradlew build
```

## License

MIT — see [LICENSE](LICENSE).