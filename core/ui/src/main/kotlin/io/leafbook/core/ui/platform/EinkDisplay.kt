package io.leafbook.core.ui.platform

import android.os.Build
import io.leafbook.core.model.ReaderConfig

/**
 * Whether the screen this app runs on is an ink panel.
 *
 * An ink panel is not a screen with colours. It is a screen that shows sixteen shades of grey
 * and that keeps the picture it had until it is told to change. Two things follow, and the
 * reader has to answer both of them:
 *
 * - a page that changes has to be drawn whole, because a partial redraw leaves the words of
 *   the page before standing next to the words of the page now, and leaves the band of a
 *   selection that was dragged away standing where it was;
 * - nothing may move, because a movement is drawn twice and the panel shows both pictures.
 *
 * The device does not announce that it is an ink panel, so it is recognised by the names only
 * ink devices carry and by the system property they set.
 */
object EinkDisplay {
    /** True on a device with an ink panel. */
    val isEink: Boolean by lazy { detectDevice() }

    /** The names that only ink devices carry. */
    internal val NAMES: List<String> = listOf(
        "kindle", "kobo", "boox", "boyue", "onyx", "hanvon", "hanwang", "pocketbook",
        "remarkable", "meebook", "bigpanda", "likewise", "jdreader", "deda", "dasong",
        "iflytek", "ireader", "moyue",
        "eink", "e-ink", "inkcase", "oxoos", "moxee", "cybook", "tolino", "yibook", "supernote",
    )

    /**
     * Whether these four names and this property describe an ink panel.
     *
     * The names are matched anywhere in the string, because every vendor writes its own way:
     * "BOOX", "Boyue", "Onyx", "Hanvon" and "PocketBook" all appear in model names.
     */
    internal fun detect(product: String, brand: String, manufacturer: String, model: String, inkProperty: String?): Boolean {
        val property = inkProperty?.trim()?.lowercase()
        if (property == "1" || property == "true") return true
        val haystack = listOf(product, brand, manufacturer, model).joinToString(" ").lowercase()
        return NAMES.any { haystack.contains(it) }
    }

    private fun detectDevice(): Boolean = detect(
        product = Build.PRODUCT.orEmpty(),
        brand = Build.BRAND.orEmpty(),
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        inkProperty = inkProperty(),
    )

    /**
     * The `ro.eink` system property, which most ink devices set.
     *
     * It is read through reflection because the class is not part of the public API. A device
     * that does not let the app look simply does not answer, and then only its name is left.
     */
    private fun inkProperty(): String? = try {
        val method = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
        method.invoke(null, "ro.eink") as? String
    } catch (e: Throwable) {
        null
    }
}

/**
 * Whether the reader should treat the screen as an ink panel.
 *
 * `null` in the settings means "ask the device"; the reader may also be told.
 */
val ReaderConfig.readsOnInk: Boolean get() = einkMode ?: EinkDisplay.isEink
