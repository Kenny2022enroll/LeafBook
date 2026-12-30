package io.leafbook.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.leafbook.core.model.AiConfig
import io.leafbook.core.model.AppSettings
import io.leafbook.core.model.Entitlement
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.TtsConfig
import io.leafbook.core.model.WebDavConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.IOException

private val SETTINGS = stringPreferencesKey("app_settings")
private val READER_CONFIG = stringPreferencesKey("reader_config")
private val TTS_CONFIG = stringPreferencesKey("tts_config")
private val AI_CONFIG = stringPreferencesKey("ai_config")
private val WEB_DAV_CONFIG = stringPreferencesKey("webdav_config")
private val WEB_PAIRING_CODE = stringPreferencesKey("web_pairing_code")
private val ENTITLEMENT = stringPreferencesKey("entitlement")

/**
 * Keeps each setting as one JSON document in DataStore. A document that cannot be read (an app
 * downgraded below a setting it no longer knows, a damaged file) falls back to the defaults
 * instead of taking the app down with it.
 */
class DataStoreSettingsStore(
    val dataStore: DataStore<Preferences>,
    private val secrets: SecretCipher,
    private val clock: io.leafbook.core.common.time.AppClock = io.leafbook.core.common.time.SystemAppClock,
) : SettingsStore {
    private val json = Json { ignoreUnknownKeys = true }

    override val settings: Flow<AppSettings> =
        stored(SETTINGS, { AppSettings() }) { json.decodeFromString<AppSettings>(it) }
    override val readerConfig: Flow<ReaderConfig> =
        stored(READER_CONFIG, { ReaderConfig() }) { json.decodeFromString<ReaderConfig>(it) }
    override val ttsConfig: Flow<TtsConfig> =
        stored(TTS_CONFIG, { TtsConfig() }) { json.decodeFromString<TtsConfig>(it) }
    override val aiConfig: Flow<AiConfig> = stored(AI_CONFIG, { AiConfig() }, ::readAi)
    override val webDavConfig: Flow<WebDavConfig> = stored(WEB_DAV_CONFIG, { WebDavConfig() }, ::readWebDav)
    override val webPairingCode: Flow<String> = stored(WEB_PAIRING_CODE, { "" }, ::readPairingCode)
    override val entitlement: Flow<Entitlement> =
        stored(ENTITLEMENT, { Entitlement() }) { json.decodeFromString<Entitlement>(it) }

    private fun <T : Any> stored(key: Preferences.Key<String>, default: () -> T, decode: (String) -> T): Flow<T> =
        dataStore.data
            // An unreadable file (no disk, a damaged one) reads as "nothing set yet".
            .catch { failure ->
                if (failure is IOException || failure is CorruptionException) emit(emptyPreferences()) else throw failure
            }
            .map { preferences -> preferences[key]?.let { runCatching { decode(it) }.getOrNull() } ?: default() }
            .distinctUntilChanged()

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) = update(
        SETTINGS,
        { AppSettings() },
        { json.decodeFromString<AppSettings>(it) },
        // The moment of the change is part of the settings: sync needs it to know which side is newer.
        { json.encodeToString(AppSettings.serializer(), it.copy(savedAt = clock.now())) },
        transform,
    )

    override suspend fun updateReaderConfig(transform: (ReaderConfig) -> ReaderConfig) = update(
        READER_CONFIG,
        { ReaderConfig() },
        { json.decodeFromString<ReaderConfig>(it) },
        { json.encodeToString(ReaderConfig.serializer(), it.copy(savedAt = clock.now())) },
        transform,
    )

    override suspend fun updateTtsConfig(transform: (TtsConfig) -> TtsConfig) = update(
        TTS_CONFIG,
        { TtsConfig() },
        { json.decodeFromString<TtsConfig>(it) },
        { json.encodeToString(TtsConfig.serializer(), it) },
        transform,
    )

    override suspend fun updateAiConfig(transform: (AiConfig) -> AiConfig) = update(
        AI_CONFIG,
        { AiConfig() },
        ::readAi,
        { json.encodeToString(AiConfig.serializer(), it.copy(apiKey = seal(it.apiKey))) },
        transform,
    )

    override suspend fun updateWebDavConfig(transform: (WebDavConfig) -> WebDavConfig) = update(
        WEB_DAV_CONFIG,
        { WebDavConfig() },
        ::readWebDav,
        { json.encodeToString(WebDavConfig.serializer(), it.copy(password = seal(it.password))) },
        transform,
    )

    override suspend fun updateWebPairingCode(code: String) = update(
        WEB_PAIRING_CODE,
        { "" },
        ::readPairingCode,
        { seal(it) },
        { code },
    )

    /** Nothing is sealed when there is nothing to protect, so a device with a broken keystore can still save the rest. */
    private fun seal(secret: String): String = if (secret.isEmpty()) "" else secrets.encrypt(secret)

    override suspend fun updateEntitlement(transform: (Entitlement) -> Entitlement) = update(
        ENTITLEMENT,
        { Entitlement() },
        { json.decodeFromString<Entitlement>(it) },
        { json.encodeToString(Entitlement.serializer(), it) },
        transform,
    )

    /**
     * The stored document with its secret opened. One that no longer opens – the keystore key is
     * gone after a backup was restored onto another device – comes back empty, so that the
     * interface asks for it again instead of failing with it forever.
     */
    private fun readAi(raw: String): AiConfig {
        val stored = json.decodeFromString<AiConfig>(raw)
        return if (stored.apiKey.isEmpty()) stored else stored.copy(apiKey = secrets.decrypt(stored.apiKey) ?: "")
    }

    /**
     * The pairing code of the web reader, opened.
     *
     * A code that no longer opens - the keystore key is gone after a backup was restored onto
     * another device - comes back empty, so that the network is served without one rather than
     * with a code nobody knows.
     */
    private fun readPairingCode(raw: String): String =
        if (raw.isEmpty()) "" else secrets.decrypt(raw) ?: ""

    private fun readWebDav(raw: String): WebDavConfig {
        val stored = json.decodeFromString<WebDavConfig>(raw)
        return if (stored.password.isEmpty()) stored else stored.copy(password = secrets.decrypt(stored.password) ?: "")
    }

    /** Reads, transforms and writes inside one `edit`, so concurrent updates never lose one another. */
    private suspend fun <T : Any> update(
        key: Preferences.Key<String>,
        default: () -> T,
        read: (String) -> T,
        write: (T) -> String,
        transform: (T) -> T,
    ) {
        dataStore.edit { preferences ->
            val current = preferences[key]?.let { runCatching { read(it) }.getOrNull() } ?: default()
            preferences[key] = write(transform(current))
        }
    }
}
