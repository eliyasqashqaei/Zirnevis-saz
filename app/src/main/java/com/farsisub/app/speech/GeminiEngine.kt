package com.farsisub.app.speech

import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Online speech-to-text with the Gemini API (gemini-3.5-transcribe).
 *
 * Audio is collected in short PCM chunks. Each chunk is uploaded as a small WAV file and
 * the returned transcript is emitted as one finalized segment. Gemini does not return
 * partial (unfinished) text, so [onPartial] is never called. Chunks are processed in order
 * on one background thread; timestamps come from the captured audio position, not from the
 * server, so video SRT cues stay aligned.
 */
class GeminiEngine(
    private val apiKey: String,
    private val languageCode: String,
    private val onPartial: (String) -> Unit,
    private val onFinal: (SpeechSegment) -> Unit
) : SpeechEngine {

    private val lock = Any()
    private val chunks = ArrayList<Short>(CHUNK_SAMPLES)
    private var chunkStartMs = 0L
    private var closed = false
    private val pending = ArrayDeque<Future<*>>()
    private val failure = AtomicReference<Throwable?>(null)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "farsisub-gemini-stt").apply { isDaemon = true }
    }

    @Throws(Exception::class)
    override fun load() {
        if (apiKey.isBlank()) {
            throw IllegalStateException(
                "کلید Gemini وارد نشده است. برای تشخیص گفتار آنلاین، در بخش «موتور» کلید رایگان " +
                    "Gemini را از aistudio.google.com/apikey بگیرید، ذخیره کنید و دوباره شروع کنید."
            )
        }
        if (!apiKey.startsWith("AIza")) {
            Log.w(TAG, "Gemini API key does not start with AIza; trying anyway")
        }
    }

    override fun accept(samples: ShortArray, count: Int) {
        if (count <= 0) return
        checkFailure()
        synchronized(lock) {
            if (closed) return
            var offset = 0
            while (offset < count) {
                val take = minOf(CHUNK_SAMPLES - chunks.size, count - offset)
                for (i in 0 until take) chunks.add(samples[offset + i])
                offset += take
                if (chunks.size >= CHUNK_SAMPLES) {
                    val chunk = chunks.toShortArray()
                    chunks.clear()
                    val startMs = chunkStartMs
                    val endMs = startMs + CHUNK_SECONDS * 1000L
                    chunkStartMs = endMs
                    submitLocked(chunk, startMs, endMs)
                }
            }
        }
    }

    override fun flush() {
        checkFailure()
        val waiting = ArrayList<Future<*>>()
        synchronized(lock) {
            if (chunks.isNotEmpty()) {
                val chunk = chunks.toShortArray()
                val startMs = chunkStartMs
                val endMs = startMs + chunk.size * 1000L / SAMPLE_RATE.toLong()
                chunkStartMs = endMs
                chunks.clear()
                submitLocked(chunk, startMs, endMs)
            }
            waiting.addAll(pending)
            pending.clear()
        }
        for (future in waiting) {
            try {
                future.get(REQUEST_TIMEOUT_MS + 5000L, TimeUnit.MILLISECONDS)
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
                failure.compareAndSet(null, t)
            }
        }
        checkFailure()
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            chunks.clear()
            pending.clear()
        }
        executor.shutdownNow()
    }

    /** Queues one chunk. Runs on the capture thread so a slow network does not lose audio. */
    private fun submitLocked(chunk: ShortArray, startMs: Long, endMs: Long) {
        // Keep at most MAX_PENDING chunks in flight. For faster-than-real-time video decoding
        // this applies backpressure instead of growing memory without limit.
        while (pending.isNotEmpty() && (pending.size >= MAX_PENDING || pending.peekFirst().isDone)) {
            val oldest = pending.pollFirst() ?: break
            if (oldest.isDone) {
                runCatching { oldest.get() }
            } else {
                try {
                    oldest.get(REQUEST_TIMEOUT_MS + 5000L, TimeUnit.MILLISECONDS)
                } catch (t: Throwable) {
                    if (t is InterruptedException) Thread.currentThread().interrupt()
                    failure.compareAndSet(null, t)
                    break
                }
            }
        }
        val future = executor.submit(Runnable {
            try {
                val text = transcribeChunk(chunk)
                if (text.isNotBlank()) {
                    onFinal(SpeechSegment(text, startMs, endMs))
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        })
        pending.addLast(future)
    }

    private fun checkFailure() {
        val error = failure.get() ?: return
        failure.compareAndSet(error, null)
        if (error is IOException) throw error
        throw IOException(error.message ?: "تشخیص گفتار آنلاین با Gemini ناموفق بود.")
    }

    private fun transcribeChunk(samples: ShortArray): String {
        val wav = buildWav(samples)
        val audioBase64 = Base64.encodeToString(wav, Base64.NO_WRAP)
        val languageName = SpeechModels.englishName(languageCode)
        val prompt = "Transcribe the speech in this audio clip verbatim, keeping the speaker's original " +
            "language (usually $languageName). Do not translate. Return only the transcript text, " +
            "without notes, timestamps, speaker labels or quotation marks. If there is no speech, " +
            "return an empty string."
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "audio/wav").put("data", audioBase64)
                )
            )
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", parts)))
        }.toString().toByteArray(Charsets.UTF_8)

        var lastError: IOException? = null
        for (model in TRANSCRIBE_MODELS) {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            try {
                return parseTranscript(request(url, payload), model)
            } catch (e: HttpStatusException) {
                val mapped = mapHttpError(e, model)
                lastError = mapped
                // If Google renamed or moved the model, try the next audio-capable model id.
                if (e.code == 404 && model != TRANSCRIBE_MODELS.last()) continue
                throw mapped
            }
        }
        throw lastError ?: IOException("Gemini پاسخ نداد.")
    }

    private fun parseTranscript(body: String, model: String): String {
        val json = JSONObject(body)
        val candidates = json.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val feedback = json.optJSONObject("promptFeedback")?.optString("blockReason", "").orEmpty()
            if (feedback.isNotBlank()) {
                throw IOException("Gemini پاسخ را مسدود کرد ($feedback).")
            }
            return ""
        }
        val parts = candidates.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
        val builder = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (part.optBoolean("thought", false)) continue
                val piece = part.optString("text", "")
                if (piece.isNotBlank()) builder.append(piece)
            }
        }
        var text = builder.toString().trim()
        // Some models wrap the transcript in quotes or a markdown code fence.
        if (text.startsWith("```")) {
            text = text.trim('`').trim()
            if (text.startsWith("text", ignoreCase = true)) text = text.drop(4).trimStart()
        }
        text = text.trim().trim('"', '\'', '“', '”', '«', '»').trim()
        return text.replace(Regex("\\s+"), " ").trim()
    }

    private fun request(url: URL, body: ByteArray): String {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = REQUEST_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.doOutput = true
            connection.setRequestProperty("User-Agent", "FarsiSub/1.2 (Android)")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { output -> output.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpStatusException(code, responseBody)
            return responseBody
        } catch (e: SocketTimeoutException) {
            throw IOException(
                "زمان انتظار پاسخ Gemini تمام شد. اتصال اینترنت (و در صورت نیاز VPN) را بررسی کنید " +
                    "و دوباره تلاش کنید."
            )
        } catch (e: UnknownHostException) {
            throw IOException(
                "اینترنت در دسترس نیست یا آدرس Gemini پیدا نشد. تشخیص گفتار آنلاین به اینترنت " +
                    "(و در ایران احتمالاً VPN) نیاز دارد."
            )
        } catch (e: IOException) {
            throw e
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun mapHttpError(e: HttpStatusException, model: String): IOException {
        Log.w(TAG, "Gemini STT HTTP ${e.code}: ${e.responseBody.take(300)}")
        val detail = runCatching {
            JSONObject(e.responseBody).optJSONObject("error")?.optString("message", "").orEmpty()
        }.getOrDefault("")
        val suffix = if (detail.isNotBlank()) " ($detail)" else ""
        return when (e.code) {
            400 -> IOException("Gemini درخواست تشخیص گفتار را نپذیرفت (کد 400)$suffix")
            401, 403 -> IOException(
                "کلید Gemini رد شد یا اجازهٔ دسترسی ندارد (کد ${e.code}). کلید را در بخش «موتور» بررسی کنید.$suffix"
            )
            404 -> IOException("مدل $model در دسترس نیست (کد 404).$suffix")
            429 -> IOException(
                "سهمیه یا محدودیت تعداد درخواست Gemini تمام شد (کد 429). کمی بعد تلاش کنید.$suffix"
            )
            in 500..599 -> IOException("سرور Gemini خطای داخلی داد (کد ${e.code}). دوباره تلاش کنید.$suffix")
            else -> IOException("Gemini درخواست را نپذیرفت (کد ${e.code}).$suffix")
        }
    }

    private fun buildWav(samples: ShortArray): ByteArray {
        val dataBytes = samples.size * 2
        val out = ByteArrayOutputStream(44 + dataBytes)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataBytes)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM fmt chunk size
        header.putShort(1) // PCM
        header.putShort(1) // mono
        header.putInt(SAMPLE_RATE.toInt())
        header.putInt(SAMPLE_RATE.toInt() * 2) // byte rate
        header.putShort(2) // block align
        header.putShort(16) // bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes)
        out.write(header.array())
        for (sample in samples) {
            val value = sample.toInt()
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }
        return out.toByteArray()
    }

    private class HttpStatusException(val code: Int, val responseBody: String) : IOException("HTTP $code")

    companion object {
        private const val TAG = "GeminiEngine"
        const val SAMPLE_RATE = 16000f
        private const val CHUNK_SECONDS = 6
        private const val CHUNK_SAMPLES = 16000 * CHUNK_SECONDS
        private const val MAX_PENDING = 2
        private const val CONNECT_TIMEOUT_MS = 8000
        private const val REQUEST_TIMEOUT_MS = 60000
        private val TRANSCRIBE_MODELS = listOf(
            "gemini-3.5-transcribe",
            "gemini-2.5-flash"
        )
    }
}
