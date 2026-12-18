package io.leafbook.core.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * How things move.
 *
 * LeafBook is slow on purpose. A page turn should feel like a page, a sheet should arrive like a
 * sheet, and a press should answer the finger at once but settle without bouncing. Nothing in
 * the interface overshoots: a reading app that jiggles is a reading app that gets in the way.
 */
object LeafMotion {

    /** The easing used for almost everything: quick out of the gate, unhurried at the end. */
    val ease: Easing = FastOutSlowInEasing

    /** A softer curve, for things that fade in from nothing. */
    val entrance: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** 140 ms: a press answering the finger. */
    fun <T> quick(): androidx.compose.animation.core.FiniteAnimationSpec<T> = tween(140, easing = ease)

    /** 220 ms: a chip filling in, a sheet arriving. */
    fun <T> standard(): androidx.compose.animation.core.FiniteAnimationSpec<T> = tween(220, easing = ease)

    /** 320 ms: something that takes the eye, like a dialog opening. */
    fun <T> slow(): androidx.compose.animation.core.FiniteAnimationSpec<T> = tween(320, easing = ease)

    /** The spring used for the switches, the sheets and the page of a chip. */
    fun <T> spring(damping: Float = 0.86f, stiffness: Float = 420f): SpringSpec<T> =
        spring(dampingRatio = damping, stiffness = stiffness)
}
