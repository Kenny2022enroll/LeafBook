package io.leafbook.core.model

import kotlinx.serialization.Serializable

/**
 * How a sentence is picked out of the page.
 *
 * Most screens can tell a tap from a hold, and the usual way to mark a sentence is to press and
 * hold it. Some screens cannot: a panel whose touch layer is faulty reports every press as a
 * click, so a finger may rest on the page for a second and the application still hears a tap —
 * the page turns instead of the sentence being marked, and the marking cannot be made at all.
 *
 * On such a screen the hold is gone, and the sentence has to be asked for in another way: two
 * taps in a row. The setting is here so that the reader can be told which way the screen in
 * front of it behaves, instead of guessing.
 */
@Serializable
enum class SelectGesture {
    /** Press and hold. The way every sound screen understands. */
    LONG_PRESS,

    /** Two taps in a row on the sentence. */
    DOUBLE_TAP,

    /** Either of the two. */
    BOTH,
}
