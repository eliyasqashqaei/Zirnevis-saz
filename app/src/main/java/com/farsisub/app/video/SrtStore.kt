package com.farsisub.app.video

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

data class SavedSubtitle(
    val shareUri: Uri,
    val displayName: String,
    val locationLabel: String,
    val file: File? = null
)

/** Saves the generated Persian SRT in the public Downloads folder (or app Downloads on old Android). */
object SrtStore {
    fun saveToDownloads(context: Context, videoName: String, srtContent: String): SavedSubtitle {
        val base = sanitizeBaseName(videoName)
        val fileName = "$base.fa.srt"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/x-subrip")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FarsiSub")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("ساخت فایل زیرنویس در پوشهٔ Downloads ممکن نشد.")
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    output.write(srtContent.toByteArray(Charsets.UTF_8))
                } ?: throw IOException("نوشتن فایل زیرنویس ممکن نشد.")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                if (t is IOException) throw t
                throw IOException("ذخیرهٔ فایل زیرنویس ناموفق بود: ${t.message ?: "نامشخص"}")
            }
            SavedSubtitle(
                shareUri = uri,
                displayName = fileName,
                locationLabel = "Downloads/FarsiSub/$fileName"
            )
        } else {
            val downloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val dir = File(downloads, "FarsiSub")
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("ساخت پوشهٔ زیرنویس ممکن نشد.")
            }
            val file = File(dir, fileName)
            file.writeText(srtContent, Charsets.UTF_8)
            val shareUri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                file
            )
            SavedSubtitle(
                shareUri = shareUri,
                displayName = fileName,
                locationLabel = file.absolutePath,
                file = file
            )
        }
    }

    private fun sanitizeBaseName(videoName: String): String {
        val withoutExt = videoName.substringBeforeLast('.', videoName)
        val cleaned = withoutExt.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim()
        return cleaned.ifBlank { "video" }.take(80)
    }
}
