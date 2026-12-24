package com.farsisub.app.speech

/** A source language that can be used in live, microphone and video modes. */
data class SpeechLanguage(
    val code: String,
    val persianName: String,
    val englishName: String
)

enum class SpeechEngineType(val title: String) {
    VOSK("Vosk"),
    SHERPA("Sherpa-ONNX (Zipformer)"),
    ONLINE("آنلاین (Gemini Transcribe)")
}

/**
 * One remote file of a multi-file model (for example a Hugging Face repository).
 * [name] is the file name inside the model folder after download.
 */
data class RemoteFile(val url: String, val name: String, val bytes: Long)

/** Metadata for one offline speech-recognition model. */
data class SpeechModel(
    val id: String,
    val languageCode: String,
    val title: String,
    val description: String,
    val sizeLabel: String,
    val url: String?,
    val assetName: String? = null,
    val engine: SpeechEngineType = SpeechEngineType.VOSK,
    val archiveName: String? = null,
    val modelType: String? = null,
    /** Files downloaded one by one (used by Hugging Face models)

    Empty for archive models. */
    val files: List<RemoteFile> = emptyList(),
    /** Model web page shown to the user when there is no single archive link. */
    val pageUrl: String? = null,
    /** Extra folder/file name hints used when the user places a folder in the main folder. */
    val matchHints: List<String> = emptyList(),
    /** Number of audio features expected by the model (Zipformer 80, Nemotron 128). */
    val featureDim: Int = 80,
    /** Several language entries can share the same folder on disk (multilingual models). */
    val sharedStorageId: String? = null
) {
    val isBundled: Boolean get() = assetName != null
    val isOnline: Boolean get() = engine == SpeechEngineType.ONLINE

    /** Direct download address shown to the user and opened by ADM or a browser. */
    val downloadUrl: String?
        get() = if (isOnline) null else url ?: pageUrl
            ?: if (assetName != null) "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip" else null

    /** File name expected in the shared import folder. */
    val archiveFileName: String
        get() = archiveName ?: url?.substringAfterLast('/')
            ?: pageUrl?.trimEnd('/')?.substringAfterLast('/')
            ?: if (assetName != null) "vosk-model-small-en-us-0.15.zip" else "$id.zip"
}

object SpeechModels {
    const val DEFAULT_ID = "en-small"
    private const val VOSK_BASE_URL = "https://alphacephei.com/vosk/models/"
    private const val SHERPA_BASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
    private const val NEMOTRON_ARCHIVE =
        "sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11.tar.bz2"
    private val MULTILINGUAL_CODES = listOf("en", "de", "fr", "es", "it", "pt", "ru", "ar", "zh", "tr", "ja", "ko")

    val languages: List<SpeechLanguage> = listOf(
        SpeechLanguage("en", "انگلیسی", "English"),
        SpeechLanguage("de", "آلمانی", "German"),
        SpeechLanguage("fr", "فرانسوی", "French"),
        SpeechLanguage("es", "اسپانیایی", "Spanish"),
        SpeechLanguage("it", "ایتالیایی", "Italian"),
        SpeechLanguage("pt", "پرتغالی", "Portuguese"),
        SpeechLanguage("ru", "روسی", "Russian"),
        SpeechLanguage("ar", "عربی", "Arabic"),
        SpeechLanguage("zh", "چینی", "Chinese"),
        SpeechLanguage("tr", "ترکی", "Turkish"),
        SpeechLanguage("ja", "ژاپنی", "Japanese"),
        SpeechLanguage("ko", "کره‌ای", "Korean")
    )

