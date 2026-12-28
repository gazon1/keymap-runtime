package io.github.gazon1.keymap.core

/**
 * Copies that move a value behind the ownership boundary of the runtime.
 *
 * The public model is built from plain lists and sets, so a caller can keep a
 * reference to the collections it passed in. The runtime therefore copies every
 * value it keeps: a configuration, a pending sequence, and the strokes of an
 * event are owned by the runtime and never alias caller owned collections.
 */

internal fun KeymapConfig.ownedCopy(): KeymapConfig =
    KeymapConfig(
        scopes = scopes.map { it.ownedCopy() },
        prefixTimeoutMillis = prefixTimeoutMillis,
    )

internal fun ScopeDefinition.ownedCopy(): ScopeDefinition =
    ScopeDefinition(
        id = id,
        parentId = parentId,
        bindings = bindings.map { it.ownedCopy() },
    )

internal fun Binding.ownedCopy(): Binding =
    Binding(
        sequence = sequence.ownedCopy(),
        actionId = actionId,
    )

internal fun KeySequence.ownedCopy(): KeySequence =
    KeySequence(strokes = strokes.map { it.ownedCopy() })

internal fun KeyStroke.ownedCopy(): KeyStroke =
    KeyStroke(
        key = key,
        modifiers = modifiers.toSet(),
    )

internal fun ScopePath.ownedCopy(): ScopePath = ScopePath(ids = ids.toList())
