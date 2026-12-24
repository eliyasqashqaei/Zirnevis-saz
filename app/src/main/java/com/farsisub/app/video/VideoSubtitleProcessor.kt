package com.farsisub.app.video

import android.content.Context
import android.net.Uri
import com.farsisub.app.Prefs
import com.farsisub.app.speech.GeminiEngine
import com.farsisub.app.speech.SherpaEngine
import com.farsisub.app.speech.SpeechEngine
import com.farsisub.app.speech.SpeechEngineType
import com.farsisub.app.speech.SpeechModel
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModelMissingException
import com.farsisub.app.speech.SpeechSegment
import com.farsisub.app.speech.VoskEngine
import com.farsisub.app.translate.TranslationManager
import com.farsisub.app.translate.TranslationMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

data class VideoProcessResult(
    val cues: List<SubtitleCue>,
    val srtContent: String,
    val saved: SavedSubtitle
)

/**
 * Runs the complete offline video subtitle pipeline:
 * decode audio -> speech recognition with timings -> translation -> SRT file in Downloads.
 */
class VideoSubtitleProcessor(private val context: Context) {

    suspend fun process(
        uri: Uri,
        videoName: String,
        languageCode: String,
        speechModel: SpeechModel,
        onStage: (VideoStage, Int, String) -> Unit
    ): VideoProcessResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val prefs = Prefs(appContext)
        val onlineSpeech = speechModel.engine == SpeechEngineType.ONLINE
        val modelDir = if (onlineSpeech) appContext.filesDir else SpeechModelManager.modelDir(appContext, speechModel)
        if (!onlineSpeech && !SpeechModelManager.isInstalled(appContext, speechModel)) {
            throw SpeechModelMissingException(speechModel)
        }

        onStage(
            VideoStage.PREPARING,
            0,
            if (onlineSpeech) "در حال آماده‌سازی تشخیص گفتار آنلاین Gemini…"
            else "در حال بارگذاری مدل صوتی ${speechModel.title}…"
        )
        val segments = Collections.synchronizedList(ArrayList<SpeechSegment>())
        val decodeProgress = AtomicInteger(0)
        val onPartial: (String) -> Unit = { partial ->
            onStage(
                VideoStage.TRANSCRIBING,
                decodeProgress.get(),
                "در حال تشخیص گفتار: ${partial.takeLast(70)}"
            )
        }
        val onFinal: (SpeechSegment) -> Unit = { segment -> segments.add(segment) }
        // Video subtitles must use the same engine as the selected speech model.
        val engine: SpeechEngine = when (speechModel.engine) {
            SpeechEngineType.ONLINE -> GeminiEngine(
                apiKey = prefs.geminiApiKey,
                languageCode = speechModel.languageCode,
                onPartial = onPartial,
                onFinal = onFinal
            )
            SpeechEngineType.SHERPA -> SherpaEngine(
                modelDir = modelDir,
                onPartial = onPartial,
                onFinal = onFinal,
                modelType = speechModel.modelType ?: "zipformer2",
                featureDim = speechModel.featureDim,
                streamLanguage = if (speechModel.modelType == "") speechModel.languageCode else null
            )
            SpeechEngineType.VOSK -> VoskEngine(
                modelDir = modelDir,
                onPartial = onPartial,
                onFinal = onFinal
            )
        }
        try {
            engine.load()
            currentCoroutineContext().ensureActive()
            onStage(VideoStage.TRANSCRIBING, 0, "در حال استخراج صدا و تشخیص گفتار ویدیو…")
            VideoAudioDecoder.decode(
                context = appContext,
                uri = uri,
                onProgress = { percent ->
                    decodeProgress.set(percent)
                    onStage(
                        VideoStage.TRANSCRIBING,
                        percent,
                        "در حال تشخیص گفتار ویدیو… $percent٪"
                    )
                },
                onPcm = { chunk -> engine.accept(chunk, chunk.size) }
            )
            engine.flush()
            currentCoroutineContext().ensureActive()
        } finally {
            runCatching { engine.close() }
        }

        val rawSegments = segments.toList().filter { it.text.isNotBlank() }
        if (rawSegments.isEmpty()) {
            throw IOException(
                "در این ویدیو گفتار قابل تشخیصی پیدا نشد. زبان ویدیو، صدا و کدک آن را بررسی کنید."
            )
        }

        val mode = prefs.translationMode
        val provider = prefs.onlineProvider
        val manager = TranslationManager(appContext)
        try {
            if (mode == TranslationMode.OFFLINE && !prefs.isTranslationModelDownloaded(languageCode)) {
                onStage(
                    VideoStage.TRANSLATING,
                    0,
                    "آماده‌سازی مدل ترجمهٔ آفلاین (بار اول ممکن است مدل دانلود شود)…"
                )
            }
            val cues = ArrayList<SubtitleCue>()
            for ((index, segment) in rawSegments.withIndex()) {
                currentCoroutineContext().ensureActive()
                val percent = (index * 100 / rawSegments.size).coerceIn(0, 99)
                onStage(
                    VideoStage.TRANSLATING,
                    percent,
                    "در حال ترجمهٔ جمله ${index + 1} از ${rawSegments.size}…"
                )
                val translated = manager.translate(segment.text, mode, languageCode, provider)
                    .getOrElse { error ->
                        throw IOException(
                            "ترجمهٔ جملهٔ ${index + 1} ناموفق بود: ${error.message ?: "خطای نامشخص"}"
                        )
                    }
                    .trim()
                if (translated.isNotEmpty()) {
                    cues.add(SubtitleCue(segment.startMs, segment.endMs, translated))
                }
            }
            currentCoroutineContext().ensureActive()
            if (cues.isEmpty()) {
                throw IOException("هیچ جمله‌ای برای ساخت زیرنویس ترجمه نشد.")
            }
            onStage(VideoStage.SAVING, 100, "در حال ساخت و ذخیرهٔ فایل SRT فارسی…")
            val srt = SrtFormatter.build(cues)
            val saved = SrtStore.saveToDownloads(appContext, videoName, srt)
            VideoProcessResult(cues, srt, saved)
        } finally {
            manager.close()
        }
    }
}
