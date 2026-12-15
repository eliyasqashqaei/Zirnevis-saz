package com.farsisub.app.audio

/** Converts captured PCM (mono/stereo, various sample rates) to 16 kHz mono PCM16 for Vosk. */
object PcmConverter {
    const val TARGET_RATE = 16000

    fun toMono16k(input: ShortArray, count: Int, channels: Int, sourceRate: Int): ShortArray {
        if (count <= 0) return ShortArray(0)
        val ch = channels.coerceAtLeast(1)
        val frames = count / ch
        if (frames <= 0) return ShortArray(0)

        val mono = IntArray(frames)
        if (ch == 2) {
            for (i in 0 until frames) {
                mono[i] = (input[2 * i].toInt() + input[2 * i + 1].toInt()) / 2
            }
        } else {
            for (i in 0 until frames) {
                mono[i] = input[i].toInt()
            }
        }

        if (sourceRate == TARGET_RATE) {
            return ShortArray(frames) { mono[it].coerceIn(-32768, 32767).toShort() }
        }

        // 48 kHz -> 16 kHz is an exact 3:1 ratio: box-filter three samples per output.
        if (sourceRate == 48000) {
            val outCount = frames / 3
            val out = ShortArray(outCount)
            for (i in 0 until outCount) {
                val sum = mono[3 * i] + mono[3 * i + 1] + mono[3 * i + 2]
                out[i] = (sum / 3).coerceIn(-32768, 32767).toShort()
            }
            return out
        }

        // Generic linear-interpolation resampler (for example 44.1 kHz -> 16 kHz).
        val outCount = ((frames.toDouble() * TARGET_RATE) / sourceRate.toDouble()).toInt()
        if (outCount <= 0) return ShortArray(0)
        val out = ShortArray(outCount)
        val step = sourceRate.toDouble() / TARGET_RATE.toDouble()
        for (i in 0 until outCount) {
            val pos = i * step
            val i0 = pos.toInt().coerceAtMost(frames - 1)
            val i1 = (i0 + 1).coerceAtMost(frames - 1)
            val frac = pos - i0
            val value = mono[i0] * (1.0 - frac) + mono[i1] * frac
            out[i] = value.toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}
