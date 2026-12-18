package com.farsisub.app.translate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.util.Log
import com.farsisub.app.speech.SpeechModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer

/**
 * Offline multilingual translation with the M2M100 418M model running on ONNX Runtime.
 *
 * One quantized model (encoder + decoder, about 635 MB) translates English, German,
 * Spanish, Turkish, Japanese and Korean to Persian fully on the phone. The files are
 * downloaded once into the app's external files folder. There is no dependency on
 * Google Play services.
 */
object OnnxTranslator {
    private const val TAG = "OnnxTranslator"
    private const val BASE_URL = "https://huggingface.co/Xenova/m2m100_418M/resolve/main/"
    private const val EOS = 2L
    private const val PAD = 1L
    private const val UNK = 3L
    private const val D_MODEL = 1024L
    private const val VOCAB_SIZE = 128112
    private const val MAX_NEW_TOKENS = 128
    private const val MAX_SOURCE_TOKENS = 120
    private const val TARGET_LANG_TOKEN = "__fa__"
    private const val READY_FILE = ".ready"

    private val SUPPORTED_LANGUAGES = setOf("en", "de", "es", "tr", "ja", "ko")

    private data class ModelFile(val urlPath: String, val name: String, val bytes: Long)

    private val FILES = listOf(
        ModelFile("onnx/encoder_model_quantized.onnx", "encoder.onnx", 287_856_370L),
        ModelFile("onnx/decoder_model_quantized.onnx", "decoder.onnx", 339_181_945L),
        ModelFile("tokenizer.json", "tokenizer.json", 7_988_527L)
    )
    private val TOTAL_BYTES = FILES.sumOf { it.bytes }

    private val mutex = Mutex()

    @Volatile
    private var cachedTokenizer: M2mTokenizer? = null

    @Volatile
    private var cachedTokenizerPath: String? = null

    fun modelDir(context: Context): File {
        val appContext = context.applicationContext
        val base = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
        return File(File(base, "FarsiSub"), "onnx-m2m100")
    }

    fun isReady(context: Context): Boolean {
        val dir = modelDir(context)
        if (!File(dir, READY_FILE).exists()) return false
        return FILES.all { file ->
            val f = File(dir, file.name)
            f.isFile && f.length() >= minBytes(file)
        }
    }

    fun deleteModel(context: Context) {
        val dir = modelDir(context)
        runCatching { dir.deleteRecursively() }
        cachedTokenizer = null
        cachedTokenizerPath = null
    }

    private fun minBytes(file: ModelFile): Long = file.bytes * 9 / 10

    suspend fun downloadModel(
        context: Context,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext
            val dir = modelDir(appContext)
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("امکان ساخت پوشهٔ مدل ONNX نیست.")
            }
            val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: throw IOException("سرویس دانلود اندروید در دسترس نیست.")

            val remaining = FILES.sumOf { file ->
                val dest = File(dir, file.name)
                if (dest.isFile && dest.length() >= minBytes(file)) 0L else file.bytes
            }
            val free = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (free < remaining + 64L * 1024 * 1024) {
                val needed = (remaining + 64L * 1024 * 1024) / (1024 * 1024)
                throw IOException("فضای حافظه کافی نیست. برای مدل ONNX حدود $needed مگابایت فضای خالی لازم است.")
            }

