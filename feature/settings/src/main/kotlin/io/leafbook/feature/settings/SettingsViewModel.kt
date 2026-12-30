package io.leafbook.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.leafbook.core.common.AppResult
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.data.AppGraph
import io.leafbook.core.sync.SyncOutcome
import io.leafbook.core.sync.SyncStatus
import io.leafbook.core.web.WebReaderState
import io.leafbook.core.model.AiConfig
import io.leafbook.core.model.AppSettings
import io.leafbook.core.model.ShelfEntry
import io.leafbook.core.model.ShelfSizes
import io.leafbook.core.model.WebDavConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.random.Random

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val webDav: WebDavConfig = WebDavConfig(),
    val ai: AiConfig = AiConfig(),
    val bookCount: Int = 0,
    /** The first books on the shelf, for the picture of the shelf on the screen. */
    val shelf: List<ShelfEntry> = emptyList(),
    val testingWebDav: Boolean = false,
    val testingAi: Boolean = false,
    val syncing: Boolean = false,
    /** How the last automatic sync stood. */
    val syncStatus: SyncStatus = SyncStatus.Idle,
    /** What the web reader this phone serves is doing. */
    val webServer: WebReaderState = WebReaderState(),
    /** The code a device has to present to reach the web reader. */
    val pairingCode: String = "",
    val versionName: String = "",
)

/** What the settings screen is busy with, so a button can show it. */
sealed interface SettingsEvent {
    data class Message(val text: String) : SettingsEvent
}

/**
 * The settings screen's state holder.
 *
 * It writes every change straight through to the settings store, which keeps the screen simple
 * and means the reader picks up a new font size the moment the user moves the slider.
 */
