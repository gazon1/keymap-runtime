# Architecture

## Purpose

Keymap Runtime is a reusable Kotlin Multiplatform library for resolving keyboard
input into application-defined action identifiers. It provides the mechanics
behind hierarchical keymaps; the host application owns the meaning and execution
of actions.

The initial consumers are Android and JVM Desktop applications. No iOS or
Native target is in scope.

## Responsibility boundary

### This library owns

- Keyboard-stroke and key-sequence value models.
- Chords (simultaneous modifiers/keys) and ordered sequences.
- Keymap definitions and nested scopes.
- Deterministic binding resolution and precedence rules.
- Prefix handling, timeout decisions, and pending-sequence cancellation.
- Conflict analysis and validation of keymap configurations.
- Immutable configuration snapshots and runtime replacement.
- Compose Multiplatform event adapter, without taking focus ownership.

### The host application owns

- Stable command IDs, labels, descriptions, availability, and execution.
- Mapping resolved action IDs to application commands.
- Persistence and migration of user keybinding preferences.
- Screen/dialog/editor context and lifecycle.
- Focus acquisition, restoration, and traversal policy.
- Command Palette, menus, toolbar, Which-key presentation, and settings UI.

The runtime may expose neutral action identifiers and introspection data, but
must not depend on an application's command types or UI model.

## Proposed artifacts and source boundaries

Keep the public core independent of Compose and platform UI APIs. The Compose
adapter is a separate integration boundary and may depend on core. The build
realizes exactly two published artifacts:

- `keymap-core` — pure Kotlin core: key model, validator, runtime, and DSL.
- `keymap-compose` — Compose Multiplatform adapter, depends on `keymap-core`.

No additional modules exist for internal packages, and no module beyond those
two is planned.

The core should use common Kotlin APIs. Platform-specific keyboard event
translation belongs in the adapter. Initial supported integrations are Android
and JVM Desktop.

## Dependency policy

Every non-standard dependency has a consumer-facing reason. The core stays
dependency-free so that hosts can adopt it without pulling a UI or
concurrency stack into their application.

| Module | Dependency | Consumer-facing reason |
| --- | --- | --- |
| `keymap-core` | none | The core resolves key sequences synchronously on the host thread, so it needs no coroutines, no Flow, and no platform APIs. |
| `keymap-compose` | `compose.runtime` | Required to bind the adapter to the composition lifecycle and to cancel pending sequences when the modifier leaves the composition. |
| `keymap-compose` | `compose.ui` | Required to observe key events in the preview phase and to convert a platform key event into a normalized stroke. |
| `keymap-compose` | `kotlinx-coroutines-core` | Required to schedule the pending-sequence timeout that resolves a leader key when the host clock passes the deadline. |
| `examples` | `compose.foundation`, `compose.runtime`, `compose.ui` | Required only to render the sample user interface; the examples are not published as a library. |

`kotlinx-coroutines-test` is a test-only dependency of `keymap-compose` and
never reaches a published artifact.

## Runtime model

A host supplies a keymap configuration containing bindings from a key sequence
to an opaque action ID, plus scope hierarchy and precedence metadata.

For each keyboard event, the runtime receives:
- the normalized key stroke;
- the currently active scope path (or equivalent host context token);
- event phase information needed to distinguish press/release/repeat where
  supported by the host adapter.

The resolver returns an explicit outcome, such as:
- no match (event remains available to normal input handling);
- pending prefix (more input may complete a sequence);
- resolved action ID;
- cancellation or invalid continuation.

The exact public names and result types are fixed by the API contract and
listed in [Public API](public-api.md).

## Public API and semantic contract

The implementation-level decisions for key identity, event phases, scope
resolution, prefix/timeout behavior, result types, validation diagnostics,
context cancellation, and runtime threading are specified in
[Core API and Keyboard Semantics](api-contract.md). That document is the
normative contract for issues #4–#7; this overview remains the high-level
architecture boundary. The consumer facing surface is described in
[Public API](public-api.md).

## Required semantics

1. **No implicit focus ownership.** The library never requests, moves, or restores
   focus.
2. **No accidental event consumption.** An unmatched event must remain
   unconsumed. The adapter consumes only events the runtime explicitly claims.
3. **Single event application.** One physical key event must update sequence
   state at most once. Preview and bubbling handlers must not share a mutable
   matcher in a way that double-processes the event.
4. **Deterministic scope resolution.** Scope precedence is explicit and testable;
   it must not be inferred from Compose modifier order alone.
5. **Prefix bindings are supported.** A sequence may be both a complete binding
   and a prefix of a longer binding. The policy for waiting versus immediate
   resolution and timeout fallback must be explicit.
6. **Pending state is contextual.** A pending sequence is invalidated when the
   active scope/focus-owner context token changes, the host cancels it, the
   timeout expires, or an invalid continuation is received.
7. **Runtime updates are coherent.** A new immutable configuration is validated
   before publication. An event is processed against one configuration
   snapshot, never a partially-mutated set of bindings.
8. **Update invalidates pending input.** Replacing the active configuration
   cancels pending sequences; input started under an old snapshot is never
   completed against a new snapshot.
9. **Conflicts are explicit.** Exact duplicate bindings and ambiguous precedence
   are reported by validation. Prefix relationships are not automatically
   conflicts; they follow the documented prefix policy.
10. **No persistence.** Runtime accepts configurations from its host and does
    not read/write Room, DataStore, files, or preferences.

## Dynamic configuration

The runtime must support replacing keymaps while the application is running.
The host persists user changes and submits a complete candidate configuration.
The runtime validates it and publishes it as one coherent snapshot. The next
keyboard event observes either the previous or the new snapshot.

The implementation issue must define the concurrency contract explicitly:
whether runtime access is confined to one event thread or supports concurrent
updates/event processing. Do not claim thread-safe atomic replacement without
implementing and testing safe publication.

## Testing contract

Core behavior must be testable without Compose, Android, a window, or real
keyboard input. Use deterministic tests for:
- normalization and equality of strokes/sequences;
- exact matches, prefixes, scope precedence, and fallback;
- timeout boundaries and cancellation;
- invalid continuations and repeated key events;
- duplicate and ambiguous bindings;
- configuration replacement during a pending sequence;
- coherent snapshot visibility under the chosen concurrency contract.

Compose integration tests cover event routing and consumption only where
headless core tests cannot establish the behavior.

## Explicit non-goals for the first release

- Which-key UI and visual hints.
- Built-in keybinding editor or persistence.
- Full Vim modal editing or Doom Emacs compatibility.
- User-defined scripts/macros and plugin execution.
- Global OS-level hotkeys outside the application's own window.
- iOS/Native targets.
