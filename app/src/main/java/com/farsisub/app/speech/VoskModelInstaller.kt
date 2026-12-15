package com.farsisub.app.speech

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Extracts the real Vosk English model (vosk-model-small-en-us-0.15.zip, bundled in APK assets
 * by the build) into app-private storage on first use.
 */
object VoskModelInstaller {
    private const val MODEL_ASSET = "vosk-model-en.zip"
    private const val MODEL_DIR_NAME = "vosk-model-en"

    fun modelDir(context: Context): File = File(context.filesDir, MODEL_DIR_NAME)

    fun isReady(context: Context): Boolean {
        val dir = modelDir(context)
        return File(dir, ".ready").exists() &&
            File(dir, "am/final.mdl").exists() &&
            File(dir, "conf/model.conf").exists()
    }

    @Synchronized
    fun ensureInstalled(context: Context): File {
        val target = modelDir(context)
        if (isReady(context)) return target

        if (target.exists()) target.deleteRecursively()
        if (!target.mkdirs() && !target.exists()) {
            throw IOException("امکان ساخت پوشهٔ مدل صوتی نیست")
        }

        try {
            val raw = try {
                context.assets.open(MODEL_ASSET)
            } catch (e: FileNotFoundException) {
                throw IOException("فایل مدل صوتی در بستهٔ برنامه نیست")
            }
            raw.use { input ->
                ZipInputStream(BufferedInputStream(input)).use { zip ->
                    val buffer = ByteArray(64 * 1024)
                    val canonicalTarget = target.canonicalPath + File.separator
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        if (name.isNotEmpty()) {
                            val parts = name.split('/')
                            // The upstream zip has one top-level folder; strip it.
                            val relative = if (parts.size > 1 && parts[0].startsWith("vosk-model")) {
                                parts.drop(1).joinToString("/")
                            } else {
                                name
                            }
                            if (relative.isNotEmpty()) {
                                val outFile = File(target, relative)
                                if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                                    throw IOException("ساختار بستهٔ مدل صوتی نامعتبر است")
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
            if (!File(target, "am/final.mdl").exists() || !File(target, "conf/model.conf").exists()) {
                throw IOException("ساختار مدل صوتی استخراج‌شده معتبر نیست")
            }
            File(target, ".ready").writeText("ok")
            return target
        } catch (t: Throwable) {
            runCatching { target.deleteRecursively() }
            throw t
        }
    }
}
