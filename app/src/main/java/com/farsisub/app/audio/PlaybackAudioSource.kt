package com.farsisub.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.IOException

/**
 * Android 10+ Playback Capture (AudioPlaybackCaptureConfiguration + MediaProjection).
 *
 * It captures apps that allow playback capture and use USAGE_MEDIA / USAGE_GAME / USAGE_UNKNOWN.
 * Apps can opt out, and DRM-protected audio is never captured.
 *
 * Many devices initialize playback capture more reliably at the device native rate (often
 * 48 kHz stereo), so we try that first and convert to 16 kHz mono for Vosk.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class PlaybackAudioSource(
    private val context: Context,
    private val projection: MediaProjection
) : PcmAudioSource {

    private var record: AudioRecord? = null
    private var sampleRate: Int = 48000
    private var channels: Int = 2
    private var readBufferSamples: Int = 9600

    @Volatile
    private var running: Boolean = false

    private data class Candidate(val rate: Int, val channelMask: Int, val channelCount: Int)

    @SuppressLint("MissingPermission")
    override fun start() {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val nativeRate = audioManager
            ?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
            ?.toIntOrNull()
            ?.takeIf { it in 16000..96000 }
            ?: 48000

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val candidates = listOf(
            Candidate(nativeRate, AudioFormat.CHANNEL_IN_STEREO, 2),
            Candidate(48000, AudioFormat.CHANNEL_IN_STEREO, 2),
            Candidate(44100, AudioFormat.CHANNEL_IN_STEREO, 2),
            Candidate(48000, AudioFormat.CHANNEL_IN_MONO, 1),
            Candidate(16000, AudioFormat.CHANNEL_IN_MONO, 1)
        ).distinctBy { it.rate to it.channelMask }

        var lastError = "AudioRecord initialization failed"

        for (candidate in candidates) {
            val minBuffer = AudioRecord.getMinBufferSize(
                candidate.rate,
                candidate.channelMask,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) continue

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(candidate.rate)
                .setChannelMask(candidate.channelMask)
                .build()

            val recorder = try {
                AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(minBuffer * 2, 16384))
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build()
            } catch (t: Throwable) {
                lastError = t.message ?: lastError
                null
            }

            if (recorder != null && recorder.state == AudioRecord.STATE_INITIALIZED) {
                try {
                    recorder.startRecording()
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        record = recorder
                        sampleRate = candidate.rate
                        channels = candidate.channelCount
                        readBufferSamples = maxOf(candidate.rate / 10 * candidate.channelCount, 1600)
                        running = true
                        return
                    }
                } catch (t: Throwable) {
                    lastError = t.message ?: lastError
                }
                runCatching { recorder.release() }
            } else {
                runCatching { recorder?.release() }
            }
        }
        throw IllegalStateException("دریافت صدای داخلی روی این دستگاه ممکن نشد ($lastError)")
    }

    override fun read(): ShortArray {
        val recorder = record ?: return ShortArray(0)
        if (!running) return ShortArray(0)
        val buffer = ShortArray(readBufferSamples)
        val read = recorder.read(buffer, 0, buffer.size)
        if (read <= 0) {
            if (!running) return ShortArray(0)
            throw IOException("خطای خواندن صدای داخلی (کد $read)")
        }
        return PcmConverter.toMono16k(buffer, read, channels, sampleRate)
    }

    override fun stop() {
        running = false
        val recorder = record ?: return
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }
    }

    override fun release() {
        running = false
        val recorder = record
        record = null
        runCatching { recorder?.release() }
    }
}
