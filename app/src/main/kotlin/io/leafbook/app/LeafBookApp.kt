package io.leafbook.app

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.common.log.LogLevel
import io.leafbook.core.common.log.LogSink
import io.leafbook.core.data.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class LeafBookApp : Application() {
    /** Built once, on the main thread, before any screen asks for it. */
    lateinit var graph: AppGraph
        private set

    /** The work that belongs to the app as a whole, not to a screen. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Whether the web reader is already being watched; it only has to be set up once. */
    private var watchingWebServer = false

    override fun onCreate() {
        super.onCreate()
        // The lines go to the system's log, where a person with a cable can read them. A
        // release build that says nothing when something goes wrong leaves the reader with a
        // message and no way of finding out what happened.
        AppLog.sink = LogSink { level, tag, message, error ->
            when (level) {
                LogLevel.DEBUG -> Log.d(tag, message, error)
                LogLevel.INFO -> Log.i(tag, message, error)
                LogLevel.WARN -> Log.w(tag, message, error)
                LogLevel.ERROR -> Log.e(tag, message, error)
            }
        }
        if (!BuildConfig.DEBUG) {
            // The debug lines are for the development of the app itself; the rest is worth
            // keeping, because that is where a failure says what went wrong.
            AppLog.minLevel = LogLevel.INFO
        }
        graph = AppGraph.create(this, debug = BuildConfig.DEBUG)
    }

    /**
     * The web reader runs while the setting is on.
     *
     * The service is what keeps it alive when the phone is doing something else, so the switch
     * in the settings decides about the service and not about the server itself.
     *
     * Called when the app first comes to the front: a foreground service may only be started
     * while the reader can see the app.
     */
    fun watchWebServer() {
        if (watchingWebServer) return
        watchingWebServer = true
        scope.launch {
            graph.settings.settings
                .map { it.webServerEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    val intent = Intent(this@LeafBookApp, WebServerService::class.java)
                    try {
                        if (enabled) {
                            ContextCompat.startForegroundService(this@LeafBookApp, intent)
                        } else {
                            stopService(intent)
                        }
                    } catch (e: Exception) {
                        // The system may refuse to start a foreground service while the app is in
                        // the background. That is not a reason to take the app down with it.
                        AppLog.w("LeafBook.Web", "the web reader could not be started", e)
                    }
                }
        }
    }
}
