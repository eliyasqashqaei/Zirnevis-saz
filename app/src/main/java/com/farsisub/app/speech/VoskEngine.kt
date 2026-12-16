package com.farsisub.app.speech

import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/** One finalized speech segment with audio-time bounds in milliseconds. */
data class SpeechSegment(
    val text: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Streaming wrapper around Vosk's offline recognizer.
 * Audio is fed in chunks; partial results arrive while the speaker is still talking.
 * Callbacks run on the calling (capture/decoder) thread, so callers must marshal to the main
 * thread if they touch UI.
 */
class VoskEngine(
    private val modelDir: File,
    private val onPartial: (String) -> Unit,
    private val onFinal: (SpeechSegment) -> Unit
) : SpeechEngine {
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var lastPartial: String = ""
    private var lastFinalAt: Long = System.currentTimeMillis()
    private var totalSamples: Long = 0L
    private var lastFinalEndMs: Long = 0L
    private var lastEmittedNormalized: String = ""
    private var lastEmittedAt: Long = 0L

    @Throws(Exception::class)
    override fun load() {
        val loadedModel = Model(modelDir.absolutePath)
        try {
            val loadedRecognizer = Recognizer(loadedModel, SAMPLE_RATE)
            // Word timings give more accurate SRT cues for video files.
            runCatching { loadedRecognizer.setWords(true) }
            model = loadedModel
            recognizer = loadedRecognizer
            lastFinalAt = System.currentTimeMillis()
        } catch (t: Throwable) {
            runCatching { loadedModel.close() }
            throw t
        }
    }

    @Synchronized
    override fun accept(samples: ShortArray, count: Int) {
        val rec = recognizer ?: return
        if (count <= 0) return
        val now = System.currentTimeMillis()
        totalSamples += count
        val endpoint = rec.acceptWaveForm(samples, count)
        if (endpoint) {
            emitJson(rec.result, now)
            return
        }

        val partial = extract(rec.partialResult, "partial").trim()
        if (partial.isNotBlank() && partial != lastPartial) {
            lastPartial = partial
            onPartial(partial)
        }

        // Continuous speech (for example a YouTube monologue) may not contain a pause for a
        // long time. Commit a segment after a few seconds so the live subtitle keeps moving
        // and the video subtitle does not become one huge cue.
        if (partial.isNotBlank() && now - lastFinalAt >= FORCE_FINAL_MS) {
            val wordCount = partial.count { it == ' ' } + 1
            if (wordCount >= 4) {
                emitJson(rec.finalResult, now)
            }
        }
    }

    @Synchronized
    override fun flush() {
        val rec = recognizer ?: return
        emitJson(rec.finalResult, System.currentTimeMillis())
    }

    @Synchronized
    override fun close() {
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { model?.close() }
        model = null
    }

    private fun emitJson(json: String, now: Long) {
        val text = extract(json, "text").trim().replace(Regex("\\s+"), " ")
        lastPartial = ""
        lastFinalAt = now
        if (text.isBlank()) return

        val normalized = text.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        // Vosk can repeat the same final right after an endpoint or forced final.
        if (normalized.isNotEmpty() && normalized == lastEmittedNormalized &&
            now - lastEmittedAt < DUPLICATE_WINDOW_MS
        ) {
            return
        }

        val audioEndMs = totalSamples * 1000L / SAMPLE_RATE.toLong()
        val wordBounds = parseWordBounds(json)
        var startMs = lastFinalEndMs
        var endMs = audioEndMs
        if (wordBounds != null) {
            val wordStart = wordBounds.first
            val wordEnd = wordBounds.second
            if (wordStart >= lastFinalEndMs - 250 && wordStart <= audioEndMs) {
                startMs = maxOf(lastFinalEndMs, wordStart)
            }
            if (wordEnd >= startMs && wordEnd <= audioEndMs + 750) {
                endMs = minOf(audioEndMs, maxOf(startMs + 300, wordEnd + 200))
            }
        }
        if (endMs <= startMs) endMs = startMs + 500
        lastFinalEndMs = endMs
        lastEmittedNormalized = normalized
        lastEmittedAt = now
        onFinal(SpeechSegment(text, startMs, endMs))
    }

    /** Returns (firstWordStartMs, lastWordEndMs) from Vosk's word list, if present. */
    private fun parseWordBounds(json: String): Pair<Long, Long>? {
        return try {
            val words = JSONObject(json).optJSONArray("result") ?: return null
            if (words.length() == 0) return null
            var firstStart = Double.MAX_VALUE
            var lastEnd = -1.0
            for (i in 0 until words.length()) {
                val word = words.optJSONObject(i) ?: continue
                if (!word.has("start") || !word.has("end")) continue
                val start = word.optDouble("start", Double.NaN)
                val end = word.optDouble("end", Double.NaN)
                if (start.isNaN() || end.isNaN()) continue
                if (start < firstStart) firstStart = start
                if (end > lastEnd) lastEnd = end
            }
            if (firstStart == Double.MAX_VALUE || lastEnd < 0.0) null
            else Pair((firstStart * 1000.0).toLong(), (lastEnd * 1000.0).toLong())
        } catch (t: Throwable) {
            null
        }
    }

    private fun extract(json: String, key: String): String = try {
        JSONObject(json).optString(key, "")
    } catch (t: Throwable) {
        ""
    }

    companion object {
        const val SAMPLE_RATE = 16000f
        private const val FORCE_FINAL_MS = 5500L
        private const val DUPLICATE_WINDOW_MS = 4000L
    }
}
