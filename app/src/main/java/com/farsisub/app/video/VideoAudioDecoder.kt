package com.farsisub.app.video

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.farsisub.app.audio.PcmConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteOrder

/**
 * Decodes the audio track of a video file (mp4, mkv, webm, 3gp, ...) with Android's
 * MediaExtractor + MediaCodec and converts it to 16 kHz mono PCM16 chunks for Vosk.
 * Supported codecs depend on the device's Android media codecs (usually AAC, MP3, Opus, Vorbis).
 */
object VideoAudioDecoder {

    suspend fun decode(
        context: Context,
        uri: Uri,
        onProgress: (Int) -> Unit,
        onPcm: (ShortArray) -> Unit
    ) = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            try {
                extractor.setDataSource(context, uri, null)
            } catch (t: Throwable) {
                throw IOException("خواندن فایل ویدیو ممکن نشد: ${t.message ?: "دسترسی به فایل داده نشد"}")
            }

            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = format
                    break
                }
            }
            if (trackIndex < 0 || inputFormat == null) {
                throw IOException("این ویدیو فایل صوتی ندارد.")
            }

            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("نوع صدای ویدیو مشخص نیست.")
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else 0L

            extractor.selectTrack(trackIndex)
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            val decoder = try {
                MediaCodec.createDecoderByType(mime)
            } catch (t: Throwable) {
                throw IOException("دستگاه از کدک صدای این ویدیو ($mime) پشتیبانی نمی‌کند.")
            }
            codec = decoder
            try {
                decoder.configure(inputFormat, null, null, 0)
                decoder.start()
            } catch (t: Throwable) {
                throw IOException("آماده‌سازی رمزگشای صدای ویدیو ممکن نشد: ${t.message ?: "خطای کدک"}")
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var lastPercent = -1
            var sawPcm = false
            val timeoutUs = 10_000L

            while (!outputDone) {
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(timeoutUs)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                        if (inputBuffer == null) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val pts = extractor.sampleTime.coerceAtLeast(0)
                                decoder.queueInputBuffer(inputIndex, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = decoder.outputFormat
                        if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        pcmEncoding = if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else {
                            AudioFormat.ENCODING_PCM_16BIT
                        }
                    }
                    outputIndex >= 0 -> {
                        val outputBuffer = decoder.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            val chunk = convertToMono16k(
                                outputBuffer, bufferInfo, pcmEncoding, channels, sampleRate
                            )
                            if (chunk.isNotEmpty()) {
                                sawPcm = true
                                onPcm(chunk)
                            }
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                        if (durationUs > 0 && bufferInfo.presentationTimeUs > 0) {
                            val percent = ((bufferInfo.presentationTimeUs * 100L) / durationUs)
                                .toInt().coerceIn(0, 99)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    else -> {
                        if (inputDone && !sawPcm) {
                            // wait; the decoder may still emit data or an error
                        }
                    }
                }
            }
            if (!sawPcm) {
                throw IOException("صدای قابل رمزگشایی در این ویدیو پیدا نشد.")
            }
            onProgress(100)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun convertToMono16k(
        buffer: java.nio.ByteBuffer,
        info: MediaCodec.BufferInfo,
        pcmEncoding: Int,
        channels: Int,
        sampleRate: Int
    ): ShortArray {
        if (info.size <= 0) return ShortArray(0)
        val ch = channels.coerceAtLeast(1)
        val bytesPerSample = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
        val frames = info.size / (bytesPerSample * ch)
        if (frames <= 0) return ShortArray(0)

        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        dup.position(info.offset)
        dup.limit((info.offset + info.size).coerceAtMost(buffer.capacity()))
        val mono = ShortArray(frames)

        if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val floats = dup.asFloatBuffer()
            for (i in 0 until frames) {
                var sum = 0f
                for (c in 0 until ch) {
                    val index = i * ch + c
                    if (index < floats.limit()) sum += floats.get(index)
                }
                val value = (sum / ch * 32767f).toInt().coerceIn(-32768, 32767)
                mono[i] = value.toShort()
            }
        } else {
            val shorts = dup.asShortBuffer()
            for (i in 0 until frames) {
                var sum = 0
                for (c in 0 until ch) {
                    val index = i * ch + c
                    if (index < shorts.limit()) sum += shorts.get(index).toInt()
                }
                mono[i] = (sum / ch).coerceIn(-32768, 32767).toShort()
            }
        }
        return PcmConverter.toMono16k(mono, frames, 1, sampleRate)
    }
}
