package com.farsisub.app.audio

/**
 * A blocking, pull-based 16 kHz mono PCM16 audio source.
 * read() is called from a dedicated capture thread.
 */
interface PcmAudioSource {
    @Throws(Exception::class)
    fun start()

    /** Returns up to ~100 ms of 16 kHz mono PCM16 samples, or an empty array when stopped. */
    @Throws(Exception::class)
    fun read(): ShortArray

    /** Requests the blocking read() to return. Does not free native resources. */
    fun stop()

    /** Frees the underlying recorder. Called after the capture thread has finished. */
    fun release()
}
