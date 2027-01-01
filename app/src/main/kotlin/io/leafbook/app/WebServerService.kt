package io.leafbook.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.data.AppGraph
import io.leafbook.core.web.WebReaderState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps the web reader alive while the phone does something else.
 *
 * A reader in a browser on the other side of the network is only useful as long as the phone
 * is awake and serving; a service in the foreground is what the system leaves alone. The
 * notification says which address to open, because that is the one thing the reader of the
 * browser has to know.
 */
class WebServerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var watching = false

    private val graph: AppGraph get() = (application as LeafBookApp).graph

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = graph.web
        // The notification goes up first: the system expects it right after the start.
        startForeground(NOTIFICATION_ID, notification(controller.state.value))

        if (!watching) {
            watching = true
            // The code is read before the door is opened: a device that has to present a code
            // may never be let in without one. Reading it waits for the disk, so the work
            // happens off the thread that draws the screen.
            scope.launch(Dispatchers.IO) {
                try {
                    controller.updatePairingCode(graph.settings.webPairingCode.first())
                    if (!controller.start()) {
                        // The port could not be opened. The settings screen says so.
                        stopSelf()
                        return@launch
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // A server that cannot be started is a thing the settings screen says;
                    // it must not take the app down with it.
                    AppLog.e(TAG, "the web reader could not be started", e)
                    stopSelf()
                    return@launch
                }
                acquireWakeLock()
                scope.launch {
                    graph.settings.webPairingCode.collect { code -> controller.updatePairingCode(code) }
                }
                scope.launch {
                    controller.state.collect { state -> notify(state) }
                }
            }
        } else {
            notify(controller.state.value)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        graph.web.stop()
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    /** The notification that says what to open. */
    private fun notification(state: WebReaderState): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when {
            state.running -> state.address
            state.problem.isNotEmpty() -> state.problem
            else -> "正在准备……"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("网页版正在运行")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_web)
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun notify(state: WebReaderState) {
        manager().notify(NOTIFICATION_ID, notification(state))
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "网页版", NotificationManager.IMPORTANCE_LOW).apply {
            description = "网页版在手机上的地址"
            setShowBadge(false)
        }
        manager().createNotificationChannel(channel)
    }

    private fun manager(): NotificationManager =
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /**
     * The phone stays awake while it serves: a reader on the other side of the network may
     * ask for the next chapter at any moment.
     */
    private fun acquireWakeLock() {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "leafbook:web")
        lock.setReferenceCounted(false)
        lock.acquire()
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    companion object {
        private const val CHANNEL_ID = "leafbook.web"
        private const val NOTIFICATION_ID = 0x1B0
        private const val TAG = "LeafBook.Web"
    }
}