    val all: List<SpeechModel> = listOf(
        SpeechModel(
            id = "en-small",
            languageCode = "en",
            title = "انگلیسی — Vosk مدل کوچک (vosk-model-small-en-us-0.15)",
            description = "مدل سبک و سریع برای گوشی‌های معمولی. همین مدل داخل APK است و به اینترنت نیاز ندارد.",
            sizeLabel = "حدود ۴۰ مگابایت (داخل APK)",
            url = null,
            assetName = "vosk-model-en.zip",
            archiveName = "vosk-model-small-en-us-0.15.zip"
        ),
        SpeechModel(
            id = "sherpa-en-kroko",
            languageCode = "en",
            title = "انگلیسی — Sherpa-ONNX Zipformer Kroko (دقت بالا)",
            description = "موتور جدید و قوی‌تر از Vosk با علائم و حروف بزرگ/کوچک. برای گوشی‌های ۶۴ بیتی (arm64) مناسب است. پس از دانلود کاملاً آفلاین کار می‌کند.",
            sizeLabel = "حدود ۵۵ مگابایت",
            url = SHERPA_BASE_URL + "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06.tar.bz2",
            engine = SpeechEngineType.SHERPA,
            archiveName = "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06.tar.bz2",
            modelType = "zipformer2"
        ),
        SpeechModel(
            id = "en-large",
            languageCode = "en",
            title = "انگلیسی — Vosk مدل بزرگ (vosk-model-en-us-0.22)",
            description = "دقت بالاتر برای گفتار سریع و لهجه‌دار. برای گوشی‌های قوی‌تر با رم و فضای کافی مناسب است.",
            sizeLabel = "حدود ۱٫۸ گیگابایت",
            url = VOSK_BASE_URL + "vosk-model-en-us-0.22.zip"
        ),
        SpeechModel(
            id = "de-small",
            languageCode = "de",
            title = "آلمانی — Vosk مدل کوچک (vosk-model-small-de-0.15)",
            description = "تشخیص گفتار آلمانی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۵ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-de-0.15.zip"
        ),
        SpeechModel(
            id = "sherpa-de-kroko",
            languageCode = "de",
            title = "آلمانی — Sherpa-ONNX Zipformer Kroko (دقت بالا)",
            description = "موتور جدید و قوی‌تر از Vosk برای گفتار آلمانی با علائم نگارشی. مناسب گوشی‌های ۶۴ بیتی (arm64).",
            sizeLabel = "حدود ۵۵ مگابایت",
            url = SHERPA_BASE_URL + "sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06.tar.bz2",
            engine = SpeechEngineType.SHERPA,
            archiveName = "sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06.tar.bz2",
            modelType = "zipformer2"
        ),
        SpeechModel(
            id = "de-large",
            languageCode = "de",
            title = "آلمانی — Vosk مدل بزرگ (vosk-model-de-0.21)",
            description = "دقت بالاتر برای گفتار آلمانی؛ نیازمند رم و فضای بیشتر.",
            sizeLabel = "حدود ۱٫۹ گیگابایت",
            url = VOSK_BASE_URL + "vosk-model-de-0.21.zip"
        ),
        SpeechModel(
            id = "es-small",
            languageCode = "es",
            title = "اسپانیایی — Vosk مدل کوچک (vosk-model-small-es-0.42)",
            description = "تشخیص گفتار اسپانیایی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۳۹ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-es-0.42.zip"
        ),
        SpeechModel(
            id = "sherpa-es-kroko",
            languageCode = "es",
            title = "اسپانیایی — Sherpa-ONNX Zipformer Kroko (دقت بالا)",
            description = "موتور جدید و قوی‌تر از Vosk برای گفتار اسپانیایی. مناسب گوشی‌های ۶۴ بیتی (arm64).",
            sizeLabel = "حدود ۱۲۰ مگابایت",
            url = SHERPA_BASE_URL + "sherpa-onnx-streaming-zipformer-es-kroko-2025-08-06.tar.bz2",
            engine = SpeechEngineType.SHERPA,
            archiveName = "sherpa-onnx-streaming-zipformer-es-kroko-2025-08-06.tar.bz2",
            modelType = "zipformer2"
        ),
        SpeechModel(
            id = "es-large",
            languageCode = "es",
            title = "اسپانیایی — Vosk مدل بزرگ (vosk-model-es-0.42)",
            description = "دقت بالاتر برای گفتار اسپانیایی؛ نیازمند رم و فضای بیشتر.",
            sizeLabel = "حدود ۱٫۴ گیگابایت",
            url = VOSK_BASE_URL + "vosk-model-es-0.42.zip"
        ),
        SpeechModel(
            id = "tr-small",
            languageCode = "tr",
            title = "ترکی — Vosk مدل کوچک (vosk-model-small-tr-0.3)",
            description = "تشخیص گفتار ترکی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۳۵ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-tr-0.3.zip"
        ),
        SpeechModel(
            id = "ja-small",
            languageCode = "ja",
            title = "ژاپنی — Vosk مدل کوچک (vosk-model-small-ja-0.22)",
            description = "تشخیص گفتار ژاپنی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۸ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-ja-0.22.zip"
        ),
        SpeechModel(
            id = "ja-large",
            languageCode = "ja",
            title = "ژاپنی — Vosk مدل بزرگ (vosk-model-ja-0.22)",
            description = "دقت بالاتر برای گفتار ژاپنی؛ نیازمند رم و فضای بیشتر.",
            sizeLabel = "حدود ۱ گیگابایت",
            url = VOSK_BASE_URL + "vosk-model-ja-0.22.zip"
        ),
        SpeechModel(
            id = "ko-small",
            languageCode = "ko",
            title = "کره‌ای — Vosk مدل کوچک (vosk-model-small-ko-0.22)",
            description = "تشخیص گفتار کره‌ای برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۸۲ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-ko-0.22.zip"
        ),
        SpeechModel(
            id = "fr-small",
            languageCode = "fr",
            title = "فرانسوی — Vosk مدل کوچک (vosk-model-small-fr-0.22)",
            description = "تشخیص گفتار فرانسوی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۲ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-fr-0.22.zip"
        ),
        SpeechModel(
            id = "sherpa-fr-kroko",
            languageCode = "fr",
            title = "فرانسوی — Sherpa-ONNX Zipformer Kroko (دقت بالا)",
            description = "مدل Kroko برای گفتار فرانسوی، قوی‌تر از Vosk و مناسب گوشی‌های ۶۴ بیتی (arm64). پس از دانلود کاملاً آفلاین کار می‌کند.",
            sizeLabel = "حدود ۵۷ مگابایت",
            url = SHERPA_BASE_URL + "sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06.tar.bz2",
            engine = SpeechEngineType.SHERPA,
            archiveName = "sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06.tar.bz2",
            modelType = "zipformer2"
        ),
        SpeechModel(
            id = "it-small",
            languageCode = "it",
            title = "ایتالیایی — Vosk مدل کوچک (vosk-model-small-it-0.22)",
            description = "تشخیص گفتار ایتالیایی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۹ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-it-0.22.zip"
        ),
        SpeechModel(
            id = "pt-small",
            languageCode = "pt",
            title = "پرتغالی — Vosk مدل کوچک (vosk-model-small-pt-0.3)",
            description = "تشخیص گفتار پرتغالی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۳۲ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-pt-0.3.zip"
        ),
        SpeechModel(
            id = "ru-small",
            languageCode = "ru",
            title = "روسی — Vosk مدل کوچک (vosk-model-small-ru-0.22)",
            description = "تشخیص گفتار روسی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۶ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-ru-0.22.zip"
        ),
        SpeechModel(
            id = "sherpa-ru-small",
            languageCode = "ru",
            title = "روسی — Sherpa-ONNX Zipformer کوچک (سریع و سبک)",
            description = "مدل streaming Zipformer برای گفتار روسی با حجم کم و سرعت بالا. مناسب گوشی‌های ۶۴ بیتی (arm64).",
            sizeLabel = "حدود ۲۴ مگابایت",
            url = SHERPA_BASE_URL + "sherpa-onnx-streaming-zipformer-small-ru-vosk-int8-2025-08-16.tar.bz2",
            engine = SpeechEngineType.SHERPA,
            archiveName = "sherpa-onnx-streaming-zipformer-small-ru-vosk-int8-2025-08-16.tar.bz2",
            modelType = "zipformer2"
        ),
        SpeechModel(
            id = "ar-large",
            languageCode = "ar",
            title = "عربی — Vosk مدل MGB2 (vosk-model-ar-mgb2-0.4)",
            description = "مدل عربی Vosk با دقت خوب. حجم بیشتر است؛ برای دانلود به Wi-Fi و فضای خالی کافی نیاز دارد.",
            sizeLabel = "حدود ۳۳۳ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-ar-mgb2-0.4.zip"
        ),
        SpeechModel(
            id = "zh-small",
            languageCode = "zh",
            title = "چینی — Vosk مدل کوچک (vosk-model-small-cn-0.22)",
            description = "تشخیص گفتار چینی ماندارین برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۴ مگابایت",
            url = VOSK_BASE_URL + "vosk-model-small-cn-0.22.zip"
        ),
        SpeechModel(
            id = "sherpa-zh",
            languageCode = "zh",
            title = "چینی — Sherpa-ONNX Zipformer (دقت بالا)",
            description = "مدل streaming Zipformer چینی ماندارین با دقت بالا. مناسب گوشی‌های ۶۴ بیتی (arm64).",
            sizeLabel = "حدود ۱۳۳ مگابایت",
            url = SHERPA_BASE_URL + "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2",
            engine = SpeechEngineType.SHERPA,
            archiveName = "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2",
            modelType = "zipformer2"
        )
    ) + MULTILINGUAL_CODES.map { nemotronModel(it) } + MULTILINGUAL_CODES.map { onlineModel(it) }

