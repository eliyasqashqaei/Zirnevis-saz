package com.farsisub.app.speech

/** A source language that can be used in live, microphone and video modes. */
data class SpeechLanguage(
    val code: String,
    val persianName: String,
    val englishName: String
)

enum class SpeechEngineType(val title: String) {
    VOSK("Vosk"),
    SHERPA("Sherpa-ONNX (Zipformer)")
}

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
    val modelType: String? = null
) {
    val isBundled: Boolean get() = assetName != null

    /** Direct download address shown to the user and opened by ADM or a browser. */
    val downloadUrl: String?
        get() = url ?: if (assetName != null) "https://alphacephei.com/vosk/models/" + "vosk-model-small-en-us-0.15.zip" else null

    /** File name expected in the shared import folder. */
    val archiveFileName: String
        get() = archiveName ?: url?.substringAfterLast('/')
        ?: "vosk-model-small-en-us-0.15.zip"
}

object SpeechModels {
    const val DEFAULT_ID = "en-small"
    private const val VOSK_BASE_URL = "https://alphacephei.com/vosk/models/"
    private const val SHERPA_BASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"

    val languages: List<SpeechLanguage> = listOf(
        SpeechLanguage("en", "انگلیسی", "English"),
        SpeechLanguage("de", "آلمانی", "German"),
        SpeechLanguage("es", "اسپانیایی", "Spanish"),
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
        )
    )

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
