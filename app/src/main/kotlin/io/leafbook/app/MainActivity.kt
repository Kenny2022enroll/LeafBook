package io.leafbook.app

import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.leafbook.feature.reader.ReaderVolumeKeys
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** A book handed to the app by another one: a file manager, a browser download, a chat app. */
    private val incomingUri = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readIntent(intent)
        val graph = (application as LeafBookApp).graph
        // The web reader is served by a foreground service, which may only be started while the
        // app is in front of the reader.
        (application as LeafBookApp).watchWebServer()
        setContent {
            LeafBookRoot(
                graph = graph,
                incomingUri = incomingUri,
                onUriHandled = { incomingUri.value = null },
            )
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_VIEW) {
            intent.data?.let { incomingUri.value = it }
        }
    }

    /**
     * While the reader is open the volume keys turn pages, which is how a phone is held while
     * reading. Nothing else in the app touches them.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val handler = ReaderVolumeKeys.handler
        if (handler != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    handler(true)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    handler(false)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
