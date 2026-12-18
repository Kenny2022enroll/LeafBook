package io.leafbook.feature.onboarding

import android.content.Context

/** What the app shows over the shelf when it opens: an introduction, the changes, or nothing. */
enum class FirstRunPage {
    /** A fresh install: a few pages about the app, then the quick setup. */
    WELCOME,

    /** An update: what changed since the version that was seen last. */
    WHATS_NEW,
}

/** What the app remembers about the introductions and the change lists it has already shown. */
interface SeenVersions {
    /** The version whose pages were shown last; `0` when this install has never shown any. */
    fun lastSeen(): Int

    fun markSeen(versionCode: Int)
}

/** Keeps the seen version in the app's own preferences; it is this device's memory and is never synced. */
class PreferenceSeenVersions(context: Context) : SeenVersions {
    private val preferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun lastSeen(): Int = preferences.getInt(KEY, 0)

    override fun markSeen(versionCode: Int) {
        preferences.edit().putInt(KEY, versionCode).apply()
    }

    private companion object {
        const val FILE = "leafbook_first_run"
        const val KEY = "seen_version_code"
    }
}

/**
 * Decides what, if anything, opens over the shelf.
 *
 * A fresh install gets the introduction. An install that already has books but has never seen a
 * page is a reader who updated from a version before these pages existed: they are not new, and
 * what they want to know is what changed, not what a book is.
 */
object FirstRunGate {
    fun page(
        seenVersionCode: Int,
        currentVersionCode: Int,
        hasBooks: Boolean,
        notes: List<Release> = ReleaseNotes.between(seenVersionCode, currentVersionCode),
    ): FirstRunPage? = when {
        seenVersionCode >= currentVersionCode -> null
        seenVersionCode == 0 && !hasBooks -> FirstRunPage.WELCOME
        // Nothing recorded about an older version: only the current one can be spoken for.
        notes.isNotEmpty() -> FirstRunPage.WHATS_NEW
        else -> null
    }

    /**
     * The changes to show for [page]; empty for the introduction, which is not about changes.
     *
     * A reader from a version before these pages existed has nothing recorded, so only the
     * newest release is spoken for: the history of versions they lived through is not news.
     */
    fun changesFor(page: FirstRunPage, seenVersionCode: Int, currentVersionCode: Int): List<Release> = when {
        page == FirstRunPage.WELCOME -> emptyList()
        seenVersionCode == 0 -> listOfNotNull(ReleaseNotes.releases.filter { it.versionCode <= currentVersionCode }.maxByOrNull { it.versionCode })
        else -> ReleaseNotes.between(seenVersionCode, currentVersionCode)
    }
}
