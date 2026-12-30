package io.leafbook.core.datastore

import io.leafbook.core.model.AiConfig
import io.leafbook.core.model.AppSettings
import io.leafbook.core.model.Entitlement
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.TtsConfig
import io.leafbook.core.model.WebDavConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A [SettingsStore] that keeps everything in memory and forgets it with the process. Secrets are
 * held as given. Meant for tests, previews and tools that must not touch the user's settings.
 */
class MemorySettingsStore(
    settings: AppSettings = AppSettings(),
    readerConfig: ReaderConfig = ReaderConfig(),
    ttsConfig: TtsConfig = TtsConfig(),
    aiConfig: AiConfig = AiConfig(),
    webDavConfig: WebDavConfig = WebDavConfig(),
    webPairingCode: String = "",
    entitlement: Entitlement = Entitlement(),
) : SettingsStore {
    private val mutex = Mutex()

    private val settingsState = MutableStateFlow(settings)
    private val readerConfigState = MutableStateFlow(readerConfig)
    private val ttsConfigState = MutableStateFlow(ttsConfig)
    private val aiConfigState = MutableStateFlow(aiConfig)
    private val webDavConfigState = MutableStateFlow(webDavConfig)
    private val webPairingCodeState = MutableStateFlow(webPairingCode)
    private val entitlementState = MutableStateFlow(entitlement)

    override val settings: Flow<AppSettings> get() = settingsState
    override val readerConfig: Flow<ReaderConfig> get() = readerConfigState
    override val ttsConfig: Flow<TtsConfig> get() = ttsConfigState
    override val aiConfig: Flow<AiConfig> get() = aiConfigState
    override val webDavConfig: Flow<WebDavConfig> get() = webDavConfigState
    override val webPairingCode: Flow<String> get() = webPairingCodeState
    override val entitlement: Flow<Entitlement> get() = entitlementState

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) = update(settingsState, transform)
    override suspend fun updateReaderConfig(transform: (ReaderConfig) -> ReaderConfig) = update(readerConfigState, transform)
    override suspend fun updateTtsConfig(transform: (TtsConfig) -> TtsConfig) = update(ttsConfigState, transform)
    override suspend fun updateAiConfig(transform: (AiConfig) -> AiConfig) = update(aiConfigState, transform)
    override suspend fun updateWebDavConfig(transform: (WebDavConfig) -> WebDavConfig) = update(webDavConfigState, transform)
    override suspend fun updateWebPairingCode(code: String) = update(webPairingCodeState) { code }
    override suspend fun updateEntitlement(transform: (Entitlement) -> Entitlement) = update(entitlementState, transform)

    private suspend fun <T> update(state: MutableStateFlow<T>, transform: (T) -> T) {
        mutex.withLock { state.value = transform(state.value) }
    }
}
