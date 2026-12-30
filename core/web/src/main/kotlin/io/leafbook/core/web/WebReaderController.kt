package io.leafbook.core.web

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * What the web reader on this phone is doing.
 */
data class WebReaderState(
    val running: Boolean = false,
    /** The address other devices open, for example http://192.168.1.23:8137 */
    val address: String = "",
    val port: Int = 0,
    /** Why the server is not running, when it could not be started. */
    val problem: String = "",
)

/**
 * The web reader this phone serves.
 *
 * It owns the server and the books behind it: the phone hands out the books on its shelf and
 * takes the reading position and the marks back. The server listens on the whole network, so
 * the people on the same Wi-Fi can read along.
 */
class WebReaderController(
    private val context: Context,
    private val source: BookSource,
) {
    private val stateFlow = MutableStateFlow(WebReaderState())

    /** What the phone is doing now, for the settings screen and the notification. */
    val state: StateFlow<WebReaderState> = stateFlow.asStateFlow()

    /** The code a device has to present; empty when the network may come in uninvited. */
    @Volatile
    private var pairingCode: String = ""

    private var server: HttpServer? = null
    private var api: WebApi? = null

    /**
     * Starts the server.
     *
     * The wanted port is tried first; when another program is sitting on it, a free one is
     * taken instead, and the address that is then shown is the one that works.
     */
    fun start(port: Int = DEFAULT_PORT): Boolean {
        if (server != null) return true
        val api = WebApi(source, PackagedAssets(context)) { pairingCode }
        this.api = api
        for (candidate in listOf(port, ANY_PORT)) {
            val created = HttpServer(api, candidate)
            try {
                val actual = created.start()
                server = created
                stateFlow.value = WebReaderState(running = true, address = address(actual), port = actual)
                return true
            } catch (e: IOException) {
                created.close()
                if (candidate == ANY_PORT) {
                    stateFlow.value = WebReaderState(problem = "这个端口用不了：" + (e.message ?: "别的程序占着"))
                    return false
                }
            }
        }
        stateFlow.value = WebReaderState(problem = "这个端口用不了")
        return false
    }

    /** Stops the server and lets go of the books it had open. */
    fun stop() {
        server?.close()
        server = null
        api?.close()
        api = null
        // A server that could not be started keeps saying why; that is what the settings
        // screen shows.
        stateFlow.value = WebReaderState(problem = stateFlow.value.problem)
    }

    /** The code a device has to present from now on. */
    fun updatePairingCode(code: String) {
        pairingCode = code.trim()
    }

    companion object {
        /** The port the web reader listens on unless another one is asked for. */
        const val DEFAULT_PORT = 8137

        /** A port the system picks, when the wanted one is taken. */
        private const val ANY_PORT = 0

        /** The address of this phone in the network it is in, as the other devices see it. */
        fun address(port: Int): String {
            val ip = lanAddress() ?: return "本机地址:" + port
            return "http://" + ip + ":" + port
        }

        /** The first address of this phone that the people in the same network can reach. */
        private fun lanAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces()
                .toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { card -> card.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}