package com.farsisub.app.video

import java.util.Locale

/** Builds standard UTF-8 SubRip (.srt) files with Persian text. */
object SrtFormatter {

    fun build(rawCues: List<SubtitleCue>): String {
        val cues = rawCues
            .mapNotNull { cue ->
                val text = cue.text.replace(Regex("\\s+"), " ").trim()
                if (text.isEmpty()) null
                else SubtitleCue(cue.startMs.coerceAtLeast(0), cue.endMs, text)
            }
            .sortedBy { it.startMs }
        if (cues.isEmpty()) return ""
        val builder = StringBuilder()
        for (i in cues.indices) {
            val cue = cues[i]
            var start = cue.startMs
            // Keep cues in order and avoid overlaps in the SRT timeline.
            if (i > 0) {
                val previousStart = cues[i - 1].startMs
                if (start < previousStart) start = previousStart
            }
            var end = maxOf(cue.endMs, start + 500L)
            if (i + 1 < cues.size) {
                val nextStart = cues[i + 1].startMs
                if (nextStart > start && end >= nextStart) end = nextStart - 1
            }
            if (end <= start) end = start + 500L
            builder.append(i + 1).append('\n')
            builder.append(formatTime(start)).append(" --> ").append(formatTime(end)).append('\n')
            builder.append(cue.text).append("\n\n")
        }
        return builder.toString()
    }

    fun formatTime(ms: Long): String {
        val value = ms.coerceAtLeast(0)
        val hours = value / 3_600_000L
        val minutes = (value % 3_600_000L) / 60_000L
        val seconds = (value % 60_000L) / 1000L
        val millis = value % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }
}
