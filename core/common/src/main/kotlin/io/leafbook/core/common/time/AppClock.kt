package io.leafbook.core.common.time

/** Source of "now" in epoch milliseconds, injectable so time-based logic can be tested. */
fun interface AppClock {
    fun now(): Long
}

object SystemAppClock : AppClock {
    override fun now(): Long = System.currentTimeMillis()
}
