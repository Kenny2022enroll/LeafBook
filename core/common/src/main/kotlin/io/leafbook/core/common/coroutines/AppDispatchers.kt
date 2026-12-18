package io.leafbook.core.common.coroutines

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The three dispatchers the app uses. Everything that needs a dispatcher takes this interface so
 * tests can substitute a `TestDispatcher` for all three.
 */
interface AppDispatchers {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}

object DefaultAppDispatchers : AppDispatchers {
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default

    // Resolved lazily so that pure JVM tests, which have no main dispatcher, can still build this object.
    override val main: CoroutineDispatcher by lazy { Dispatchers.Main.immediate }
}
