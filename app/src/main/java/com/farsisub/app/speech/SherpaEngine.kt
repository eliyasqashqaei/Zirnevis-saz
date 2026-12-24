package com.farsisub.app.speech

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * Streaming wrapper around sherpa-onnx Zipformer transducer models.
 * Audio is 16 kHz mono 16-bit PCM. Partials arrive while the speaker is still talking.
 */
class SherpaEngine(
    private val modelDir: File,
    private val onPartial: (String) -> Unit,
    private val onFinal: (SpeechSegment) -> Unit,
    private val modelType: String = "zipformer2",
    private val featureDim: Int = 80,
    /** Per-stream language for multilingual NeMo models (for example "en" or "ja"). */
    private val streamLanguage: String? = null
) : SpeechEngine {

    private var recognizer: OnlineRecognizer? = null
    private var stream: OnlineStream? = null
    private var lastPartial: String = ""
    private var lastFinalAt: Long = System.currentTimeMillis()
    private var totalSamples: Long = 0L
    private var lastFinalEndMs: Long = 0L
    private var lastEmittedNormalized: String = ""
    private var lastEmittedAt: Long = 0L

    /** Finds encoder.onnx (or encoder-epoch-....onnx from Sherpa release archives). */
    private fun findOnnx(prefix: String): File? =
        modelDir.listFiles()
            ?.filter {
                it.isFile && it.name.startsWith(prefix, ignoreCase = true) &&
                    it.name.endsWith(".onnx", ignoreCase = true)
            }
            // Prefer int8 quantized files (flat archives contain only one encoder file).
            ?.sortedWith(compareBy({ if (it.name.contains("int8", ignoreCase = true)) 0 else 1 }, { it.name }))
            ?.firstOrNull()

    @Throws(Exception::class)
    override fun load() {
        val encoder = findOnnx("encoder")
        val decoder = findOnnx("decoder")
        val joiner = findOnnx("joiner")
        val tokens = File(modelDir, "tokens.txt")
        if (encoder == null || decoder == null || joiner == null || !tokens.exists()) {
            throw IllegalStateException(
                "فایل‌های مدل Sherpa کامل نیستند (encoder*.onnx، decoder*.onnx، joiner*.onnx و tokens.txt لازم است)."
            )
        }
        val transducer = OnlineTransducerModelConfig(
            encoder = encoder.absolutePath,
            decoder = decoder.absolutePath,
            joiner = joiner.absolutePath
        )
        val modelConfig = OnlineModelConfig(
            transducer = transducer,
            tokens = tokens.absolutePath,
            numThreads = 2,
            debug = false,
            provider = "cpu",
            modelType = modelType
        )
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE.toInt(), featureDim = featureDim),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search",
            enableEndpoint = true
        )
        val loaded = OnlineRecognizer(assetManager = null, config = config)
        recognizer = loaded
        val createdStream = loaded.createStream()
        val language = streamLanguage
        if (!language.isNullOrBlank()) {
            // Nemotron 3.5 accepts the language per stream; "auto" is used when empty.
            runCatching { createdStream.setOption("language", language) }
        }
        stream = createdStream
        lastFinalAt = System.currentTimeMillis()
    }

    @Synchronized
    override fun accept(samples: ShortArray, count: Int) {
        val rec = recognizer ?: return
        val s = stream ?: return
        if (count <= 0) return
        val now = System.currentTimeMillis()
        totalSamples += count
        val floats = FloatArray(count) { samples[it] / 32768.0f }
        s.acceptWaveform(floats, SAMPLE_RATE.toInt())
        while (rec.isReady(s)) {
            rec.decode(s)
        }
        val text = rec.getResult(s).text.trim()
        if (text.isNotBlank() && text != lastPartial) {
            lastPartial = text
            onPartial(text)
        }
        val endpoint = rec.isEndpoint(s)
        val wordCount = if (text.isBlank()) 0 else text.count { it == ' ' } + 1
        if (endpoint || (text.isNotBlank() && now - lastFinalAt >= FORCE_FINAL_MS && wordCount >= 4)) {
            if (text.isNotBlank()) emitFinal(text, now)
            rec.reset(s)
            lastPartial = ""
            lastFinalAt = now
        }
    }

    @Synchronized
    override fun flush() {
        val rec = recognizer ?: return
        val s = stream ?: return
        val text = rec.getResult(s).text.trim()
        if (text.isNotBlank()) emitFinal(text, System.currentTimeMillis())
        runCatching { rec.reset(s) }
        lastPartial = ""
    }

    @Synchronized
    override fun close() {
        runCatching { stream?.release() }
        stream = null
        runCatching { recognizer?.release() }
        recognizer = null
    }

    private fun emitFinal(textRaw: String, now: Long) {
        val text = textRaw.trim().replace(Regex("\\s+"), " ")
        if (text.isBlank()) return
        val normalized = text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (normalized.isNotEmpty() && normalized == lastEmittedNormalized &&
            now - lastEmittedAt < DUPLICATE_WINDOW_MS
        ) {
            return
        }
        val audioEndMs = totalSamples * 1000L / SAMPLE_RATE.toLong()
        var startMs = lastFinalEndMs
        var endMs = audioEndMs
        if (endMs <= startMs) endMs = startMs + 500
        lastFinalEndMs = endMs
        lastEmittedNormalized = normalized
        lastEmittedAt = now
        onFinal(SpeechSegment(text, startMs, endMs))
    }

    companion object {
        const val SAMPLE_RATE = 16000f
        private const val FORCE_FINAL_MS = 5500L
        private const val DUPLICATE_WINDOW_MS = 4000L
    }
}