            var completedBefore = 0L
            for (file in FILES) {
                val dest = File(dir, file.name)
                if (dest.isFile && dest.length() >= minBytes(file)) {
                    completedBefore += file.bytes
                    continue
                }
                runCatching { dest.delete() }

                val request = DownloadManager.Request(Uri.parse(BASE_URL + file.urlPath)).apply {
                    setTitle("FarsiSub — مدل ترجمهٔ ONNX")
                    setDescription("دانلود ${file.name}")
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setAllowedOverMetered(true)
                    setAllowedOverRoaming(false)
                    setDestinationInExternalFilesDir(
                        appContext,
                        Environment.DIRECTORY_DOWNLOADS,
                        "FarsiSub/onnx-m2m100/${file.name}"
                    )
                }
                val id = try {
                    dm.enqueue(request)
                } catch (t: Throwable) {
                    throw IOException("شروع دانلود مدل ONNX ممکن نشد: ${t.message ?: "خطای نامشخص"}")
                }

                var lastPercent = -1
                while (true) {
                    currentCoroutineContext().ensureActive()
                    var status = -1
                    var downloaded = 0L
                    dm.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                            val bytesIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                            if (bytesIndex >= 0) downloaded = cursor.getLong(bytesIndex).coerceAtLeast(0)
                        }
                    }
                    if (status == -1) throw IOException("وضعیت دانلود پیدا نشد.")
                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        val overall = completedBefore + downloaded.coerceAtLeast(dest.length())
                        val pct = ((overall * 100L) / TOTAL_BYTES).toInt().coerceIn(0, 100)
                        runCatching { onProgress(overall, TOTAL_BYTES, pct) }
                        break
                    }
                    if (status == DownloadManager.STATUS_FAILED) {
                        val reason = failureReason(dm, id)
                        throw IOException("دانلود ${file.name} ناموفق بود: $reason")
                    }
                    val overall = completedBefore + downloaded
                    val pct = ((overall * 100L) / TOTAL_BYTES).toInt().coerceIn(0, 100)
                    if (pct != lastPercent) {
                        lastPercent = pct
                        runCatching { onProgress(overall, TOTAL_BYTES, pct) }
                    }
                    delay(500)
                }
                if (!dest.isFile || dest.length() < minBytes(file)) {
                    throw IOException("فایل ${file.name} کامل دانلود نشد. دوباره تلاش کنید.")
                }
                completedBefore += file.bytes
            }
            File(dir, READY_FILE).writeText("ok")
            cachedTokenizer = null
            cachedTokenizerPath = null
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "downloadModel failed", t)
            Result.failure(t)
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

    suspend fun translate(context: Context, text: String, sourceLang: String): Result<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.success("")
        if (!SUPPORTED_LANGUAGES.contains(sourceLang)) {
            return Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "زبان ${SpeechModels.persianName(sourceLang)} برای موتور ONNX پشتیبانی نمی‌شود. ML Kit یا حالت آنلاین را انتخاب کنید."
                )
            )
        }
        val appContext = context.applicationContext
        if (!isReady(appContext)) {
            return Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "مدل ترجمهٔ ONNX دانلود نشده است. از بخش «مدل‌ها» مدل ONNX را دانلود کنید یا ML Kit را انتخاب کنید."
                )
            )
        }
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val dir = modelDir(appContext)
                    val tokenizer = tokenizer(appContext)
                    val sourceIds = tokenizer.encode(clean, sourceLang)
                    val output = runInference(dir, tokenizer, sourceIds)
                    val translated = output.trim()
                    if (translated.isBlank()) {
                        Result.failure(
                            TranslationException(TranslationErrorKind.UNKNOWN, "ONNX ترجمهٔ خالی برگرداند.")
                        )
                    } else {
                        Result.success(translated)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (te: TranslationException) {
                    Result.failure(te)
                } catch (oom: OutOfMemoryError) {
                    Result.failure(
                        TranslationException(
                            TranslationErrorKind.MODEL,
                            "حافظهٔ گوشی برای اجرای مدل ONNX کافی نیست. موتور ML Kit را امتحان کنید."
                        )
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "translate failed for $sourceLang", t)
                    Result.failure(
                        TranslationException(
                            TranslationErrorKind.MODEL,
                            "ترجمهٔ آفلاین ONNX ممکن نشد: ${t.message ?: "خطای نامشخص"}"
                        )
                    )
                }
            }
        }
    }

    private fun encodeSource(
        env: OrtEnvironment,
        options: OrtSession.SessionOptions,
        dir: File,
        sourceIds: LongArray
    ): FloatBuffer {
        val seqLen = sourceIds.size.toLong()
        val session = env.createSession(File(dir, "encoder.onnx").absolutePath, options)
        try {
            val inputTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(sourceIds), longArrayOf(1, seqLen))
            val maskTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(LongArray(sourceIds.size) { 1L }),
                longArrayOf(1, seqLen)
            )
            try {
                val encoded = session.run(
                    mapOf("input_ids" to inputTensor, "attention_mask" to maskTensor),
                    setOf("last_hidden_state")
                )
                return encoded.useClose { result ->
                    val tensor = result.get("last_hidden_state").orElse(null) as? OnnxTensor
                        ?: throw IOException("خروجی encoder پیدا نشد.")
                    tensor.floatBuffer
                }
            } finally {
                runCatching { inputTensor.close() }
                runCatching { maskTensor.close() }
            }
        } finally {
            runCatching { session.close() }
        }
    }

    private fun runInference(dir: File, tokenizer: M2mTokenizer, sourceIds: LongArray): String {
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        // Hidden states are copied out of the encoder session so only one model is in RAM at a time.
        val hiddenBuffer = encodeSource(env, options, dir, sourceIds)
        val seqLen = sourceIds.size.toLong()

        val decoderInput = ArrayList<Long>()
        decoderInput.add(EOS)
        decoderInput.add((tokenizer.langId(TARGET_LANG_TOKEN) ?: 128025).toLong())
        val maxNew = minOf(MAX_NEW_TOKENS, sourceIds.size * 3 + 10)
        val encoderMask = LongArray(sourceIds.size) { 1L }
        val outputIds = ArrayList<Int>()

        val decoderSession = env.createSession(File(dir, "decoder.onnx").absolutePath, options)
        try {
            val hidden = OnnxTensor.createTensor(env, hiddenBuffer, longArrayOf(1, seqLen, D_MODEL))
            val mask = OnnxTensor.createTensor(env, LongBuffer.wrap(encoderMask), longArrayOf(1, seqLen))
            try {
                for (step in 0 until maxNew) {
                    val current = decoderInput.toLongArray()
                    val currentTensor = OnnxTensor.createTensor(
                        env,
                        LongBuffer.wrap(current),
                        longArrayOf(1, current.size.toLong())
                    )
                    val next = currentTensor.useClose { idTensor ->
                        val result = decoderSession.run(
                            mapOf(
                                "input_ids" to idTensor,
                                "encoder_hidden_states" to hidden,
                                "encoder_attention_mask" to mask
                            ),
                            setOf("logits")
                        )
                        result.useClose { out ->
                            val tensor = out.get("logits").orElse(null) as? OnnxTensor
                                ?: throw IOException("خروجی decoder پیدا نشد.")
                            val logits = tensor.floatBuffer
                            val offset = (current.size - 1) * VOCAB_SIZE
                            var bestId = -1
                            var bestScore = Float.NEGATIVE_INFINITY
                            for (i in 0 until VOCAB_SIZE) {
                                val score = logits.get(offset + i)
                                if (score > bestScore) {
                                    bestScore = score
                                    bestId = i
                                }
                            }
                            bestId
                        }
                    }
                    if (next < 0) break
                    val nextId = next.toLong()
                    if (nextId == EOS || nextId == PAD) break
                    if (nextId != UNK) outputIds.add(next)
                    decoderInput.add(nextId)
                }
            } finally {
                runCatching { hidden.close() }
                runCatching { mask.close() }
            }
        } finally {
            runCatching { decoderSession.close() }
        }
        return tokenizer.decode(outputIds)
    }

    private fun tokenizer(context: Context): M2mTokenizer {
        val file = File(modelDir(context), "tokenizer.json")
        val cached = cachedTokenizer
        if (cached != null && cachedTokenizerPath == file.absolutePath) return cached
        val loaded = M2mTokenizer.load(file)
        cachedTokenizer = loaded
        cachedTokenizerPath = file.absolutePath
        return loaded
    }

    private inline fun <T : AutoCloseable?, R> T.useClose(block: (T) -> R): R {
        try {
            return block(this)
        } finally {
            runCatching { this?.close() }
        }
    }

    /** Minimal tokenizer for the M2M100 tokenizer.json (BPE with SentencePiece-style metaspace). */
    private class M2mTokenizer(
        private val vocab: HashMap<String, Int>,
        private val id2tok: Array<String?>,
        private val mergeRanks: HashMap<String, Int>
    ) {
        private val eosId = vocab["</s>"] ?: 2
        private val unkId = vocab["<unk>"] ?: 3

        fun langId(token: String): Int? = vocab[token]

        fun encode(text: String, sourceLang: String): LongArray {
            val normalized = normalize(text)
            val ids = ArrayList<Int>()
            ids.add(vocab["__${sourceLang}__"] ?: vocab["__en__"] ?: 128022)
            var count = 0
            if (normalized.isNotEmpty()) {
                for (word in normalized.split(' ')) {
                    if (word.isEmpty()) continue
                    val wordWithMarker = "\u2581$word"
                    val pieces = bpe(wordWithMarker)
                    for (piece in pieces) {
                        ids.add(vocab[piece] ?: unkId)
                        count++
                        if (count >= MAX_SOURCE_TOKENS) break
                    }
                    if (count >= MAX_SOURCE_TOKENS) break
                }
            }
            ids.add(eosId)
            return LongArray(ids.size) { ids[it].toLong() }
        }

        private fun bpe(word: String): List<String> {
            if (vocab.containsKey(word)) return listOf(word)
            val syms = ArrayList<String>(word.length)
            for (ch in word) syms.add(ch.toString())
            while (syms.size > 1) {
                var bestRank = Int.MAX_VALUE
                var bestPos = -1
                for (i in 0 until syms.size - 1) {
                    val rank = mergeRanks[syms[i] + '\u0001' + syms[i + 1]]
                    if (rank != null && rank < bestRank) {
                        bestRank = rank
                        bestPos = i
                    }
                }
                if (bestPos < 0) break
                syms[bestPos] = syms[bestPos] + syms[bestPos + 1]
                syms.removeAt(bestPos + 1)
            }
            return syms
        }

        fun decode(ids: List<Int>): String {
            val sb = StringBuilder()
            for (id in ids) {
                if (id == eosId) break
                val token = id2tok.getOrNull(id) ?: continue
                if (token.startsWith("__") && token.endsWith("__")) continue
                if (token.length > 2 && token.startsWith("<") && token.endsWith(">")) continue
                sb.append(token)
            }
            return sb.toString()
                .replace('\u2581', ' ')
                .replace(Regex(" {2,}"), " ")
                .trim()
        }

        private fun normalize(text: String): String {
            val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
            return nfkc
                .replace(Regex("[\\t\\r\\n\\u00A0]+"), " ")
                .replace(Regex(" {2,}"), " ")
                .trim()
        }

        companion object {
            fun load(file: File): M2mTokenizer {
                if (!file.isFile) throw IOException("فایل توکنایزر ONNX پیدا نشد.")
                val text = file.readText()
                val modelIdx = text.indexOf("\"model\"").let { if (it < 0) 0 else it }
                val vocab = HashMap<String, Int>(200_000)
                var maxId = 0

                val vocabKey = text.indexOf("\"vocab\"", modelIdx)
                if (vocabKey < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست (vocab پیدا نشد).")
                var i = text.indexOf('{', vocabKey)
                if (i < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست.")
                i++
                val n = text.length
                while (i < n) {
                    while (i < n && (text[i].isWhitespace() || text[i] == ',')) i++
                    if (i >= n || text[i] == '}') break
                    if (text[i] != '"') {
                        i++
                        continue
                    }
                    val key = StringBuilder()
                    i++
                    while (i < n && text[i] != '"') {
                        val c = text[i]
                        if (c == '\\' && i + 1 < n) {
                            i++
                            key.append(unescape(text, i))
                            if (text[i] == 'u') i += 4
                        } else {
                            key.append(c)
                        }
                        i++
                    }
                    i++
                    while (i < n && text[i] != ':') i++
                    i++
                    while (i < n && text[i].isWhitespace()) i++
                    var value = 0
                    while (i < n && text[i].isDigit()) {
                        value = value * 10 + (text[i] - '0')
                        i++
                    }
                    vocab[key.toString()] = value
                    if (value > maxId) maxId = value
                }

                val id2tok = arrayOfNulls<String>(maxId + 1)
                for ((k, v) in vocab) {
                    if (v in 0..maxId && id2tok[v] == null) id2tok[v] = k
                }

                val mergeRanks = HashMap<String, Int>(300_000)
                val mergesKey = text.indexOf("\"merges\"", modelIdx)
                if (mergesKey < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست (merges پیدا نشد).")
                i = text.indexOf('[', mergesKey)
                if (i < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست.")
                i++
                var rank = 0
                while (i < n) {
                    while (i < n && (text[i].isWhitespace() || text[i] == ',')) i++
                    if (i >= n || text[i] == ']') break
                    if (text[i] != '"') {
                        i++
                        continue
                    }
                    val merge = StringBuilder()
                    i++
                    while (i < n && text[i] != '"') {
                        val c = text[i]
                        if (c == '\\' && i + 1 < n) {
                            i++
                            merge.append(unescape(text, i))
                            if (text[i] == 'u') i += 4
                        } else {
                            merge.append(c)
                        }
                        i++
                    }
                    i++
                    val m = merge.toString()
                    val sp = m.indexOf(' ')
                    if (sp > 0 && sp < m.length - 1) {
                        val a = m.substring(0, sp)
                        val b = m.substring(sp + 1)
                        if (vocab.containsKey(a + b)) {
                            mergeRanks[a + '\u0001' + b] = rank++
                        }
                    }
                }
                return M2mTokenizer(vocab, id2tok, mergeRanks)
            }

            private fun unescape(text: String, index: Int): Char {
                val e = text[index]
                return when (e) {
                    'n' -> '\n'
                    't' -> '\t'
                    'r' -> '\r'
                    'b' -> '\b'
                    'f' -> '\u000C'
                    'u' -> {
                        val code = if (index + 4 < text.length) {
                            text.substring(index + 1, index + 5).toIntOrNull(16)
                        } else null
                        code?.toChar() ?: 'u'
                    }
                    else -> e
                }
            }
        }
    }
}
