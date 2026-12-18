package io.leafbook.app

import android.app.Application
import android.util.Log
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.common.log.LogLevel
import io.leafbook.core.common.log.LogSink
import io.leafbook.core.data.AppGraph

class LeafBookApp : Application() {
    /** Built once, on the main thread, before any screen asks for it. */
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            AppLog.sink = LogSink { level, tag, message, error ->
                when (level) {
                    LogLevel.DEBUG -> Log.d(tag, message, error)
                    LogLevel.INFO -> Log.i(tag, message, error)
                    LogLevel.WARN -> Log.w(tag, message, error)
                    LogLevel.ERROR -> Log.e(tag, message, error)
                }
            }
        }
        graph = AppGraph.create(this, debug = BuildConfig.DEBUG)
    }
}
