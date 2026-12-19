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
    /** Files downloaded one by one (used by Hugging Face models). Empty for archive models. */
    val files: List<RemoteFile> = emptyList(),
    /** Model web page shown to the user when there is no single archive link. */
    val pageUrl: String? = null,
    /** Extra folder/file name hints used when the user places a folder in the main folder. */
    val matchHints: List<String> = emptyList()
) {
    val isBundled: Boolean get() = assetName != null

    /** Direct download address shown to the user and opened by ADM or a browser. */
    val downloadUrl: String?
        get() = url ?: pageUrl
            ?: if (assetName != null) "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip" else null

    /** File name expected in the shared import folder. */
    val archiveFileName: String
        get() = archiveName ?: url?.substringAfterLast('/')
            ?: pageUrl?.trimEnd('/')?.substringAfterLast('/')
            ?: "vosk-model-small-en-us-0.15.zip"
}

object SpeechModels {
    const val DEFAULT_ID = "en-small"
    private const val VOSK_BASE_URL = "https://alphacephei.com/vosk/models/"
    private const val SHERPA_BASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"

    val languages: List<SpeechLanguage> = listOf(
        SpeechLanguage("fa", "فارسی", "Persian"),
        SpeechLanguage("en", "انگلیسی", "English"),
        SpeechLanguage("de", "آلمانی", "German"),
        SpeechLanguage("es", "اسپانیایی", "Spanish"),
        SpeechLanguage("tr", "ترکی", "Turkish"),
        SpeechLanguage("ja", "ژاپنی", "Japanese"),
        SpeechLanguage("ko", "کره‌ای", "Korean")
    )

    val all: List<SpeechModel> = listOf(
        // ---------------------------------------------------------- Persian (Persian -> Persian)
        SpeechModel(
            id = "fa-nava-nano",
            languageCode = "fa",
            title = "فارسی — Nava Nano v1 (Sherpa-ONNX، زنده و سریع)",
            description = "مدل جدید و سبک تشخیص گفتار فارسی (حدود ۷۳ مگابایت) که روی گوشی و بدون اینترنت کار می‌کند. " +
                "برای زیرنویس فارسی ویدئوها یا تبدیل گفتار فارسی به متن مناسب است. زیرنویس این مدل به فارسی است و ترجمه‌ای لازم نیست.",
            sizeLabel = "حدود ۷۳ مگابایت",
            url = null,
            engine = SpeechEngineType.SHERPA,
            archiveName = "nava-nano",
            modelType = "zipformer2",
            files = listOf(
                RemoteFile("https://huggingface.co/Nimruz/Nava-Nano-v1/resolve/main/q8/encoder.int8.onnx", "encoder.onnx", 70_489_381L),
                RemoteFile("https://huggingface.co/Nimruz/Nava-Nano-v1/resolve/main/q8/decoder.int8.onnx", "decoder.onnx", 1_333_331L),
                RemoteFile("https://huggingface.co/Nimruz/Nava-Nano-v1/resolve/main/q8/joiner.int8.onnx", "joiner.onnx", 1_058_251L),
                RemoteFile("https://huggingface.co/Nimruz/Nava-Nano-v1/resolve/main/q8/tokens.txt", "tokens.txt", 29_118L)
            ),
            pageUrl = "https://huggingface.co/Nimruz/Nava-Nano-v1",
            matchHints = listOf("nava-nano", "nava_nano", "navanano")
        ),
        SpeechModel(
            id = "fa-rizeh",
            languageCode = "fa",
            title = "فارسی — Shenava Rizeh v1.6 (Sherpa-ONNX، سبک و دقیق)",
            description = "مدل ۶۰ میلیون پارامتری Zipformer2 مخصوص فارسی با حجم حدود ۶۵ مگابایت. روی گوشی‌های معمولی سریع است و " +
                "برای گفتار روزمره و ویدئوهای فارسی دقت خوبی دارد. زیرنویس این مدل به فارسی است و ترجمه‌ای لازم نیست.",
            sizeLabel = "حدود ۶۵ مگابایت",
            url = null,
            engine = SpeechEngineType.SHERPA,
            archiveName = "shenava-rizeh-streaming",
            modelType = "zipformer2",
            files = listOf(
                RemoteFile("https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.6-sherpa-onnx/resolve/main/streaming/encoder.int8.onnx", "encoder.onnx", 62_559_650L),
                RemoteFile("https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.6-sherpa-onnx/resolve/main/decoder.int8.onnx", "decoder.onnx", 1_349_262L),
                RemoteFile("https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.6-sherpa-onnx/resolve/main/joiner.int8.onnx", "joiner.onnx", 1_074_556L),
                RemoteFile("https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.6-sherpa-onnx/resolve/main/tokens.txt", "tokens.txt", 24_255L)
            ),
            pageUrl = "https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.6-sherpa-onnx",
            matchHints = listOf("shenava-rizeh", "shenava_rizeh", "rizeh", "shenava")
        ),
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
