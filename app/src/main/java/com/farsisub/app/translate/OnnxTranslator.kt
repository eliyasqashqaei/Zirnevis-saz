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
 * Offline translation with ONNX Runtime on the phone.
 *
 * All supported models (M2M100 418M, Marian en->fa) share the same ONNX graph layout:
 * encoder(input_ids, attention_mask) -> last_hidden_state, decoder(input_ids,
 * encoder_hidden_states, encoder_attention_mask) -> logits. Only the tokenizer, the
 * vocabulary size and the decoder start tokens differ; they come from [OnnxTranslationModel].
 * Model files are downloaded once into the app's external files folder. There is no
 * dependency on Google Play services.
 */
object OnnxTranslator {
    private const val TAG = "OnnxTranslator"
    private const val MAX_NEW_TOKENS = 128
    private const val MAX_SOURCE_TOKENS = 120
    private const val READY_FILE = ".ready"

    private val mutex = Mutex()

    @Volatile
    private var cachedTokenizer: BpeTokenizer? = null

    @Volatile
    private var cachedTokenizerPath: String? = null

    fun modelDir(context: Context, model: OnnxTranslationModel): File {
        val appContext = context.applicationContext
        val base = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
        return File(File(base, "FarsiSub"), model.folderName)
    }

    fun isReady(context: Context, model: OnnxTranslationModel): Boolean {
        val dir = modelDir(context, model)
        if (!File(dir, READY_FILE).exists()) return false
        return model.files.all { file ->
            val f = File(dir, file.name)
            f.isFile && f.length() >= minBytes(file)
        }
    }

    fun deleteModel(context: Context, model: OnnxTranslationModel) {
        val dir = modelDir(context, model)
        runCatching { dir.deleteRecursively() }
        cachedTokenizer = null
        cachedTokenizerPath = null
    }

    private fun minBytes(file: OnnxModelFile): Long = file.bytes * 9 / 10

    suspend fun downloadModel(
        context: Context,
        model: OnnxTranslationModel,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext
            val dir = modelDir(appContext, model)
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("امکان ساخت پوشهٔ مدل ONNX نیست.")
            }
            val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: throw IOException("سرویس دانلود اندروید در دسترس نیست.")

            val totalBytes = model.totalBytes
            val remaining = model.files.sumOf { file ->
                val dest = File(dir, file.name)
                if (dest.isFile && dest.length() >= minBytes(file)) 0L else file.bytes
            }
            val free = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (free < remaining + 64L * 1024 * 1024) {
                val needed = (remaining + 64L * 1024 * 1024) / (1024 * 1024)
                throw IOException("فضای حافظه کافی نیست. برای مدل ${model.shortTitle} حدود $needed مگابایت فضای خالی لازم است.")
            }

