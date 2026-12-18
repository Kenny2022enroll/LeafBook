package io.leafbook.core.common.log

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/** Where log lines go. The Android app installs a `android.util.Log` sink; tests can capture lines. */
fun interface LogSink {
    fun log(level: LogLevel, tag: String, message: String, error: Throwable?)
}

/**
 * Tiny logging facade. The core modules are plain Kotlin and cannot call `android.util.Log`, so
 * they call this instead and the app decides what happens with the lines.
 */
object AppLog {
    @Volatile
    var sink: LogSink = LogSink { _, _, _, _ -> }

    @Volatile
    var minLevel: LogLevel = LogLevel.DEBUG

    fun d(tag: String, message: String) = log(LogLevel.DEBUG, tag, message, null)

    fun i(tag: String, message: String) = log(LogLevel.INFO, tag, message, null)

    fun w(tag: String, message: String, error: Throwable? = null) = log(LogLevel.WARN, tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) = log(LogLevel.ERROR, tag, message, error)

    private fun log(level: LogLevel, tag: String, message: String, error: Throwable?) {
        if (level.ordinal < minLevel.ordinal) return
        sink.log(level, tag, message, error)
    }
}
