package com.farsisub.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.IOException

/** Microphone audio source for the standalone mode. Falls back across sample rates. */
class MicAudioSource(private val context: Context) : PcmAudioSource {
    private var record: AudioRecord? = null
    private var sampleRate: Int = 16000
    private var readBufferSamples: Int = 1600

    @Volatile
    private var running: Boolean = false

    private data class Candidate(val rate: Int, val source: Int)

    @SuppressLint("MissingPermission")
    override fun start() {
        val candidates = listOf(
            Candidate(16000, MediaRecorder.AudioSource.VOICE_RECOGNITION),
            Candidate(44100, MediaRecorder.AudioSource.VOICE_RECOGNITION),
            Candidate(48000, MediaRecorder.AudioSource.VOICE_RECOGNITION),
            Candidate(16000, MediaRecorder.AudioSource.MIC),
            Candidate(44100, MediaRecorder.AudioSource.MIC),
            Candidate(48000, MediaRecorder.AudioSource.MIC)
        )
        var lastError = "AudioRecord initialization failed"

        for (candidate in candidates) {
            val minBuffer = AudioRecord.getMinBufferSize(
                candidate.rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) continue

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(candidate.rate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val recorder = try {
                AudioRecord.Builder()
                    .setAudioSource(candidate.source)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(minBuffer * 2, candidate.rate / 5 * 2))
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
                        readBufferSamples = maxOf(candidate.rate / 20, 800)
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
        throw IllegalStateException("میکروفون آماده نشد ($lastError)")
    }

    override fun read(): ShortArray {
        val recorder = record ?: return ShortArray(0)
        if (!running) return ShortArray(0)
        val buffer = ShortArray(readBufferSamples)
        val read = recorder.read(buffer, 0, buffer.size)
        if (read <= 0) {
            if (!running) return ShortArray(0)
            throw IOException("خطای خواندن میکروفون (کد $read)")
        }
        return PcmConverter.toMono16k(buffer, read, 1, sampleRate)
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
