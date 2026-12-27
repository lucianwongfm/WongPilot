package io.github.colonelpanic8.freefall.skydive

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Single-use 24 kHz mono, signed 16-bit PCM stream. Accessed only by the IO consumer. */
internal class StreamingVoicePlayer(
    private val attributes: AudioAttributes,
) : VoicePlayer {
    private var track: AudioTrack? = null
    private var bytes = 0
    override val started get() = bytes > 0

    private fun open(): AudioTrack {
        val rate = QwenSpeechApi.SAMPLE_RATE
        val channel = AudioFormat.CHANNEL_OUT_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioTrack.getMinBufferSize(rate, channel, format)
        check(minimum > 0)
        val output =
            AudioTrack
                .Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat
                        .Builder()
                        .setSampleRate(rate)
                        .setChannelMask(channel)
                        .setEncoding(format)
                        .build(),
                ).setBufferSizeInBytes(maxOf(minimum, rate / 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        track = output
        check(output.state == AudioTrack.STATE_INITIALIZED)
        output.play()
        return output
    }

    override suspend fun write(pcm: ByteArray) {
        currentCoroutineContext().ensureActive()
        val output = track ?: open()
        var offset = 0
        var progress = SystemClock.elapsedRealtime()
        while (offset < pcm.size) {
            currentCoroutineContext().ensureActive()
            val count = output.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            check(count >= 0)
            if (count == 0) {
                check(SystemClock.elapsedRealtime() - progress < 4000L)
                delay(10)
            } else {
                bytes += count
                offset += count
                progress = SystemClock.elapsedRealtime()
            }
        }
    }

    override suspend fun drain() {
        val output = checkNotNull(track)
        // An underrun can also leave the final chunk below the restart threshold.
        val target = bytes / 2
        val missing = output.bufferSizeInFrames - (target - output.playbackHeadPosition)
        if (missing > 0) write(ByteArray(missing * 2))
        val deadline = SystemClock.elapsedRealtime() + 5000L
        while (output.playbackHeadPosition < target) {
            check(SystemClock.elapsedRealtime() < deadline)
            delay(15)
        }
    }

    override fun close() {
        val output = track ?: return
        track = null
        try {
            output.pause()
            output.flush()
        } finally {
            output.release()
        }
    }
}
