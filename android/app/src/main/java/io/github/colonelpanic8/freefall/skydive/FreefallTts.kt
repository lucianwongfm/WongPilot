package io.github.colonelpanic8.freefall.skydive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Holds at most one active audio-focus grant and releases it cleanly when speech ends. */
internal class AudioFocusLease(
    private val acquireFocus: () -> (() -> Unit)?,
) {
    private var releaseFocus: (() -> Unit)? = null
    val held get() = releaseFocus != null

    fun acquire() {
        if (releaseFocus != null) return
        releaseFocus = acquireFocus()
    }

    fun release() {
        val action = releaseFocus ?: return
        releaseFocus = null
        action()
    }
}

internal class FreefallTts(
    context: Context,
    onSpeakingChanged: (Boolean) -> Unit = {},
) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var engine: TextToSpeech? = null
    private var ready = false
    private var closed = false
    private var latest: String? = null
    private val settings by lazy { VoiceSettings(app) }
    private val cloud by lazy { CloudVoice(VoiceBudget(app), api::stream) }
    private var cloudJob: Job? = null
    private var pendingSystemId: String? = null
    private val focus = AudioFocusLease(::requestAudioFocus)
    private val playback =
        SpeechPlayback(scope, ::stopOutput) { speaking ->
            if (speaking) focus.acquire() else focus.release()
            onSpeakingChanged(speaking)
        }
    private val activeId get() = playback.activeId
    private val attributes: AudioAttributes =
        AudioAttributes
            .Builder()
            .setUsage(if (Build.VERSION.SDK_INT >= 26) AudioAttributes.USAGE_ASSISTANT else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

    @MainThread
    fun preview() {
        speak("好啦，找到了！你想先看看照片，还是先听听今天的安排？", allowCloud = true)
    }

    @MainThread
    fun speak(
        rawText: String,
        allowCloud: Boolean = false,
    ) {
        val text = rawText.replace(Regex("\\s+"), " ").trim()
        if (closed || text.isEmpty() || (latest == text && activeId != null)) return
        if (activeId != null) stopOutput()
        latest = text
        val options = if (allowCloud) runCatching { settings.read() }.getOrNull() else null
        if (options?.enabled != true) {
            playback.start(text.length) { id -> playSystem(text, id) }
            return
        }
        // Keep one microphone gate across the network wait, playback and any system fallback.
        playback.start(text.length, timeoutMillis = (25_000L + text.length * 500L).coerceAtMost(180_000L)) { id ->
            cloudJob =
                scope.launch {
                    val result =
                        try {
                            withContext(Dispatchers.IO) {
                                cloud.play(text, options, settings::key, StreamingVoicePlayer(attributes))
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Output may already have started. Do not replay on an unexpected player error.
                            VoiceResult(false, "语音播放异常，未重读")
                        }
                    if (closed || activeId != id) return@launch
                    settings.recordStatus(result.status)
                    if (!result.useSystem || !playSystem(text, id)) playback.finished(id)
                }
            true
        }
    }

    private fun playSystem(
        text: String,
        id: String,
    ): Boolean {
        if (ready) {
            return runCatching { engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS }
                .getOrDefault(false)
        }
        pendingSystemId = id
        if (engine == null) {
            engine =
                runCatching {
                    TextToSpeech(app) { status -> scope.launch { initialize(status) } }
                }.onFailure { Log.w(TAG, "TTS initialization failed", it) }.getOrNull()
        }
        return engine != null
    }

    private fun stopOutput() {
        cloudJob?.cancel()
        cloudJob = null
        pendingSystemId = null
        if (ready) withEngine { stop() }
    }

    @MainThread
    fun stop() {
        latest = null
        playback.stop()
    }

    @MainThread
    fun close() {
        if (closed) return
        closed = true
        stop()
        focus.release()
        scope.cancel()
        withEngine { shutdown() }
        engine = null
    }

    private fun requestAudioFocus(): (() -> Unit)? {
        val manager = audio ?: return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                requestAudioFocusO(manager)
            } else {
                @Suppress("DEPRECATION")
                val granted =
                    manager.requestAudioFocus(
                        null,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                    ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (granted) {
                    {
                        @Suppress("DEPRECATION")
                        try {
                            manager.abandonAudioFocus(null)
                        } catch (error: RuntimeException) {
                            Log.w(TAG, "Could not release audio focus", error)
                        }
                        Unit
                    }
                } else {
                    null
                }
            }
        }.onFailure { Log.w(TAG, "Audio focus request failed", it) }.getOrNull()
    }

    @RequiresApi(26)
    private fun requestAudioFocusO(manager: AudioManager): (() -> Unit)? {
        val request =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener {}
                .build()
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return null
        return {
            try {
                manager.abandonAudioFocusRequest(request)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not release audio focus", error)
            }
        }
    }

    private fun withEngine(action: TextToSpeech.() -> Unit) {
        try {
            engine?.action()
        } catch (error: RuntimeException) {
            Log.w(TAG, "TTS engine unavailable", error)
        }
    }

    private fun initialize(status: Int) {
        val current = engine ?: return
        val id = pendingSystemId
        pendingSystemId = null
        if (status != TextToSpeech.SUCCESS || current.setAudioAttributes(attributes) != TextToSpeech.SUCCESS) {
            Log.w(TAG, "TTS unavailable")
            withEngine { shutdown() }
            engine = null
            playback.finished(id)
            return
        }
        current.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    scope.launch { playback.finished(utteranceId) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = onDone(utteranceId)

                override fun onError(
                    utteranceId: String?,
                    errorCode: Int,
                ) = onDone(utteranceId)

                override fun onStop(
                    utteranceId: String?,
                    interrupted: Boolean,
                ) = onDone(utteranceId)
            },
        )
        ready = true
        if (id != null && id == activeId && !playSystem(latest.orEmpty(), id)) playback.finished(id)
    }

    private companion object {
        const val TAG = "FreefallTts"
        val api by lazy { QwenSpeechApi() }
    }
}
