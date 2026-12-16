package com.farsisub.app.speech

/**
 * Common streaming interface for offline speech engines.
 * Implementations receive 16 kHz mono 16-bit PCM chunks and report partial and final text.
 */
interface SpeechEngine {
    fun load()
    fun accept(samples: ShortArray, count: Int)
    fun flush()
    fun close()
}