            var completedBefore = 0L
            for (file in model.files) {
                val dest = File(dir, file.name)
                if (dest.isFile && dest.length() >= minBytes(file)) {
                    completedBefore += file.bytes
                    continue
                }
                runCatching { dest.delete() }

                val request = DownloadManager.Request(Uri.parse(model.baseUrl + file.urlPath)).apply {
                    setTitle("FarsiSub — مدل ترجمهٔ ${model.shortTitle}")
                    setDescription("دانلود ${file.name}")
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setAllowedOverMetered(true)
                    setAllowedOverRoaming(false)
                    setDestinationInExternalFilesDir(
                        appContext,
                        Environment.DIRECTORY_DOWNLOADS,
                        "FarsiSub/${model.folderName}/${file.name}"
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
                        val pct = ((overall * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        runCatching { onProgress(overall, totalBytes, pct) }
                        break
                    }
                    if (status == DownloadManager.STATUS_FAILED) {
                        val reason = failureReason(dm, id)
                        throw IOException("دانلود ${file.name} ناموفق بود: $reason")
                    }
                    val overall = completedBefore + downloaded
                    val pct = ((overall * 100L) / totalBytes).toInt().coerceIn(0, 100)
                    if (pct != lastPercent) {
                        lastPercent = pct
                        runCatching { onProgress(overall, totalBytes, pct) }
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

    suspend fun translate(
        context: Context,
        text: String,
        sourceLang: String,
        model: OnnxTranslationModel
    ): Result<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.success("")
        if (!model.supports(sourceLang)) {
            return Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "مدل «${model.shortTitle}» زبان ${SpeechModels.persianName(sourceLang)} را پشتیبانی نمی‌کند. " +
                        "در بخش «مدل‌ها» مدل مناسبی را انتخاب یا دانلود کنید (مثلاً M2M100 چندزبانه)."
                )
            )
        }
        val appContext = context.applicationContext
        if (!isReady(appContext, model)) {
            return Result.failure(
                TranslationException(
                    TranslationErrorKind.MODEL,
                    "مدل ترجمهٔ ${model.shortTitle} دانلود نشده است. از بخش «مدل‌ها» آن را دانلود کنید " +
                        "یا مدل دیگری را انتخاب کنید."
                )
            )
        }
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val dir = modelDir(appContext, model)
                    val tokenizer = tokenizer(model, dir)
                    val sourceIds = tokenizer.encode(clean, sourceLang)
                    val output = runInference(dir, model, tokenizer, sourceIds)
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
                            "حافظهٔ گوشی برای اجرای مدل ${model.shortTitle} کافی نیست. مدل سبک‌تر Marian یا ML Kit را امتحان کنید."
                        )
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "translate failed for $sourceLang (${model.id})", t)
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

    private fun runInference(
        dir: File,
        model: OnnxTranslationModel,
        tokenizer: BpeTokenizer,
        sourceIds: LongArray
    ): String {
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        // Hidden states are copied out of the encoder session so only one model is in RAM at a time.
        val hiddenBuffer = encodeSource(env, options, dir, sourceIds)
        val seqLen = sourceIds.size.toLong()

        val decoderInput = ArrayList<Long>()
        decoderInput.addAll(tokenizer.decoderStartIds())
        val maxNew = minOf(MAX_NEW_TOKENS, sourceIds.size * 3 + 10)
        val encoderMask = LongArray(sourceIds.size) { 1L }
        val outputIds = ArrayList<Int>()

        val decoderSession = env.createSession(File(dir, "decoder.onnx").absolutePath, options)
        try {
            val hidden = OnnxTensor.createTensor(env, hiddenBuffer, longArrayOf(1, seqLen, model.hiddenSize))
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
                            val offset = (current.size - 1) * model.vocabSize
                            var bestId = -1
                            var bestScore = Float.NEGATIVE_INFINITY
                            for (i in 0 until model.vocabSize) {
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
                    if (nextId == model.eosId || nextId == model.padId) break
                    if (nextId != model.unkId) outputIds.add(next)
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

    private fun tokenizer(model: OnnxTranslationModel, dir: File): BpeTokenizer {
        val file = File(dir, model.tokenizerFile)
        val cached = cachedTokenizer
        if (cached != null && cachedTokenizerPath == file.absolutePath) return cached
        val loaded = BpeTokenizer.load(file, model)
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

    /**
     * BPE tokenizer for HuggingFace tokenizer.json files that use the SentencePiece
     * metaspace (▁) convention. Works for the M2M100, Marian and NLLB tokenizers:
     * merges can be written either as "a b" strings or as ["a", "b"] pairs.
     */
    private class BpeTokenizer(
        private val vocab: HashMap<String, Int>,
        private val id2tok: Array<String?>,
        private val mergeRanks: HashMap<String, Int>,
        private val model: OnnxTranslationModel
    ) {
        private val eosId = model.eosId.toInt()
        private val padId = model.padId.toInt()
        private val unkId = model.unkId.toInt()
        private val langTokenRegex = Regex("^[a-z]{3}_[A-Z][a-z]{3}$")

        fun encode(text: String, sourceLang: String): LongArray {
            val normalized = normalize(text)
            val ids = ArrayList<Int>()
            val sourceToken = model.sourceLangTokens[sourceLang]
            if (sourceToken != null) {
                vocab[sourceToken]?.let { ids.add(it) }
            }
            var count = 0
            if (normalized.isNotEmpty()) {
                for (word in normalized.split(' ')) {
                    if (word.isEmpty()) continue
                    val pieces = bpe("\u2581$word")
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

        /** Decoder input starts with the model start token and then the target language token. */
        fun decoderStartIds(): List<Long> {
            val start = ArrayList<Long>()
            start.add(model.decoderStartTokenId)
            val targetToken = model.targetLangToken
            if (targetToken != null) {
                vocab[targetToken]?.let { start.add(it.toLong()) }
            }
            return start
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
                if (id == eosId || id == padId) break
                val token = id2tok.getOrNull(id) ?: continue
                if (token.startsWith("__") && token.endsWith("__")) continue
                if (token.length > 2 && token.startsWith("<") && token.endsWith(">")) continue
                if (langTokenRegex.matches(token)) continue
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
            fun load(file: File, model: OnnxTranslationModel): BpeTokenizer {
                if (!file.isFile) throw IOException("فایل توکنایزر ONNX پیدا نشد.")
                val text = file.readText()
                val n = text.length
                val modelIdx = text.indexOf("\"model\"").let { if (it < 0) 0 else it }

                val vocabKey = text.indexOf("\"vocab\"", modelIdx)
                if (vocabKey < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست (vocab پیدا نشد).")
                var i = text.indexOf('{', vocabKey)
                if (i < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست.")
                i++
                val vocab = HashMap<String, Int>(300_000)
                var maxId = 0
                while (i < n) {
                    while (i < n && (text[i].isWhitespace() || text[i] == ',')) i++
                    if (i >= n || text[i] == '}') break
                    if (text[i] != '"') {
                        i++
                        continue
                    }
                    val (key, afterKey) = readJsonString(text, i, n)
                    i = afterKey
                    while (i < n && text[i] != ':') i++
                    i++
                    while (i < n && text[i].isWhitespace()) i++
                    var value = 0
                    while (i < n && text[i].isDigit()) {
                        value = value * 10 + (text[i] - '0')
                        i++
                    }
                    vocab[key] = value
                    if (value > maxId) maxId = value
                }

                val id2tok = arrayOfNulls<String>(maxId + 1)
                for ((k, v) in vocab) {
                    if (v in 0..maxId && id2tok[v] == null) id2tok[v] = k
                }

                val mergeRanks = HashMap<String, Int>(600_000)
                val mergesKey = text.indexOf("\"merges\"", modelIdx)
                if (mergesKey < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست (merges پیدا نشد).")
                i = text.indexOf('[', mergesKey)
                if (i < 0) throw IOException("ساختار فایل توکنایزر ONNX معتبر نیست.")
                i++
                var rank = 0
                while (i < n) {
                    while (i < n && (text[i].isWhitespace() || text[i] == ',')) i++
                    if (i >= n || text[i] == ']') break
                    if (text[i] == '"') {
                        val (merge, next) = readJsonString(text, i, n)
                        i = next
                        val sp = merge.indexOf(' ')
                        if (sp > 0 && sp < merge.length - 1) {
                            registerMerge(mergeRanks, vocab, merge.substring(0, sp), merge.substring(sp + 1), rank++)
                        }
                    } else if (text[i] == '[') {
                        i++
                        while (i < n && text[i].isWhitespace()) i++
                        if (i >= n || text[i] != '"') {
                            while (i < n && text[i] != ']') i++
                            i++
                            continue
                        }
                        val (a, afterA) = readJsonString(text, i, n)
                        i = afterA
                        while (i < n && (text[i].isWhitespace() || text[i] == ',')) i++
                        if (i >= n || text[i] != '"') {
                            while (i < n && text[i] != ']') i++
                            i++
                            continue
                        }
                        val (b, afterB) = readJsonString(text, i, n)
                        i = afterB
                        while (i < n && text[i] != ']') i++
                        if (i < n) i++
                        if (a.isNotEmpty() && b.isNotEmpty()) {
                            registerMerge(mergeRanks, vocab, a, b, rank++)
                        }
                    } else {
                        i++
                    }
                }
                return BpeTokenizer(vocab, id2tok, mergeRanks, model)
            }

            private fun registerMerge(
                mergeRanks: HashMap<String, Int>,
                vocab: HashMap<String, Int>,
                a: String,
                b: String,
                rank: Int
            ) {
                if (!vocab.containsKey(a + b)) return
                val key = a + '\u0001' + b
                if (!mergeRanks.containsKey(key)) mergeRanks[key] = rank
            }

            private fun readJsonString(text: String, start: Int, n: Int): Pair<String, Int> {
                val sb = StringBuilder()
                var i = start + 1
                while (i < n && text[i] != '"') {
                    val c = text[i]
                    if (c == '\\' && i + 1 < n) {
                        i++
                        val e = text[i]
                        when (e) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                val code = if (i + 4 < n) {
                                    text.substring(i + 1, i + 5).toIntOrNull(16)
                                } else null
                                sb.append(code?.toChar() ?: 'u')
                                if (code != null) i += 4
                            }
                            else -> sb.append(e)
                        }
                    } else {
                        sb.append(c)
                    }
                    i++
                }
                return sb.toString() to (i + 1)
            }
        }
    }
}