    /** Nemotron 3.5 Streaming is one multilingual model shared by all language entries. */
    private fun nemotronModel(code: String): SpeechModel {
        val persian = language(code).persianName
        val zhNote = if (code == "zh") {
            " چینی در دستهٔ پوشش گسترده است و دقتش از زبان‌های اصلی کمتر است."
        } else ""
        return SpeechModel(
            id = "nemotron-3.5-$code",
            languageCode = code,
            title = "$persian — Nemotron 3.5 Streaming 0.6B (چندزبانه)",
            description = "مدل قوی NVIDIA Nemotron 3.5 برای ۱۹ زبان؛ یک بار دانلود برای همهٔ زبان‌ها مشترک است. " +
                "زبان گفتار خودکار تشخیص داده می‌شود و برای ترجمه، زبان همین کارت به کار می‌رود.$zhNote",
            sizeLabel = "حدود ۴۵۳ مگابایت (مشترک بین زبان‌ها)",
            url = SHERPA_BASE_URL + NEMOTRON_ARCHIVE,
            engine = SpeechEngineType.SHERPA,
            archiveName = NEMOTRON_ARCHIVE,
            // Empty modelType lets sherpa-onnx auto-detect the NeMo transducer.
            modelType = "",
            featureDim = 128,
            sharedStorageId = "nemotron-3.5-multilingual",
            matchHints = listOf("nemotron-3.5-asr-streaming", "nemotron-3.5")
        )
    }

