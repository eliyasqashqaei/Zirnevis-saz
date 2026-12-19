package com.farsisub.app.translate

import android.content.Context
import android.text.Html
import android.util.Log
import com.farsisub.app.Prefs
import com.farsisub.app.speech.SpeechModels
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class TranslationMode { OFFLINE, ONLINE }

enum class OfflineTranslationEngine(val title: String) {
    MLKIT("ML Kit"),
    ONNX("ONNX (M2M100)");

    companion object {
        fun fromName(name: String?): OfflineTranslationEngine =
            values().firstOrNull { it.name == name } ?: MLKIT
    }
}

enum class OnlineProvider(val title: String) {
    MYMEMORY("MyMemory (بدون کلید)"),
    GOOGLE("Google (بدون کلید)"),
    GEMINI("Gemini (با کلید شخصی)"),
    LIBRETRANSLATE("LibreTranslate (سرور دلخواه)");

    companion object {
        fun fromName(name: String?): OnlineProvider =
            values().firstOrNull { it.name == name } ?: MYMEMORY
    }
}

enum class TranslationErrorKind { MODEL, INTERNET, UNKNOWN, AUTH, RATE_LIMIT, TIMEOUT, CONFIG }

class TranslationException(
    val kind: TranslationErrorKind,
    message: String,
    val httpCode: Int? = null
) : Exception(message)

/**
 * Source-language -> Persian translation.
 *
 * OFFLINE: ML Kit on-device translation (one model per source language) or an ONNX
 * model selected from the models screen (Marian en-fa or multilingual M2M100).
 *
 * ONLINE: a selected provider is tried first, with quick fallbacks between the keyless
 * services. Supported providers: MyMemory (no key), Google public endpoint (no key),
 * Gemini (user-provided API key), LibreTranslate (user-provided server URL/key).
 * No API key is built into the app; keys are stored in the user's private preferences.
 */
class TranslationManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = Prefs(appContext)
    private val offlineMutex = Mutex()
    private val translators = mutableMapOf<String, Translator>()

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    suspend fun translate(
        text: String,
        mode: TranslationMode,
        sourceLang: String = "en",
        provider: OnlineProvider
    ): Result<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.success("")
        // Persian speech needs no translation; the target language is Persian too.
        if (sourceLang == "fa") return Result.success(clean)
        val cacheKey = cacheKey(clean, mode, sourceLang, provider)
        synchronized(cacheLock) { cache[cacheKey] }?.let { return Result.success(it) }

        val result = when (mode) {
            TranslationMode.OFFLINE -> translateOffline(clean, sourceLang)
            TranslationMode.ONLINE -> translateOnline(clean, sourceLang, provider)
        }
        result.onSuccess { output ->
            if (output.isNotBlank()) {
                synchronized(cacheLock) {
                    cache[cacheKey] = output
                }
            }
        }
        return result
    }

    private fun cacheKey(
        text: String,
        mode: TranslationMode,
        sourceLang: String,
        provider: OnlineProvider
    ): String {
        val providerPart = if (mode == TranslationMode.ONLINE) {
            provider.name
        } else {
            prefs.offlineTranslationEngine.name
        }
        val normalized = text.lowercase().replace(Regex("\\s+"), " ").trim()
        return "${mode.name}|$providerPart|$sourceLang|$normalized"
    }

    /** Downloads the offline model for the currently selected offline engine. */
    suspend fun downloadOfflineModel(sourceLang: String = "en"): Result<Unit> {
        if (prefs.offlineTranslationEngine == OfflineTranslationEngine.ONNX) {
            val model = OnnxModels.byId(prefs.selectedOnnxModelId)
            val result = OnnxTranslator.downloadModel(appContext, model) { _, _, _ -> }
            if (result.isSuccess) prefs.setOnnxModelDownloaded(model.id, true)
            return result
        }
        return downloadMlkitModel(sourceLang)
    }

    /** Downloads the ML Kit model for one source language (always ML Kit, even if ONNX is selected). */
    suspend fun downloadMlkitModel(sourceLang: String = "en"): Result<Unit> {
        return try {
            offlineMutex.withLock {
                translator(sourceLang).downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
            }
            prefs.markTranslationModelDownloaded(sourceLang)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Offline translation model download failed for $sourceLang", t)
            Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "دانلود مدل ترجمهٔ آفلاین برای زبان ${SpeechModels.persianName(sourceLang)} ناموفق بود. " +
                        "اینترنت و سرویس‌های Google Play را بررسی کنید و دوباره تلاش کنید."
                )
            )
        }
    }

    fun close() {
        runCatching { translators.values.forEach { it.close() } }
        translators.clear()
    }

    private fun translator(sourceLang: String): Translator {
        translators[sourceLang]?.let { return it }
        val source = TranslateLanguage.fromLanguageTag(sourceLang)
            ?: throw TranslationException(
                TranslationErrorKind.MODEL,
                "زبان ${SpeechModels.persianName(sourceLang)} برای ترجمهٔ آفلاین ML Kit پشتیبانی نمی‌شود؛ از حالت آنلاین استفاده کنید."
            )
        val target = TranslateLanguage.fromLanguageTag("fa") ?: TranslateLanguage.PERSIAN
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(source)
            .setTargetLanguage(target)
            .build()
        return Translation.getClient(options).also { translators[sourceLang] = it }
    }

    private suspend fun translateOffline(text: String, sourceLang: String): Result<String> {
        if (prefs.offlineTranslationEngine == OfflineTranslationEngine.ONNX) {
            val model = OnnxModels.byId(prefs.selectedOnnxModelId)
            return OnnxTranslator.translate(appContext, text, sourceLang, model)
        }
        return try {
            val output = offlineMutex.withLock {
                val translator = translator(sourceLang)
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
                translator.translate(text).awaitTask()
            }
            prefs.markTranslationModelDownloaded(sourceLang)
            val clean = cleanOutput(output)
            if (clean.isBlank()) {
                Result.failure(
                    TranslationException(TranslationErrorKind.MODEL, OFFLINE_ERROR)
                )
            } else {
                Result.success(clean)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (te: TranslationException) {
            Result.failure(te)
        } catch (t: Throwable) {
            Log.w(TAG, "Offline translation failed for $sourceLang", t)
            Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "ترجمهٔ آفلاین (${SpeechModels.persianName(sourceLang)} ← فارسی) ممکن نشد. " +
                        "مدل این زبان را از بخش «مدل‌ها» دانلود کنید یا به حالت آنلاین برگردید."
                )
            )
        }
    }

    private suspend fun translateOnline(
        text: String,
        sourceLang: String,
        provider: OnlineProvider
    ): Result<String> = withContext(Dispatchers.IO) {
        // Fail fast with a clear message when the selected provider needs configuration.
        if (provider == OnlineProvider.GEMINI && prefs.geminiApiKey.isBlank()) {
            return@withContext Result.failure(
                TranslationException(
                    TranslationErrorKind.AUTH,
                    "کلید Gemini وارد نشده است. در بخش «موتور» کلید رایگان خود را از aistudio.google.com/apikey بگیرید و ذخیره کنید."
                )
            )
        }
        if (provider == OnlineProvider.LIBRETRANSLATE && prefs.libreTranslateUrl.isBlank()) {
            return@withContext Result.failure(
                TranslationException(
                    TranslationErrorKind.CONFIG,
                    "آدرس سرور LibreTranslate وارد نشده است. در بخش «موتور» آدرس کامل HTTPS سرور را ذخیره کنید."
                )
            )
        }

        val chain = buildList {
            add(provider)
            when (provider) {
                OnlineProvider.MYMEMORY -> add(OnlineProvider.GOOGLE)
                OnlineProvider.GOOGLE -> add(OnlineProvider.MYMEMORY)
                OnlineProvider.GEMINI, OnlineProvider.LIBRETRANSLATE -> {
                    add(OnlineProvider.GOOGLE)
                    add(OnlineProvider.MYMEMORY)
                }
            }
        }.distinct()

        val errors = mutableListOf<TranslationException>()
        for (current in chain) {
            try {
                val output = cleanOutput(providerTranslate(current, text, sourceLang))
                if (output.isNotBlank()) return@withContext Result.success(output)
                errors.add(
                    TranslationException(
                        TranslationErrorKind.UNKNOWN,
                        "سرویس ${current.title} ترجمهٔ خالی برگرداند."
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (te: TranslationException) {
                Log.w(TAG, "Online provider $current failed: ${te.message}")
                errors.add(te)
            } catch (t: Throwable) {
                Log.w(TAG, "Online provider $current failed", t)
                errors.add(
                    TranslationException(
                        TranslationErrorKind.UNKNOWN,
                        "خطای نامشخص در سرویس ${current.title}: ${t.message ?: "نامشخص"}"
                    )
                )
            }
        }

        val primary = errors.firstOrNull()
        val kind = primary?.kind ?: TranslationErrorKind.INTERNET
        val base = primary?.message ?: ONLINE_ERROR
        val fallbackNote = if (errors.size > 1) " سرویس‌های جایگزین هم پاسخ ندادند." else ""
        Result.failure(TranslationException(kind, base + fallbackNote))
    }

    private fun providerTranslate(provider: OnlineProvider, text: String, sourceLang: String): String {
        return when (provider) {
            OnlineProvider.MYMEMORY -> myMemory(text, sourceLang)
            OnlineProvider.GOOGLE -> googleFallback(text, sourceLang)
            OnlineProvider.GEMINI -> gemini(text, sourceLang)
            OnlineProvider.LIBRETRANSLATE -> libreTranslate(text, sourceLang)
        }
    }

    // ------------------------------------------------------------------ providers

    private fun myMemory(text: String, sourceLang: String): String {
        // MyMemory accepts at most 500 bytes per query; split long cues.
        val chunks = splitByUtf8Bytes(text, 450)
        val translatedChunks = ArrayList<String>(chunks.size)
        for (chunk in chunks) {
            val url = URL(
                "https://api.mymemory.translated.net/get?q=" + encode(chunk) +
                    "&langpair=" + encode("$sourceLang|fa")
            )
            val body = networkCall("MyMemory") {
                httpCallRaw(url, "GET", null, emptyMap(), 3500, 6000)
            }
            val json = JSONObject(body)
            val status = json.optInt("responseStatus", 0)
            val translated = json.optJSONObject("responseData")?.optString("translatedText", "") ?: ""
            if (status != 200 || translated.isBlank()) {
                val details = json.optString("responseDetails", "")
                val kind = if (status == 429 || details.contains("MYMEMORY WARNING", ignoreCase = true) ||
                    details.contains("limit", ignoreCase = true)
                ) TranslationErrorKind.RATE_LIMIT else TranslationErrorKind.UNKNOWN
                val message = if (kind == TranslationErrorKind.RATE_LIMIT) {
                    "محدودیت روزانهٔ MyMemory تمام شده است. سرویس دیگری را از بخش «موتور» انتخاب کنید یا حالت آفلاین را به کار ببرید."
                } else {
                    "MyMemory ترجمه را برنگرداند (وضعیت $status)."
                }
                throw TranslationException(kind, message)
            }
            val cleaned = cleanOutput(translated)
            if (cleaned.isNotBlank()) translatedChunks.add(cleaned)
        }
        if (translatedChunks.isEmpty()) throw TranslationException(
            TranslationErrorKind.UNKNOWN,
            "MyMemory ترجمهٔ خالی برگرداند."
        )
        return translatedChunks.joinToString(" ")
    }

    /** Public Google Translate web endpoint used as a keyless provider/fallback. */
    private fun googleFallback(text: String, sourceLang: String): String {
        val chunks = splitByUtf8Bytes(text, 1200)
        val parts = ArrayList<String>(chunks.size)
        for (chunk in chunks) {
            val url = URL(
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=" +
                    encode(sourceLang) + "&tl=fa&dt=t&q=" + encode(chunk)
            )
            val body = networkCall("Google") {
                httpCallRaw(url, "GET", null, emptyMap(), 3500, 6000)
            }
            val root = JSONArray(body)
            val segments = root.optJSONArray(0)
                ?: throw TranslationException(TranslationErrorKind.UNKNOWN, "پاسخ Google قابل خواندن نبود.")
            val builder = StringBuilder()
            for (i in 0 until segments.length()) {
                val segment = segments.optJSONArray(i) ?: continue
                val part = segment.optString(0, "")
                if (part.isNotBlank()) builder.append(part)
            }
            val cleaned = cleanOutput(builder.toString())
            if (cleaned.isNotBlank()) parts.add(cleaned)
        }
        if (parts.isEmpty()) throw TranslationException(
            TranslationErrorKind.UNKNOWN,
            "Google ترجمهٔ خالی برگرداند."
        )
        return parts.joinToString(" ")
    }

    private fun gemini(text: String, sourceLang: String): String {
        val apiKey = prefs.geminiApiKey.trim()
        if (apiKey.isBlank()) {
            throw TranslationException(
                TranslationErrorKind.AUTH,
                "کلید Gemini وارد نشده است. در بخش «موتور» کلید رایگان خود را ذخیره کنید."
            )
        }
        val configured = prefs.geminiModel.trim().ifBlank { Prefs.DEFAULT_GEMINI_MODEL }
        val models = (listOf(
            configured,
            "gemini-3.5-flash-lite",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-2.0-flash"
        )).distinct()

        val sourceName = SpeechModels.englishName(sourceLang)
        val prompt = "You are a professional translator. Translate the text below from $sourceName to natural Persian (Farsi). " +
            "Keep the meaning, tone and brevity. Return only the Persian translation, no explanations, notes, " +
            "transliteration or quotation marks.\n\n" + text
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
                )
            )
            put(
                "generationConfig",
                JSONObject().put("temperature", 0.1).put("maxOutputTokens", 2048)
            )
        }.toString().toByteArray(Charsets.UTF_8)

        var lastError: TranslationException? = null
        for (model in models) {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            try {
                val body = networkCall("Gemini") {
                    httpCallRaw(
                        url,
                        "POST",
                        payload,
                        mapOf(
                            "Content-Type" to "application/json",
                            "Accept" to "application/json",
                            "x-goog-api-key" to apiKey
                        ),
                        4500,
                        15000
                    )
                }
                return parseGeminiResponse(body)
            } catch (te: TranslationException) {
                lastError = te
                // If Google renamed/moved the model, try the next known free model id.
                if (te.httpCode == 404 && model != models.last()) continue
                throw te
            }
        }
        throw lastError ?: TranslationException(TranslationErrorKind.UNKNOWN, "Gemini پاسخ نداد.")
    }

    private fun parseGeminiResponse(body: String): String {
        val json = JSONObject(body)
        val candidates = json.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val reason = json.optJSONObject("promptFeedback")?.optString("blockReason", "").orEmpty()
            val message = if (reason.isNotBlank()) {
                "Gemini پاسخ را مسدود کرد ($reason)."
            } else {
                "Gemini ترجمه‌ای برنگرداند."
            }
            throw TranslationException(TranslationErrorKind.UNKNOWN, message)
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
        val cleaned = cleanOutput(builder.toString())
        if (cleaned.isBlank()) throw TranslationException(
            TranslationErrorKind.UNKNOWN,
            "Gemini ترجمهٔ خالی برگرداند."
        )
        return cleaned
    }

    private fun libreTranslate(text: String, sourceLang: String): String {
        val urlText = prefs.libreTranslateUrl.trim()
        if (urlText.isBlank()) {
            throw TranslationException(
                TranslationErrorKind.CONFIG,
                "آدرس سرور LibreTranslate وارد نشده است."
            )
        }
        if (!urlText.startsWith("https://")) {
            throw TranslationException(
                TranslationErrorKind.CONFIG,
                "آدرس LibreTranslate باید با https:// شروع شود (سرورهای محلی http به‌خاطر امنیت اندروید مسدودند)."
            )
        }
        val url = try {
            URL(urlText)
        } catch (t: Throwable) {
            throw TranslationException(TranslationErrorKind.CONFIG, "آدرس سرور LibreTranslate معتبر نیست.")
        }
        val payload = JSONObject().apply {
            put("q", text)
            put("source", sourceLang)
            put("target", "fa")
            put("format", "text")
            val key = prefs.libreTranslateApiKey.trim()
            if (key.isNotBlank()) put("api_key", key)
        }.toString().toByteArray(Charsets.UTF_8)
        val body = networkCall("LibreTranslate") {
            httpCallRaw(
                url,
                "POST",
                payload,
                mapOf(
                    "Content-Type" to "application/json",
                    "Accept" to "application/json"
                ),
                4000,
                9000
            )
        }
        val json = JSONObject(body)
        val error = json.optString("error", "")
        if (error.isNotBlank()) {
            val kind = if (error.contains("key", ignoreCase = true) || error.contains("auth", ignoreCase = true)) {
                TranslationErrorKind.AUTH
            } else TranslationErrorKind.UNKNOWN
            throw TranslationException(kind, "LibreTranslate خطا داد: $error")
        }
        val translated = json.optString("translatedText", "")
        val cleaned = cleanOutput(translated)
        if (cleaned.isBlank()) throw TranslationException(
            TranslationErrorKind.UNKNOWN,
            "LibreTranslate ترجمهٔ خالی برگرداند."
        )
        return cleaned
    }

    // ------------------------------------------------------------------ HTTP helpers

    private class HttpStatusException(val code: Int, val responseBody: String) : IOException("HTTP $code")

    private inline fun <T> networkCall(providerLabel: String, block: () -> T): T {
        return try {
            block()
        } catch (h: HttpStatusException) {
            throw httpException(providerLabel, h)
        } catch (e: SocketTimeoutException) {
            throw TranslationException(
                TranslationErrorKind.TIMEOUT,
                "زمان انتظار پاسخ $providerLabel تمام شد. سرویس جایگزین یا حالت آفلاین را امتحان کنید."
            )
        } catch (e: UnknownHostException) {
            throw TranslationException(
                TranslationErrorKind.INTERNET,
                "اینترنت در دسترس نیست یا آدرس $providerLabel پیدا نشد."
            )
        } catch (te: TranslationException) {
            throw te
        } catch (e: IOException) {
            throw TranslationException(
                TranslationErrorKind.INTERNET,
                "ارتباط با $providerLabel برقرار نشد (${e.message ?: "خطای شبکه"})."
            )
        }
    }

    private fun httpException(providerLabel: String, h: HttpStatusException): TranslationException {
        val snippet = h.responseBody.take(300)
        Log.w(TAG, "$providerLabel HTTP ${h.code}: $snippet")
        return when (h.code) {
            401, 403 -> TranslationException(
                TranslationErrorKind.AUTH,
                "کلید یا دسترسی $providerLabel رد شد (کد ${h.code}). کلید و تنظیمات سرویس را بررسی کنید.",
                h.code
            )
            429 -> TranslationException(
                TranslationErrorKind.RATE_LIMIT,
                "سهمیه یا محدودیت تعداد درخواست $providerLabel تمام شد (کد 429). کمی بعد امتحان کنید یا سرویس دیگری انتخاب کنید.",
                h.code
            )
            404 -> TranslationException(
                TranslationErrorKind.UNKNOWN,
                "$providerLabel درخواست را نپذیرفت (کد 404). آدرس یا نام مدل را بررسی کنید.",
                h.code
            )
            in 500..599 -> TranslationException(
                TranslationErrorKind.UNKNOWN,
                "سرور $providerLabel خطای داخلی داد (کد ${h.code}). دوباره تلاش کنید.",
                h.code
            )
            else -> TranslationException(
                TranslationErrorKind.UNKNOWN,
                "$providerLabel درخواست را نپذیرفت (کد ${h.code}).",
                h.code
            )
        }
    }

    private fun httpCallRaw(
        url: URL,
        method: String,
        body: ByteArray?,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): String {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "FarsiSub/1.2 (Android)")
            connection.setRequestProperty("Accept", "application/json")
            for ((key, value) in headers) connection.setRequestProperty(key, value)
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { output -> output.write(body) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpStatusException(code, responseBody)
            return responseBody
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun cleanOutput(value: String): String =
        decodeHtml(value).replace(Regex("[ \\t\\r\\n]+"), " ").trim()

    private fun decodeHtml(value: String): String {
        return runCatching {
            Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString()
        }.getOrDefault(value)
    }

    /** Splits text into chunks whose UTF-8 size is at most [maxBytes]. */
    private fun splitByUtf8Bytes(text: String, maxBytes: Int): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val token = text.substring(i, i + charCount)
            val tokenBytes = token.toByteArray(Charsets.UTF_8).size
            val isSpace = Character.isWhitespace(cp)
            if (bytes + tokenBytes > maxBytes && current.isNotEmpty()) {
                val chunk = current.toString().trim()
                if (chunk.isNotEmpty()) out.add(chunk)
                current.setLength(0)
                bytes = 0
                if (isSpace) {
                    i += charCount
                    continue
                }
            }
            current.append(token)
            bytes += tokenBytes
            i += charCount
        }
        val last = current.toString().trim()
        if (last.isNotEmpty()) out.add(last)
        return if (out.isEmpty()) listOf(text) else out
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                continuation.resume(task.result)
            } else {
                continuation.resumeWithException(task.exception ?: RuntimeException("Task failed"))
            }
        }
    }

    companion object {
        private const val TAG = "TranslationManager"
        private const val MAX_CACHE_ENTRIES = 300
        private const val OFFLINE_ERROR =
            "ترجمهٔ آفلاین ممکن نشد. مدل این زبان را از بخش «مدل‌ها» دانلود کنید یا حالت آنلاین را به کار ببرید."
        private const val ONLINE_ERROR =
            "ترجمهٔ آنلاین ناموفق بود. اتصال اینترنت را بررسی کنید یا به حالت آفلاین برگردید."
    }
}
