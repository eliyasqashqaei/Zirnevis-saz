package com.farsisub.app.translate

import android.content.Context
import android.text.Html
import android.util.Log
import com.farsisub.app.Prefs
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
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class TranslationMode { OFFLINE, ONLINE }

enum class TranslationErrorKind { MODEL, INTERNET, UNKNOWN }

class TranslationException(val kind: TranslationErrorKind, message: String) : Exception(message)

/**
 * English -> Persian translation.
 *
 * OFFLINE: ML Kit on-device translation. The real translation model is downloaded once
 * (about 30 MB) and then runs without internet on the device.
 *
 * ONLINE: MyMemory free translation API, with Google's public translate endpoint as a
 * fallback if MyMemory fails. Requires internet.
 */
class TranslationManager(context: Context) {
    private val prefs = Prefs(context.applicationContext)
    private val offlineMutex = Mutex()
    private var offlineTranslator: Translator? = null

    suspend fun translate(text: String, mode: TranslationMode): Result<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.success("")
        return when (mode) {
            TranslationMode.OFFLINE -> translateOffline(clean)
            TranslationMode.ONLINE -> translateOnline(clean)
        }
    }

    suspend fun downloadOfflineModel(): Result<Unit> {
        return try {
            offlineMutex.withLock {
                translator().downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
            }
            prefs.offlineModelDownloaded = true
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Offline translation model download failed", t)
            Result.failure(TranslationException(TranslationErrorKind.MODEL, OFFLINE_ERROR))
        }
    }

    fun close() {
        runCatching { offlineTranslator?.close() }
        offlineTranslator = null
    }

    private fun translator(): Translator {
        offlineTranslator?.let { return it }
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.PERSIAN)
            .build()
        return Translation.getClient(options).also { offlineTranslator = it }
    }

    private suspend fun translateOffline(text: String): Result<String> {
        return try {
            val output = offlineMutex.withLock {
                val translator = translator()
                // First call downloads the language model if it is not on the device yet.
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
                translator.translate(text).awaitTask()
            }
            prefs.offlineModelDownloaded = true
            val clean = cleanOutput(output)
            if (clean.isBlank()) {
                Result.failure(TranslationException(TranslationErrorKind.MODEL, OFFLINE_ERROR))
            } else {
                Result.success(clean)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Offline translation failed", t)
            Result.failure(TranslationException(TranslationErrorKind.MODEL, OFFLINE_ERROR))
        }
    }

    private suspend fun translateOnline(text: String): Result<String> = withContext(Dispatchers.IO) {
        val providers: List<(String) -> String> = listOf(::myMemory, ::googleFallback)
        for (provider in providers) {
            try {
                val output = cleanOutput(provider(text))
                if (output.isNotBlank()) return@withContext Result.success(output)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Online translation provider failed", t)
            }
        }
        Result.failure(TranslationException(TranslationErrorKind.INTERNET, ONLINE_ERROR))
    }

    private fun myMemory(text: String): String {
        val url = URL(
            "https://api.mymemory.translated.net/get?q=" + encode(text) +
                "&langpair=" + encode("en|fa")
        )
        val body = httpGet(url)
        val json = JSONObject(body)
        val status = json.optInt("responseStatus", 0)
        val translated = json.optJSONObject("responseData")?.optString("translatedText", "") ?: ""
        if (status != 200 || translated.isBlank()) {
            throw IOException("MyMemory returned status $status")
        }
        return decodeHtml(translated)
    }

    /** Public Google Translate web endpoint used only as a fallback for the online mode. */
    private fun googleFallback(text: String): String {
        val url = URL(
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=fa&dt=t&q=" +
                encode(text)
        )
        val body = httpGet(url)
        val root = JSONArray(body)
        val segments = root.optJSONArray(0) ?: throw IOException("Unexpected translation response")
        val builder = StringBuilder()
        for (i in 0 until segments.length()) {
            val segment = segments.optJSONArray(i) ?: continue
            val part = segment.optString(0, "")
            if (part.isNotBlank()) builder.append(part)
        }
        if (builder.isBlank()) throw IOException("Empty translation response")
        return decodeHtml(builder.toString())
    }

    private fun httpGet(url: URL): String {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 8000
            connection.readTimeout = 10000
            connection.setRequestProperty("User-Agent", "FarsiSub/1.0 (Android)")
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code")
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun decodeHtml(value: String): String {
        return runCatching {
            Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString()
        }.getOrDefault(value)
    }

    private fun cleanOutput(value: String): String =
        decodeHtml(value).replace(Regex("\\s+"), " ").trim()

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
        private const val OFFLINE_ERROR =
            "ترجمهٔ آفلاین ممکن نشد. برای دانلود یک‌بارهٔ مدل، اینترنت را بررسی کنید یا در بخش «مدل‌ها» مدل ترجمه را دانلود کنید."
        private const val ONLINE_ERROR =
            "ترجمهٔ آنلاین ناموفق بود. اتصال اینترنت را بررسی کنید یا به حالت آفلاین برگردید."
    }
}
