package com.farsisub.app.speech

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class SpeechModelMissingException(val model: SpeechModel) : IOException(
    "مدل صوتی «${model.title}» دانلود نشده است. از بخش «مدل‌ها» آن را دانلود و انتخاب کنید."
)

/**
 * Installs, downloads, extracts and deletes Vosk speech models.
 * - The bundled English small model is extracted from APK assets.
 * - Every other model is downloaded from alphacephei.com into app-private storage.
 */
object SpeechModelManager {

    fun modelDir(context: Context, model: SpeechModel): File {
        // Keep the original directory for the bundled model so v1.0.0 installations
        // do not need to extract it again after an update.
        return if (model.id == SpeechModels.DEFAULT_ID) {
            File(context.filesDir, "vosk-model-en")
        } else {
            File(File(context.filesDir, "speech-models"), model.id)
        }
    }

    fun isInstalled(context: Context, model: SpeechModel): Boolean {
        val dir = modelDir(context, model)
        return File(dir, ".ready").exists() &&
            File(dir, "am/final.mdl").exists() &&
            File(dir, "conf/model.conf").exists()
    }

    /** Returns the usable model directory. Extracts the bundled asset if needed. */
    @Synchronized
    fun ensureInstalled(context: Context, modelId: String): File {
        val model = SpeechModels.byId(modelId)
        val target = modelDir(context, model)
        if (isInstalled(context, model)) return target
        val asset = model.assetName ?: throw SpeechModelMissingException(model)
        extractAsset(context, asset, target)
        if (!isInstalled(context, model)) {
            throw IOException("ساختار مدل صوتی استخراج‌شده معتبر نیست.")
        }
        return target
    }

    /** True when at least one speech model is ready for this language. */
    fun installedModelForLanguage(context: Context, languageCode: String): SpeechModel? {
        return SpeechModels.forLanguage(languageCode).firstOrNull { isInstalled(context, it) }
    }

    fun delete(context: Context, model: SpeechModel) {
        val dir = modelDir(context, model)
        runCatching { dir.deleteRecursively() }
        runCatching { File(context.cacheDir, "speech-${model.id}.zip.part").delete() }
    }

    /**
     * Downloads and extracts a remote Vosk model. Safe to cancel: the coroutine is
     * checked while downloading and extracting, and partial files are removed.
     */
    suspend fun downloadModel(
        context: Context,
        model: SpeechModel,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val urlText = model.url ?: throw IOException("این مدل داخل برنامه است و نیازی به دانلود ندارد.")
        val appContext = context.applicationContext
        val target = modelDir(appContext, model)
        val parent = target.parentFile ?: appContext.filesDir
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("امکان ساخت پوشهٔ مدل صوتی نیست.")
        }
        val tempFile = File(parent, "${model.id}.zip.part")
        var lastPercent = -1
        try {
            val connection = (URL(urlText).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "FarsiSub/1.1 (Android)")
            }
            val code = try {
                connection.responseCode
            } catch (t: Throwable) {
                runCatching { connection.disconnect() }
                throw t
            }
            if (code !in 200..299) {
                runCatching { connection.disconnect() }
                throw IOException("سرور دریافت مدل پاسخ HTTP $code داد.")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: -1L
            if (total > 0) {
                val free = runCatching { StatFs(parent.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                // The archive and the extracted model both need space.
                if (free < total * 2L + 64L * 1024 * 1024) {
                    runCatching { connection.disconnect() }
                    throw IOException(
                        "فضای حافظه کافی نیست. برای این مدل حدود ${formatMb(total * 2L)} مگابایت فضای خالی لازم است."
                    )
                }
            }
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val percent = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            runCatching { onProgress(downloaded, total, percent) }
                        }
                    }
                }
            }
            runCatching { connection.disconnect() }
            currentCoroutineContext().ensureActive()
            if (target.exists()) target.deleteRecursively()
            if (!target.mkdirs() && !target.exists()) {
                throw IOException("امکان ساخت پوشهٔ مدل صوتی نیست.")
            }
            extractZip(tempFile, target)
            if (!File(target, "am/final.mdl").exists() || !File(target, "conf/model.conf").exists()) {
                throw IOException("ساختار بستهٔ مدل صوتی معتبر نیست.")
            }
            File(target, ".ready").writeText("ok")
            tempFile.delete()
            runCatching { onProgress(downloaded, total, 100) }
            target
        } catch (ce: CancellationException) {
            runCatching { target.deleteRecursively() }
            tempFile.delete()
            throw ce
        } catch (t: Throwable) {
            if (!File(target, ".ready").exists()) runCatching { target.deleteRecursively() }
            tempFile.delete()
            if (t is IOException) throw t
            throw IOException(t.message ?: "دانلود مدل صوتی ناموفق بود.")
        }
    }

    private fun extractAsset(context: Context, assetName: String, target: File) {
        if (target.exists()) target.deleteRecursively()
        if (!target.mkdirs() && !target.exists()) {
            throw IOException("امکان ساخت پوشهٔ مدل صوتی نیست.")
        }
        try {
            val raw = try {
                context.assets.open(assetName)
            } catch (e: FileNotFoundException) {
                throw IOException("فایل مدل صوتی در بستهٔ برنامه نیست.")
            }
            raw.use { input ->
                ZipInputStream(BufferedInputStream(input)).use { zip -> extractZipStream(zip, target) }
            }
            if (!File(target, "am/final.mdl").exists() || !File(target, "conf/model.conf").exists()) {
                throw IOException("ساختار مدل صوتی استخراج‌شده معتبر نیست.")
            }
            File(target, ".ready").writeText("ok")
        } catch (t: Throwable) {
            runCatching { target.deleteRecursively() }
            if (t is IOException) throw t
            throw IOException(t.message ?: "استخراج مدل صوتی ناموفق بود.")
        }
    }

    private fun extractZip(zipFile: File, target: File) {
        FileInputStream(zipFile).use { input ->
            ZipInputStream(BufferedInputStream(input)).use { zip -> extractZipStream(zip, target) }
        }
    }

    private fun extractZipStream(zip: ZipInputStream, target: File) {
        val buffer = ByteArray(128 * 1024)
        val canonicalTarget = target.canonicalPath + File.separator
        var entry = zip.nextEntry
        while (entry != null) {
            val name = entry.name.replace('\\', '/').trimStart('/')
            if (name.isNotEmpty()) {
                val parts = name.split('/')
                // Upstream Vosk archives contain one top-level folder; strip it.
                val relative = if (parts.size > 1 && parts[0].startsWith("vosk-model")) {
                    parts.drop(1).joinToString("/")
                } else {
                    name
                }
                if (relative.isNotEmpty()) {
                    val outFile = File(target, relative)
                    if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                        throw IOException("ساختار بستهٔ مدل صوتی نامعتبر است.")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { output ->
                            var read = zip.read(buffer)
                            while (read > 0) {
                                output.write(buffer, 0, read)
                                read = zip.read(buffer)
                            }
                        }
                    }
                }
            }
            zip.closeEntry()
            entry = zip.nextEntry
        }
    }

    private fun formatMb(bytes: Long): Long = (bytes / (1024L * 1024L)).coerceAtLeast(1L)
}
