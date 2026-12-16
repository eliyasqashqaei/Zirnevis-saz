package com.farsisub.app.speech

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

class SpeechModelMissingException(val model: SpeechModel) : IOException(
    "مدل صوتی «${model.title}» دانلود نشده است. از بخش «مدل‌ها» آن را دانلود یا از فایل وارد کنید."
)

/**
 * Installs, downloads, extracts and deletes offline speech models.
 *
 * - The bundled English small Vosk model is extracted from APK assets.
 * - Remote models are downloaded with Android DownloadManager, so the transfer keeps
 *   running when the app is in the background or the screen is locked.
 * - Users can also download a model with an external downloader and import the archive
 *   with a file picker or from the FarsiSub folder.
 */
object SpeechModelManager {

    private val SHERPA_FILES = setOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt")

    fun modelDir(context: Context, model: SpeechModel): File {
        return if (model.id == SpeechModels.DEFAULT_ID) {
            File(context.filesDir, "vosk-model-en")
        } else {
            File(File(context.filesDir, "speech-models"), model.id)
        }
    }

    /** Shared folder that is easy to find and where in-app downloads are saved. */
    fun downloadFolder(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(base, "FarsiSub").apply { runCatching { mkdirs() } }
    }

    fun isInstalled(context: Context, model: SpeechModel): Boolean {
        val dir = modelDir(context, model)
        if (!File(dir, ".ready").exists()) return false
        return when (model.engine) {
            SpeechEngineType.VOSK ->
                File(dir, "am/final.mdl").exists() && File(dir, "conf/model.conf").exists()
            SpeechEngineType.SHERPA ->
                SHERPA_FILES.all { File(dir, it).exists() }
        }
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

    fun installedModelForLanguage(context: Context, languageCode: String): SpeechModel? {
        return SpeechModels.forLanguage(languageCode).firstOrNull { isInstalled(context, it) }
    }

    fun delete(context: Context, model: SpeechModel) {
        if (model.isBundled) return
        val dir = modelDir(context, model)
        runCatching { dir.deleteRecursively() }
        runCatching { File(downloadFolder(context), model.archiveFileName).delete() }
    }

    /**
     * Downloads and extracts a remote model with DownloadManager. The system keeps the
     * transfer alive after the app goes to the background or the screen turns off.
     */
    suspend fun downloadModel(
        context: Context,
        model: SpeechModel,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val urlText = model.url ?: throw IOException("این مدل داخل برنامه است و نیازی به دانلود ندارد.")
        val appContext = context.applicationContext
        val folder = downloadFolder(appContext)
        val fileName = model.archiveFileName
        val dest = File(folder, fileName)
        val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: throw IOException("سرویس دانلود اندروید در دسترس نیست.")

        if (dest.exists()) runCatching { dest.delete() }

        val request = DownloadManager.Request(Uri.parse(urlText)).apply {
            setTitle("FarsiSub — ${model.title}")
            setDescription("دانلود مدل صوتی (${model.sizeLabel})")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
            setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_DOWNLOADS, "FarsiSub/$fileName")
        }
        val id = try {
            dm.enqueue(request)
        } catch (t: Throwable) {
            throw IOException("شروع دانلود ممکن نشد: ${t.message ?: "خطای نامشخص"}")
        }

        var lastPercent = -1
        var spaceChecked = false
        var downloaded = 0L
        var total = -1L
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val query = DownloadManager.Query().setFilterById(id)
                var status = -1
                dm.query(query)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        val bytesIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                        val totalIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                        if (bytesIndex >= 0) downloaded = cursor.getLong(bytesIndex).coerceAtLeast(0)
                        if (totalIndex >= 0) total = cursor.getLong(totalIndex)
                    }
                }
                if (status == -1) throw IOException("وضعیت دانلود پیدا نشد.")
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    runCatching { onProgress(downloaded, total, 100) }
                    break
                }
                if (status == DownloadManager.STATUS_FAILED) {
                    val reason = failureReason(dm, id)
                    throw IOException("دانلود مدل ناموفق بود: $reason")
                }
                if (total > 0 && !spaceChecked) {
                    spaceChecked = true
                    val free = runCatching { StatFs(folder.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                    if (free < total * 2L + 64L * 1024 * 1024) {
                        runCatching { dm.remove(id) }
                        throw IOException(
                            "فضای حافظه کافی نیست. برای این مدل حدود ${formatMb(total * 2L)} مگابایت فضای خالی لازم است."
                        )
                    }
                }
                val percent = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                if (percent != lastPercent) {
                    lastPercent = percent
                    runCatching { onProgress(downloaded, total, percent) }
                }
                delay(500)
            }
        } catch (ce: CancellationException) {
            // Do NOT remove the DownloadManager job: it keeps running in the background.
            throw ce
        } catch (t: Throwable) {
            if (t is IOException) throw t
            throw IOException(t.message ?: "دانلود مدل صوتی ناموفق بود.")
        }

        if (!dest.exists() || dest.length() == 0L) {
            throw IOException("فایل دانلودشده پیدا نشد. ممکن است دانلود هنوز کامل نشده باشد.")
        }
        try {
            val target = installArchive(appContext, model, FileInputStream(dest), dest.name)
            runCatching { dest.delete() }
            target
        } catch (t: Throwable) {
            // Keep the archive so the user can retry from the folder import button.
            throw IOException(t.message ?: "استخراج مدل دانلودشده ناموفق بود.")
        }
    }

    private fun failureReason(dm: DownloadManager, id: Long): String {
        var reason = DownloadManager.ERROR_UNKNOWN
        dm.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)
                if (idx >= 0) reason = cursor.getInt(idx)
            }
        }
        return when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "فضای حافظه کافی نیست."
            DownloadManager.ERROR_DEVICE_NOT_FOUND -> "حافظهٔ دستگاه در دسترس نیست."
            DownloadManager.ERROR_CANNOT_RESUME -> "ادامهٔ دانلود ممکن نشد."
            DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "فایل از قبل وجود دارد."
            DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "سرور پاسخ نامعتبر داد."
            DownloadManager.ERROR_HTTP_DATA_ERROR -> "خطای انتقال داده."
            DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "تعداد تغییر مسیرها زیاد است."
            DownloadManager.ERROR_FILE_ERROR -> "خطای نوشتن فایل."
            else -> "کد خطای $reason"
        }
    }

    // ------------------------------------------------------------ manual import

    /** Imports a downloaded archive into the model directory. */
    suspend fun importFromUri(context: Context, model: SpeechModel, uri: Uri): File =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val rawName = uri.lastPathSegment?.substringAfterLast('/')
            val lowerRaw = rawName?.lowercase() ?: ""
            val name = if (lowerRaw.endsWith(".zip") || lowerRaw.endsWith(".tar.bz2") ||
                lowerRaw.endsWith(".tbz2") || lowerRaw.endsWith(".tbz")
            ) rawName!! else model.archiveFileName
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("خواندن فایل انتخاب‌شده ممکن نشد.")
            input.use { installArchive(appContext, model, it, name) }
        }

    /** Imports an archive or an already extracted folder from the shared FarsiSub folder. */
    suspend fun importFromFolder(context: Context, model: SpeechModel, folder: File): File =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val archive = findArchiveForModel(folder, model)
            if (archive != null && archive.isFile) {
                return@withContext FileInputStream(archive).use { input ->
                    val target = installArchive(appContext, model, input, archive.name)
                    runCatching { archive.delete() }
                    target
                }
            }
            val extracted = findExtractedFolderForModel(folder, model)
            if (extracted != null) {
                return@withContext importExtractedFolder(appContext, model, extracted)
            }
            throw IOException("فایل یا پوشهٔ مربوط به «${model.title}» در ${folder.absolutePath} پیدا نشد.")
        }

    /** Scans a folder and imports every archive/folder that matches a known model. */
    suspend fun scanFolder(context: Context, folder: File): List<ImportOutcome> =
        withContext(Dispatchers.IO) {
            val results = ArrayList<ImportOutcome>()
            val files = folder.listFiles()?.sortedBy { it.name } ?: emptyList()
            for (file in files) {
                val model = matchModelForFile(file.name) ?: continue
                if (isInstalled(context, model)) continue
                try {
                    if (file.isDirectory) importExtractedFolder(context.applicationContext, model, file)
                    else FileInputStream(file).use { input ->
                        installArchive(context.applicationContext, model, input, file.name).also {
                            runCatching { file.delete() }
                        }
                    }
                    results.add(ImportOutcome(model, null))
                } catch (t: Throwable) {
                    results.add(ImportOutcome(model, t.message ?: "ورود مدل ناموفق بود."))
                }
            }
            results
        }

    fun matchModelForFile(fileNameRaw: String): SpeechModel? {
        val name = fileNameRaw.lowercase()
        val unzipped = name.substringBeforeLast('.').lowercase()
        return SpeechModels.all
            .filter { !it.isBundled }
            .firstOrNull { model ->
                val archive = model.archiveFileName.lowercase()
                name == archive ||
                    unzipped == archive.substringBeforeLast('.').lowercase() ||
                    name.contains(model.id.lowercase()) ||
                    name.contains(archive.substringBeforeLast('.').lowercase())
            }
    }

    private fun findArchiveForModel(folder: File, model: SpeechModel): File? {
        val archive = model.archiveFileName
        val exact = File(folder, archive)
        if (exact.exists()) return exact
        val wanted = archive.lowercase()
        return folder.listFiles()?.firstOrNull {
            it.isFile && (it.name.equals(archive, ignoreCase = true) ||
                it.name.lowercase().contains(wanted.substringBeforeLast('.').lowercase()))
        }
    }

    private fun findExtractedFolderForModel(folder: File, model: SpeechModel): File? {
        val archiveBase = model.archiveFileName.substringBeforeLast('.').lowercase()
        return folder.listFiles()?.firstOrNull { entry ->
            entry.isDirectory && (entry.name.equals(model.id, ignoreCase = true) ||
                entry.name.lowercase().contains(archiveBase) ||
                entry.name.lowercase().contains(model.archiveFileName.lowercase()))
        }
    }

    private fun importExtractedFolder(context: Context, model: SpeechModel, source: File): File {
        val target = modelDir(context, model)
        if (target.exists()) target.deleteRecursively()
        if (!target.mkdirs() && !target.exists()) throw IOException("امکان ساخت پوشهٔ مدل صوتی نیست.")
        source.copyRecursively(target, overwrite = true)
        if (!verifyStructure(target, model)) {
            runCatching { target.deleteRecursively() }
            throw IOException("ساختار پوشهٔ مدل صوتی معتبر نیست. پوشه باید فایل‌های مدل را مستقیم داشته باشد.")
        }
        File(target, ".ready").writeText("ok")
        return target
    }

    // ------------------------------------------------------------ extraction

    /** Extracts a zip or tar.bz2 archive into the model directory and marks it ready. */
    private fun installArchive(
        context: Context,
        model: SpeechModel,
        input: InputStream,
        fileName: String
    ): File {
        val target = modelDir(context, model)
        val parent = target.parentFile ?: context.filesDir
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("امکان ساخت پوشهٔ مدل صوتی نیست.")
        }
        if (target.exists()) target.deleteRecursively()
        if (!target.mkdirs() && !target.exists()) {
            throw IOException("امکان ساخت پوشهٔ مدل صوتی نیست.")
        }
        try {
            val lower = fileName.lowercase()
            val isTarBz = lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz")
            if (isTarBz) {
                extractTarBz2(input, target, model)
            } else {
                extractVoskZip(input, target)
            }
            if (!verifyStructure(target, model)) {
                throw IOException(
                    if (model.engine == SpeechEngineType.SHERPA)
                        "ساختار بستهٔ مدل Sherpa معتبر نیست (encoder.onnx، decoder.onnx، joiner.onnx و tokens.txt لازم است)."
                    else
                        "ساختار بستهٔ مدل صوتی معتبر نیست."
                )
            }
            File(target, ".ready").writeText("ok")
            return target
        } catch (t: Throwable) {
            runCatching { target.deleteRecursively() }
            if (t is IOException) throw t
            throw IOException(t.message ?: "استخراج مدل صوتی ناموفق بود.")
        }
    }

    private fun verifyStructure(target: File, model: SpeechModel): Boolean =
        when (model.engine) {
            SpeechEngineType.VOSK ->
                File(target, "am/final.mdl").exists() && File(target, "conf/model.conf").exists()
            SpeechEngineType.SHERPA -> SHERPA_FILES.all { File(target, it).exists() }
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
            raw.use { input -> extractVoskZip(input, target) }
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

    private fun extractVoskZip(input: InputStream, target: File) {
        ZipInputStream(BufferedInputStream(input)).use { zip ->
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
    }

    private fun extractTarBz2(input: InputStream, target: File, model: SpeechModel) {
        val canonicalTarget = target.canonicalPath + File.separator
        BZip2CompressorInputStream(BufferedInputStream(input), true).use { bz ->
            TarArchiveInputStream(bz).use { tar ->
                val buffer = ByteArray(128 * 1024)
                var entry = tar.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val rawName = entry.name.replace('\\', '/').trimStart('/')
                        val baseName = rawName.substringAfterLast('/')
                        // Sherpa archives contain a top-level folder plus test files. Keep
                        // only the files required by the recognizer.
                        val wanted = baseName in SHERPA_FILES ||
                            (baseName.endsWith(".onnx") &&
                                (baseName.startsWith("encoder") || baseName.startsWith("decoder") || baseName.startsWith("joiner")))
                        if (wanted) {
                            val outFile = File(target, baseName)
                            if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                                throw IOException("ساختار بستهٔ مدل صوتی نامعتبر است.")
                            }
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { output ->
                                var read = tar.read(buffer)
                                while (read > 0) {
                                    output.write(buffer, 0, read)
                                    read = tar.read(buffer)
                                }
                            }
                        }
                    }
                    entry = tar.nextEntry
                }
            }
        }
    }

    private fun formatMb(bytes: Long): Long = (bytes / (1024L * 1024L)).coerceAtLeast(1L)

    data class ImportOutcome(val model: SpeechModel, val error: String?)
}
