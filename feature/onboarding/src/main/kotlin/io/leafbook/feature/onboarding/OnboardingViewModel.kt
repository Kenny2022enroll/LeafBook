package io.leafbook.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.leafbook.core.common.AppResult
import io.leafbook.core.data.AppGraph
import io.leafbook.core.model.AppSettings
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.WebDavConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the quick setup has in hand: the settings as they are now, and what the WebDAV test said. */
data class OnboardingUiState(
    val config: ReaderConfig = ReaderConfig(),
    val settings: AppSettings = AppSettings(),
    val webDav: WebDavConfig = WebDavConfig(),
    val testingWebDav: Boolean = false,
    /** The result of the last connection test: empty until one was run. */
    val webDavResult: String = "",
    val webDavOk: Boolean? = null,
)

/**
 * Writes each choice straight through to the settings store, the way the settings screen does,
 * so the first book opens with the page already set as asked.
 */
class OnboardingViewModel(private val graph: AppGraph) : ViewModel() {
    private val work = MutableStateFlow(Work())

    private data class Work(
        val testingWebDav: Boolean = false,
        val result: String = "",
        val ok: Boolean? = null,
    )

    val state: StateFlow<OnboardingUiState> = combine(
        graph.settings.readerConfig,
        graph.settings.settings,
        graph.settings.webDavConfig,
        work,
    ) { config, settings, webDav, work ->
        OnboardingUiState(
            config = config,
            settings = settings,
            webDav = webDav,
            testingWebDav = work.testingWebDav,
            webDavResult = work.result,
            webDavOk = work.ok,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OnboardingUiState())

    fun updateReader(transform: (ReaderConfig) -> ReaderConfig) {
        viewModelScope.launch { runCatching { graph.settings.updateReaderConfig(transform) } }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { runCatching { graph.settings.updateSettings(transform) } }
    }

    fun updateWebDav(transform: (WebDavConfig) -> WebDavConfig) {
        viewModelScope.launch {
            // The password is sealed by the keystore; on a device where that fails the reader
            // is told, not crashed out of the setup.
            val saved = runCatching { graph.settings.updateWebDavConfig(transform) }
            work.value = work.value.copy(
                result = if (saved.isFailure) "密码没能加密保存：这台设备的安全存储不可用" else "",
                ok = if (saved.isFailure) false else work.value.ok,
            )
        }
    }

    /** Checks the server as it is written now, which may not be saved yet. */
    fun testWebDav() {
        if (work.value.testingWebDav) return
        val config = state.value.webDav
        if (config.url.isBlank()) {
            work.value = work.value.copy(result = "先填写服务器地址", ok = false)
            return
        }
        viewModelScope.launch {
            work.value = work.value.copy(testingWebDav = true, result = "", ok = null)
            // Every keystroke is a write that may still be on its way; wait for the last one,
            // but not forever: one that could not be saved never arrives.
            withTimeoutOrNull(WAIT_FOR_SAVE_MILLIS) { graph.settings.webDavConfig.first { it == config } }
            val outcome = when (val result = graph.sync.testConnection()) {
                is AppResult.Success -> "连接成功，${config.remoteDir.ifBlank { "/leafbook" }} 可以写入" to true
                is AppResult.Failure -> (result.message ?: "连接失败") to false
            }
            work.value = Work(result = outcome.first, ok = outcome.second)
        }
    }

    class Factory(private val graph: AppGraph) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = OnboardingViewModel(graph) as T
    }

    private companion object {
        const val WAIT_FOR_SAVE_MILLIS = 3_000L
    }
}
