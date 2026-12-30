package io.leafbook.core.datastore

import io.leafbook.core.model.AiConfig
import io.leafbook.core.model.AppSettings
import io.leafbook.core.model.Entitlement
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.TtsConfig
import io.leafbook.core.model.WebDavConfig
import kotlinx.coroutines.flow.Flow

/**
 * Everything the app remembers between runs that is not book content: preferences, connection
 * details and what has been bought. Implementations must make every update atomic, so that two
 * updates in a row never overwrite each other.
 */
interface SettingsStore {
    val settings: Flow<AppSettings>
    val readerConfig: Flow<ReaderConfig>
    val ttsConfig: Flow<TtsConfig>

    /** The API key comes back decrypted. */
    val aiConfig: Flow<AiConfig>

    /** The password comes back decrypted. */
    val webDavConfig: Flow<WebDavConfig>

    /** The code a device has to present to reach the web reader; empty when there is none. */
    val webPairingCode: Flow<String>

    val entitlement: Flow<Entitlement>

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings)
    suspend fun updateReaderConfig(transform: (ReaderConfig) -> ReaderConfig)
    suspend fun updateTtsConfig(transform: (TtsConfig) -> TtsConfig)
    suspend fun updateAiConfig(transform: (AiConfig) -> AiConfig)
    suspend fun updateWebDavConfig(transform: (WebDavConfig) -> WebDavConfig)

    /** Stores the code a device has to present to reach the web reader. */
    suspend fun updateWebPairingCode(code: String)

    suspend fun updateEntitlement(transform: (Entitlement) -> Entitlement)
}

/**
 * Protects secrets at rest (the WebDAV password and the AI API key). The Android implementation
 * keeps its key in the hardware keystore, which never leaves the device; after a backup has been
 * restored onto another device the key is gone, and [decrypt] then returns null so that the
 * stored secret is dropped and the user is asked for it again.
 */
interface SecretCipher {
    /** Returns [plain] wrapped so that it can be stored; empty stays empty. */
    fun encrypt(plain: String): String

    /** Returns the secret behind [encoded], or null when it can no longer be opened. */
    fun decrypt(encoded: String): String?
}