    /** Online Gemini speech-to-text. Needs internet (VPN in some regions) and a Gemini API key. */
    private fun onlineModel(code: String): SpeechModel {
        val persian = language(code).persianName
        return SpeechModel(
            id = "gemini-online-$code",
            languageCode = code,
            title = "$persian — آنلاین Gemini Transcribe (۹۳ زبان)",
            description = "تشخیص گفتار آنلاین با مدل gemini-3.5-transcribe گوگل. به اینترنت (در ایران احتمالاً VPN) " +
                "و کلید رایگان Gemini در بخش «موتور» نیاز دارد. صدا هر چند ثانیه به Google فرستاده می‌شود و متن " +
                "برمی‌گردد؛ خروجی نیمه‌کاره ندارد. زبان گفتار خودکار تشخیص داده می‌شود و ترجمه با زبان همین کارت انجام می‌شود.",
            sizeLabel = "بدون دانلود (آنلاین)",
            url = null,
            engine = SpeechEngineType.ONLINE,
            // Empty asset marks the row as "no download needed" for the models screen.
            assetName = ""
        )
    }

    fun byId(id: String?): SpeechModel =
        all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_ID }

    fun forLanguage(code: String): List<SpeechModel> =
        all.filter { it.languageCode == code }

    fun defaultForLanguage(code: String): SpeechModel? =
        forLanguage(code).firstOrNull { it.id == DEFAULT_ID }
            ?: forLanguage(code).firstOrNull { it.id.endsWith("-small") && it.engine == SpeechEngineType.VOSK }
            ?: forLanguage(code).firstOrNull()

    fun language(code: String): SpeechLanguage =
        languages.firstOrNull { it.code == code }
            ?: SpeechLanguage(code, code, code)

    fun persianName(code: String): String = language(code).persianName

    fun englishName(code: String): String = language(code).englishName
}
