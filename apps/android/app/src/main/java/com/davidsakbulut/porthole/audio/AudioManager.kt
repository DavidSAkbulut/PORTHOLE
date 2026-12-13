package com.davidsakbulut.porthole.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.i18n.Localized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val SAMPLE_RATE = 44100
private const val CHANNEL_IN = AudioFormat.CHANNEL_IN_MONO
private const val CHANNEL_OUT = AudioFormat.CHANNEL_OUT_MONO
private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

/** Peak of a 16-bit little-endian PCM chunk, 0..1. */
fun peakLevel(pcm: ByteArray): Float {
    var peak = 0
    var i = 0
    while (i + 1 < pcm.size) {
        val sample = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
        peak = maxOf(peak, kotlin.math.abs(sample.toShort().toInt()))
        i += 2
    }
    return peak / 32768f
}

/** Records the phone microphone as 16-bit mono PCM at [SAMPLE_RATE]; [context] localizes the error messages. */
class MicRecorder(private val context: Context) {
    private val _frames = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val frames: SharedFlow<ByteArray> = _frames

    private var job: Job? = null
    private var recorder: AudioRecord? = null
    private var effects: List<AudioEffect> = emptyList()

    /** Echo cancelling, noise suppression and gain control where the phone has them. */
    private fun enableVoiceEffects(session: Int): List<AudioEffect> = listOfNotNull(
        runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session) else null }.getOrNull(),
        runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session) else null }.getOrNull(),
        runCatching { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session) else null }.getOrNull(),
    ).onEach { runCatching { it.enabled = true } }

    /**
     * Starts recording on a background thread. Returns an error message
     * instead of throwing, so a busy or forbidden microphone can never
     * crash the app. The caller must hold RECORD_AUDIO.
     */
    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): String? {
        if (recorder != null) return null
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_IN, ENCODING)
        if (minBuf <= 0) return Localized.string(context, R.string.mic_unsupported_format)
        // ~40 ms chunks keep latency low on the PC.
        val chunk = maxOf(minBuf, SAMPLE_RATE * 2 / 25)
        val rec = try {
            // VOICE_COMMUNICATION enables the phone's echo cancelling path.
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, CHANNEL_IN, ENCODING, chunk * 2)
        } catch (e: Exception) {
            return Localized.string(context, R.string.mic_open_failed, e.message ?: e.javaClass.simpleName)
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return Localized.string(context, R.string.mic_busy)
        }
        try {
            rec.startRecording()
        } catch (e: Exception) {
            rec.release()
            return Localized.string(context, R.string.mic_start_failed, e.message ?: e.javaClass.simpleName)
        }
        recorder = rec
        effects = enableVoiceEffects(rec.audioSessionId)
        job = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(chunk)
            while (isActive) {
                val read = rec.read(buf, 0, buf.size)
                if (read < 0) break
                if (read > 0) _frames.emit(buf.copyOf(read))
            }
        }
        return null
    }

    fun stop() {
        job?.cancel(); job = null
        effects.forEach { runCatching { it.release() } }
        effects = emptyList()
        val rec = recorder ?: return
        recorder = null
        runCatching { rec.stop() }
        rec.release()
    }
}

class SpeakerPlayer {
    private var track: AudioTrack? = null

    fun start() {
        val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_OUT, ENCODING)
        track = AudioTrack.Builder()
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(CHANNEL_OUT)
                    .setEncoding(ENCODING)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.play() }
    }

    fun write(pcm: ByteArray) {
        track?.write(pcm, 0, pcm.size)
    }

    fun stop() {
        track?.run { stop(); release() }; track = null
    }
}
