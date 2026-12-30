package io.leafbook.core.model

import kotlinx.serialization.Serializable

/** Text-to-speech preferences. Engine and voice are platform-specific identifiers. */
@Serializable
data class TtsConfig(
    val engine: String? = null,
    val voice: String? = null,
    /** Speech rate multiplier, `0.5f` .. `3f`. */
    val rate: Float = 1f,
    /** Pitch multiplier, `0.5f` .. `2f`. */
    val pitch: Float = 1f,
    /** Stop after this many minutes; `0` means never. */
    val stopAfterMinutes: Int = 0,
)

/** Connection details of an OpenAI-compatible chat completions endpoint. */
@Serializable
data class AiConfig(
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    /** Ask before sending any book text to the endpoint. Off by default: text is private. */
    val confirmEachRequest: Boolean = true,
) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()
}

/** A WebDAV server used for self-hosted sync. [password] is stored encrypted, see `SecretStore`. */
@Serializable
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    /** Folder created on the server to hold the sync data. */
    val remoteDir: String = "/leafbook",
    val autoSync: Boolean = false,
    /** Sync original book files and covers in addition to notes, bookmarks, progress and settings. */
    val syncBooks: Boolean = true,
    /**
     * Also write the files other readers understand.
     *
     * The metadata of every book, a copy of its cover and a catalog of the library are written
     * into a folder of their own next to the sync data. The format this app uses is not touched:
     * the books stay where they are, and the new files only describe them.
     *
     * Off by default. It is for the reader who wants the same books to turn up in another app.
     */
    val compatFormat: Boolean = false,
    /**
     * Trust any certificate, including a self-signed one.
     *
     * Home servers - a Synology, a Nextcloud, a NAS with a certificate nobody signed - are the
     * normal case for a self-hosted sync, and without this the handshake fails before anything
     * can be synced. It is off until the reader asks for it, and it is asked for again for every
     * address that changes.
     */
    val allowSelfSigned: Boolean = false,
) {
    val isConfigured: Boolean get() = url.isNotBlank()
}

/** Capabilities that can be unlocked. Free builds always report every feature as unlocked. */
@Serializable
enum class ProFeature {
    /** Hosted, zero-config sync. Self-hosted WebDAV sync is always free. */
    CLOUD_SYNC,

    /** Summaries, explanations and translation served by LeafBook instead of the user's own key. */
    HOSTED_AI,

    /** Premium reading themes and fonts. */
    PREMIUM_THEMES,
}

@Serializable
enum class EntitlementTier {
    FREE,
    PRO,

    /** Bought outright, never expires. */
    LIFETIME,
}
