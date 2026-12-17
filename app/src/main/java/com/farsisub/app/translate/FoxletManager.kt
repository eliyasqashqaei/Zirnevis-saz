package com.farsisub.app.translate

import android.content.Context
import android.os.Build
import android.util.Log
import com.farsisub.app.speech.SpeechModels
import io.github.yinvoker.foxlet.Foxlet
import io.github.yinvoker.foxlet.InstalledModel
import io.github.yinvoker.foxlet.LanguagePair
import io.github.yinvoker.foxlet.ModelRetention
import io.github.yinvoker.foxlet.PreparePolicy
import io.github.yinvoker.foxlet.Threading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

/**
 * Optional offline translation engine based on Mozilla Bergamot models through the
 * Foxlet Translate SDK. It is an alternative to ML Kit and gives higher quality on
 * many language pairs. Only arm64 devices with Android 9+ are supported by the SDK.
 */
object FoxletManager {

    private val clientMutex = Mutex()
    private var client: Foxlet? = null
    private const val TAG = "FoxletManager"

    fun isSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "arm64" }

    fun supportNote(): String =
        if (isSupported()) "روی این گوشی پشتیبانی می‌شود (arm64)."
        else "روی این گوشی پشتیبانی نمی‌شود؛ به پردازندهٔ ۶۴ بیتی arm64 و اندروید ۹ یا بالاتر نیاز دارد."

    private suspend fun getClient(context: Context): Foxlet {
        client?.let { return it }
        return clientMutex.withLock {
            client?.let { return@withLock it }
            val created = withContext(Dispatchers.IO) {
                Foxlet.create(context.applicationContext) {
                    translation {
                        threading = Threading.Fixed(2)
                        retention = ModelRetention.Idle(60.seconds)
                    }
                }
            }
            client = created
            created
        }
    }

    /** en→fa for English, or source→en followed by en→fa for other languages. */
    private fun pairsFor(languageCode: String): List<LanguagePair> =
        if (languageCode == "fa") emptyList()
        else if (languageCode == "en") listOf(LanguagePair("en", "fa"))
        else listOf(LanguagePair(languageCode, "en"), LanguagePair("en", "fa"))

    suspend fun isPrepared(context: Context, languageCode: String): Boolean {
        if (!isSupported() || languageCode == "fa") return false
        return try {
            val foxlet = getClient(context)
            withContext(Dispatchers.IO) {
                pairsFor(languageCode).all { pair ->
                    foxlet.models.findUsable(pair) != null
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "isPrepared failed for $languageCode", t)
            false
        }
    }

    suspend fun prepare(
        context: Context,
        languageCode: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<Unit> {
        if (!isSupported()) {
            return Result.failure(
                IllegalStateException("موتور Foxlet روی این گوشی پشتیبانی نمی‌شود. ${supportNote()}")
            )
        }
        val pairs = pairsFor(languageCode)
        if (pairs.isEmpty()) {
            return Result.failure(IllegalStateException("زبان فارسی برای ترجمهٔ آفلاین پشتیبانی نمی‌شود."))
        }
        return try {
            val foxlet = getClient(context)
            withContext(Dispatchers.IO) {
                var lastPercent = -1
                for (pair in pairs) {
                    foxlet.models.prepare(pair) { progress ->
                        val downloaded = progress.downloadedBytes
                        val total = progress.totalBytes
                        val percent = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            runCatching { onProgress(downloaded, total, percent) }
                        }
                    }
                }
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "prepare failed for $languageCode", t)
            Result.failure(
                IllegalStateException("آماده‌سازی مدل Foxlet برای ${SpeechModels.persianName(languageCode)} ناموفق بود: ${t.message ?: "خطای نامشخص"}")
            )
        }
    }

    suspend fun translate(context: Context, text: String, languageCode: String): Result<String> {
        if (!isSupported()) {
            return Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "موتور Foxlet روی این گوشی پشتیبانی نمی‌شود. در بخش «مدل‌ها» موتور ML Kit را انتخاب کنید."
                )
            )
        }
        val pairs = pairsFor(languageCode)
        if (pairs.isEmpty()) {
            return Result.failure(
                TranslationException(TranslationErrorKind.MODEL, "این زبان برای ترجمهٔ آفلاین Foxlet پشتیبانی نمی‌شود.")
            )
        }
        return try {
            val foxlet = getClient(context)
            val models: List<InstalledModel> = withContext(Dispatchers.IO) {
                pairs.map { pair ->
                    try {
                        foxlet.models.prepare(pair, PreparePolicy.LocalOnly)
                    } catch (t: Throwable) {
                        throw IllegalStateException(
                            "مدل Foxlet برای ${SpeechModels.persianName(languageCode)} آماده نیست. در بخش «مدل‌ها» دکمهٔ آماده‌سازی Foxlet را بزنید."
                        )
                    }
                }
            }
            val output = withContext(Dispatchers.IO) {
                if (models.size == 1) {
                    foxlet.translator.translate(text, models[0])
                } else {
                    foxlet.translator.translatePivot(text, models[0], models[1])
                }
            }
            val clean = output.trim()
            if (clean.isBlank()) {
                Result.failure(TranslationException(TranslationErrorKind.UNKNOWN, "Foxlet ترجمهٔ خالی برگرداند."))
            } else {
                Result.success(clean)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (te: TranslationException) {
            Result.failure(te)
        } catch (t: Throwable) {
            Log.w(TAG, "translate failed for $languageCode", t)
            Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "ترجمهٔ آفلاین Foxlet ممکن نشد: ${t.message ?: "خطای نامشخص"}"
                )
            )
        }
    }

    suspend fun delete(context: Context, languageCode: String): Result<Unit> {
        if (!isSupported()) return Result.success(Unit)
        return try {
            val foxlet = getClient(context)
            withContext(Dispatchers.IO) {
                for (pair in pairsFor(languageCode)) {
                    runCatching { foxlet.models.deleteAll(pair) }
                }
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "delete failed for $languageCode", t)
            Result.failure(IllegalStateException(t.message ?: "حذف مدل Foxlet ناموفق بود."))
        }
    }

    fun modelDirectoryNote(): String =
        "مدل‌ها در حافظهٔ خصوصی برنامه (translation-models) ذخیره می‌شوند و Foxlet خودش دانلود را ادامه می‌دهد."
}
