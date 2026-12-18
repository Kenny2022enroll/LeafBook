package io.leafbook.core.tts

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.model.TtsConfig
import java.util.Locale

/**
 * Reads text aloud with the system text-to-speech engine.
 *
 * A book is spoken a sentence at a time, queued into the engine at once, so that the next
 * sentence starts without a pause and the reader can mark the sentence being spoken. The engine
 * belongs to the system: LeafBook ships no voices and downloads nothing.
 */
class TtsSpeaker(
    context: Context,
    private val reportError: (String) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private var engine: TextToSpeech? = null
    private var ready = false
    private var initialising = false
    private var pendingReady: ((Boolean) -> Unit)? = null
    private var pendingConfig: TtsConfig = TtsConfig()

    /** Utterance id to its index in the current list, so callbacks can name the sentence. */
    private val utteranceIndex = HashMap<String, Int>()
    private var session = 0
    private var lastIndex = -1
    private var onSegment: ((Int) -> Unit)? = null
    private var onFinished: (() -> Unit)? = null

    val isReady: Boolean get() = ready

    fun initialize(config: TtsConfig, onReady: (Boolean) -> Unit = {}) {
        pendingConfig = config
        if (ready) {
            onReady(true)
            return
        }
        pendingReady = onReady
        if (initialising) return
        initialising = true
        val listener = TextToSpeech.OnInitListener { status ->
            main.post {
                initialising = false
                val callback = pendingReady
                pendingReady = null
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    engine?.setOnUtteranceProgressListener(progressListener)
                    applyConfig(pendingConfig)
                    callback?.invoke(true)
                } else {
                    ready = false
                    reportError("这台设备上的语音引擎没有启动")
                    callback?.invoke(false)
                }
            }
        }
        try {
            engine = if (config.engine.isNullOrBlank()) {
                TextToSpeech(appContext, listener)
            } else {
                TextToSpeech(appContext, listener, config.engine)
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "The speech engine could not be created", e)
            initialising = false
            val callback = pendingReady
            pendingReady = null
            reportError("这台设备上的语音引擎没有启动")
            callback?.invoke(false)
        }
    }

    /**
     * Speaks [segments] from [startIndex] to the end. [onSegment] is told when each sentence
     * begins, [onFinished] when the last one ends. Returns false when nothing could be spoken.
     */
    fun speak(
        segments: List<String>,
        startIndex: Int,
        config: TtsConfig,
        languageTag: String?,
        onSegment: (Int) -> Unit,
        onFinished: () -> Unit,
    ): Boolean {
        val speaker = engine
        if (!ready || speaker == null) {
            reportError("语音引擎还没准备好")
            return false
        }
        if (segments.isEmpty() || startIndex !in segments.indices) return false
        session++
        val token = session
        this.onSegment = onSegment
        this.onFinished = onFinished
        lastIndex = segments.lastIndex
        utteranceIndex.clear()

        applyConfig(config)
        setLanguage(speaker, languageTag)
        speaker.stop()

        for (index in startIndex..segments.lastIndex) {
            val id = "$PREFIX-$token-$index"
            utteranceIndex[id] = index
            val mode = if (index == startIndex) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            speaker.speak(segments[index], mode, Bundle(), id)
        }
        return true
    }

    fun stop() {
        session++
        utteranceIndex.clear()
        onSegment = null
        onFinished = null
        engine?.stop()
    }

    fun release() {
        stop()
        engine?.shutdown()
        engine = null
        ready = false
    }

    private fun applyConfig(config: TtsConfig) {
        val speaker = engine ?: return
        speaker.setSpeechRate(config.rate.coerceIn(0.5f, 3f))
        speaker.setPitch(config.pitch.coerceIn(0.5f, 2f))
        val voiceName = config.voice
        if (!voiceName.isNullOrBlank()) {
            speaker.voices?.firstOrNull { it.name == voiceName }?.let { voice ->
                runCatching { speaker.voice = voice }
            }
        }
    }

    private fun setLanguage(speaker: TextToSpeech, languageTag: String?) {
        val locale = languageTag?.takeIf { it.isNotBlank() }?.let { tag -> runCatching { Locale.forLanguageTag(tag) }.getOrNull() }
            ?: Locale.getDefault()
        val result = speaker.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            // The book's language has no voice here; the system voice reads it as well as it can.
            reportError("这台设备没有${locale.displayName}语音，改用系统默认语音")
        }
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val index = utteranceId?.let { utteranceIndex[it] } ?: return
            main.post { onSegment?.invoke(index) }
        }

        override fun onDone(utteranceId: String?) {
            val index = utteranceId?.let { utteranceIndex[it] } ?: return
            if (index >= lastIndex) main.post { onFinished?.invoke() }
        }

        @Deprecated("Deprecated in Java", ReplaceWith("onError(utteranceId, errorCode)"))
        override fun onError(utteranceId: String?) {
            main.post { reportError("朗读中断了") }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            main.post { reportError("朗读中断了") }
        }
    }

    private companion object {
        const val TAG = "TtsSpeaker"
        const val PREFIX = "leafbook"
    }
}
