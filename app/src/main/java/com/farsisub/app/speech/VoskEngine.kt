package com.farsisub.app.speech

import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/**
 * Streaming wrapper around Vosk's offline recognizer.
 * Audio is fed in ~100 ms chunks; partial results arrive while the speaker is still talking.
 * Callbacks run on the capture thread, so callers must marshal to the main thread.
 */
class VoskEngine(
    private val modelDir: File,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit
) {
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var lastPartial: String = ""
    private var lastFinalAt: Long = System.currentTimeMillis()

    @Throws(Exception::class)
    fun load() {
        val loadedModel = Model(modelDir.absolutePath)
        try {
            val loadedRecognizer = Recognizer(loadedModel, SAMPLE_RATE)
            model = loadedModel
            recognizer = loadedRecognizer
            lastFinalAt = System.currentTimeMillis()
        } catch (t: Throwable) {
            runCatching { loadedModel.close() }
            throw t
        }
    }

    @Synchronized
    fun accept(samples: ShortArray, count: Int) {
        val rec = recognizer ?: return
        if (count <= 0) return
        val now = System.currentTimeMillis()
        val endpoint = rec.acceptWaveForm(samples, count)
        if (endpoint) {
            val text = extract(rec.result, "text")
            lastPartial = ""
            lastFinalAt = now
            if (text.isNotBlank()) onFinal(text.trim())
            return
        }

        val partial = extract(rec.partialResult, "partial").trim()
        if (partial.isNotBlank() && partial != lastPartial) {
            lastPartial = partial
            onPartial(partial)
        }

        // Continuous speech (for example a YouTube monologue) may not contain a pause for a
        // long time. Commit a segment after a few seconds so the live subtitle keeps moving.
        if (partial.isNotBlank() && now - lastFinalAt >= FORCE_FINAL_MS) {
            val wordCount = partial.count { it == ' ' } + 1
            if (wordCount >= 4) {
                val forced = extract(rec.finalResult, "text").trim()
                lastPartial = ""
                lastFinalAt = now
                if (forced.isNotBlank()) onFinal(forced)
            }
        }
    }

    @Synchronized
    fun flush() {
        val rec = recognizer ?: return
        val text = extract(rec.finalResult, "text").trim()
        lastPartial = ""
        if (text.isNotBlank()) onFinal(text)
    }

    @Synchronized
    fun close() {
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { model?.close() }
        model = null
    }

    private fun extract(json: String, key: String): String = try {
        JSONObject(json).optString(key, "")
    } catch (t: Throwable) {
        ""
    }

    companion object {
        const val SAMPLE_RATE = 16000f
        private const val FORCE_FINAL_MS = 6000L
    }
}