class SettingsViewModel(
    private val graph: AppGraph,
    private val versionName: String,
) : ViewModel() {
    private val busy = MutableStateFlow(Work())
    private val events = Channel<SettingsEvent>(Channel.BUFFERED)
    val eventFlow = events.receiveAsFlow()
    private var webDavSave: Job? = null

    private data class Work(
        val testingWebDav: Boolean = false,
        val testingAi: Boolean = false,
        val syncing: Boolean = false,
    )

    val state: StateFlow<SettingsUiState> = combine(
        graph.settings.settings,
        graph.settings.webDavConfig,
        graph.settings.aiConfig,
        busy,
        graph.books.observeCount(),
        graph.books.observeShelf(),
        graph.sync.status,
        graph.web.state,
        graph.settings.webPairingCode,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val settings = values[0] as AppSettings
        @Suppress("UNCHECKED_CAST")
        val webDav = values[1] as WebDavConfig
        @Suppress("UNCHECKED_CAST")
        val ai = values[2] as AiConfig
        val work = values[3] as Work
        val count = values[4] as Int
        @Suppress("UNCHECKED_CAST")
        val shelf = values[5] as List<ShelfEntry>
        val syncStatus = values[6] as SyncStatus
        @Suppress("UNCHECKED_CAST")
        val webServer = values[7] as WebReaderState
        @Suppress("UNCHECKED_CAST")
        val pairingCode = values[8] as String
        SettingsUiState(
            settings = settings,
            webDav = webDav,
            ai = ai,
            bookCount = count,
            // A row never holds more than eight, and the picture shows one row.
            shelf = shelf.take(8),
            testingWebDav = work.testingWebDav,
            testingAi = work.testingAi,
            syncing = work.syncing,
            syncStatus = syncStatus,
            webServer = webServer,
            pairingCode = pairingCode,
            versionName = versionName,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(versionName = versionName))

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { graph.settings.updateSettings(transform) }
    }

    /**
     * Names how many books stand in a row.
     *
     * [ShelfSizes.AUTO_COLUMNS] hands the choice back to the shelf; the number named before is
     * kept, so that coming back to it brings the reader's own number back.
     */
    fun setColumns(columns: Int) {
        updateSettings {
            it.copy(
                shelfAutoColumns = columns == ShelfSizes.AUTO_COLUMNS,
                gridColumns = if (columns == ShelfSizes.AUTO_COLUMNS) it.gridColumns else columns,
            )
        }
    }

    fun updateWebDav(transform: (WebDavConfig) -> WebDavConfig) {
        // Every keystroke is a write. Each one waits for the one before it, and the last of them
        // is what a test or a sync waits for, so the server is never asked with half a password.
        val previous = webDavSave
        webDavSave = viewModelScope.launch {
            previous?.join()
            // The password is sealed by the keystore; on a device where that fails the reader is
            // told, not left with a password that silently did not save.
            val saved = runCatching { graph.settings.updateWebDavConfig(transform) }
            if (saved.isFailure) events.send(SettingsEvent.Message("密码没能加密保存：这台设备的安全存储不可用"))
        }
    }

    /** Waits until every change typed into the WebDAV form is in the settings store. */
    private suspend fun awaitWebDavSave() {
        webDavSave?.join()
    }

    /**
     * Turns the compatibility format on or off, and syncs right away.
     *
     * The files other readers understand only reach the server through a sync, so waiting for
     * the next one would leave the reader wondering whether the switch did anything.
     */
    fun setCompatFormat(on: Boolean) {
        if (busy.value.syncing) return
        viewModelScope.launch {
            // A password that was typed a moment ago has to reach the server before the sync,
            // or the sync is refused for the wrong reason.
            awaitWebDavSave()
            graph.settings.updateWebDavConfig { it.copy(compatFormat = on) }
            val config = graph.settings.webDavConfig.first()
            if (!config.isConfigured) {
                events.send(SettingsEvent.Message("填好服务器地址之后，这些文件才会写上去"))
                return@launch
            }
            busy.value = busy.value.copy(syncing = true)
            when (val result = graph.sync.syncNow()) {
                is AppResult.Success -> events.send(SettingsEvent.Message("兼容格式已" + if (on) "打开" else "关闭"))
                is AppResult.Failure -> events.send(SettingsEvent.Message(result.message ?: "同步失败"))
            }
            busy.value = busy.value.copy(syncing = false)
        }
    }

    /**
     * Turns the web reader on or off.
     *
     * The switch decides about the service that serves the web reader; the service is what
     * keeps it alive while the phone is doing something else.
     */
    fun setWebServerEnabled(on: Boolean) {
        viewModelScope.launch { graph.settings.updateSettings { it.copy(webServerEnabled = on) } }
    }

    /** Sets the code a device has to present to reach the web reader. */
    fun setPairingCode(code: String) {
        viewModelScope.launch { graph.settings.updateWebPairingCode(code.trim()) }
    }

    /** A new code, for when the old one is in the hands of someone else. */
    fun newPairingCode() {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val random = Random.Default
        val code = (1..6).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        setPairingCode(code)
    }

    fun updateAi(transform: (AiConfig) -> AiConfig) {
        viewModelScope.launch { graph.settings.updateAiConfig(transform) }
    }

    fun testWebDav() {
        if (busy.value.testingWebDav) return
        viewModelScope.launch {
            busy.value = busy.value.copy(testingWebDav = true)
            awaitWebDavSave()
            val config = graph.settings.webDavConfig.first()
            when (val result = graph.sync.testConnection()) {
                is AppResult.Success -> events.send(SettingsEvent.Message("连接成功，${config.remoteDir} 可以写入"))
                is AppResult.Failure -> events.send(SettingsEvent.Message(result.message ?: "连接失败"))
            }
            busy.value = busy.value.copy(testingWebDav = false)
        }
    }

    fun syncNow() {
        if (busy.value.syncing) return
        viewModelScope.launch {
            busy.value = busy.value.copy(syncing = true)
            awaitWebDavSave()
            when (val result = graph.sync.syncNow()) {
                is AppResult.Success -> events.send(SettingsEvent.Message(describe(result.value)))
                is AppResult.Failure -> events.send(SettingsEvent.Message(result.message ?: "同步失败"))
            }
            busy.value = busy.value.copy(syncing = false)
        }
    }

    private fun describe(outcome: SyncOutcome): String {
        if (!outcome.changedAnything && outcome.errors.isEmpty()) return "已经是最新的"
        val parts = buildList {
            if (outcome.downloadedBooks > 0) add("下载 ${outcome.downloadedBooks} 本书")
            if (outcome.uploadedBooks > 0) add("上传 ${outcome.uploadedBooks} 本书")
            if (outcome.downloadedProgress > 0) add("拉取 ${outcome.downloadedProgress} 本进度")
            if (outcome.uploadedProgress > 0) add("上传 ${outcome.uploadedProgress} 本进度")
            if (outcome.mergedMarks > 0) add("合并 ${outcome.mergedMarks} 本书的标记")
            if (outcome.archivedPulled > 0) add("取回 ${outcome.archivedPulled} 本归档")
            if (outcome.archivedPushed > 0) add("归档 ${outcome.archivedPushed} 本书")
            if (outcome.settingsPulled) add("设置已更新")
            if (outcome.settingsPushed && !outcome.settingsPulled) add("设置已上传")
            // Every failure says which file and why: "2 个文件失败" is not something to act on.
            if (outcome.errors.isNotEmpty()) add(outcome.errors.joinToString("；"))
        }
        return parts.joinToString("，").ifEmpty { "同步完成" }
    }

    fun testAi() {
        if (busy.value.testingAi) return
        viewModelScope.launch {
            busy.value = busy.value.copy(testingAi = true)
            val config = graph.settings.aiConfig.first()
            if (!config.isConfigured) {
                events.send(SettingsEvent.Message("先填写地址和模型"))
            } else {
                when (val result = graph.ai.test(config)) {
                    is AppResult.Success -> {
                        val models = result.value
                        events.send(
                            SettingsEvent.Message(
                                if (models.isEmpty()) "连接成功（这个地址没有列出模型）" else "连接成功，可用模型 ${models.size} 个",
                            ),
                        )
                    }
                    is AppResult.Failure -> events.send(SettingsEvent.Message(result.message ?: "连接失败"))
                }
            }
            busy.value = busy.value.copy(testingAi = false)
        }
    }

    class Factory(private val graph: AppGraph, private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val version = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull().orEmpty()
            return SettingsViewModel(graph, version) as T
        }
    }

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
