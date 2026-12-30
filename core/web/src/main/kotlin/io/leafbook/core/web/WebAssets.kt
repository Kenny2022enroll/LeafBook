package io.leafbook.core.web

import android.content.Context
import java.io.IOException

/**
 * The three files the browser needs: the page, its styles and its script.
 *
 * They travel inside the app, so the web reader works even when the network does not.
 */
interface WebAssets {
    /** The file called [name], or null when there is none. */
    fun read(name: String): ByteArray?
}

/** The files that are packed into the app. */
class PackagedAssets(private val context: Context) : WebAssets {
    override fun read(name: String): ByteArray? = try {
        context.assets.open("web/" + name).use { it.readBytes() }
    } catch (e: IOException) {
        null
    }
}
