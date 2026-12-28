package io.github.gazon1.keymap.core

/**
 * Identifier of an input event within one adapter event stream.
 *
 * Identifiers are assigned monotonically by the adapter. The runtime ignores
 * duplicated identifiers so that one physical key press is never applied twice.
 *
 * @property value monotonically increasing identifier.
 */
@JvmInline
public value class InputEventId(public val value: Long)

/**
 * A normalized key-down event.
 *
 * @property eventId identifier of the event.
 * @property stroke normalized stroke produced by the key press.
 * @property isRepeat whether the event is an auto-repeat of a held key.
 */
public data class KeyInput(
    public val eventId: InputEventId,
    public val stroke: KeyStroke,
    public val isRepeat: Boolean = false,
)

/**
 * Opaque host context identity.
 *
 * The runtime compares context identities for equality only. The host changes
 * the context whenever the effective focus owner or interaction context
 * changes in a way that invalidates pending shortcuts.
 *
 * @property value context identity.
 */
@JvmInline
public value class ContextId(public val value: String)
