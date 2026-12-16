package com.farsisub.app.speech

/** A source language that can be used in live, microphone and video modes. */
data class SpeechLanguage(
    val code: String,
    val persianName: String,
    val englishName: String
)

/** Metadata for one Vosk speech-recognition model. */
data class SpeechModel(
    val id: String,
    val languageCode: String,
    val title: String,
    val description: String,
    val sizeLabel: String,
    val url: String?,
    val assetName: String? = null
) {
    val isBundled: Boolean get() = assetName != null
}

object SpeechModels {
    const val DEFAULT_ID = "en-small"

    val languages: List<SpeechLanguage> = listOf(
        SpeechLanguage("en", "انگلیسی", "English"),
        SpeechLanguage("de", "آلمانی", "German"),
        SpeechLanguage("es", "اسپانیایی", "Spanish"),
        SpeechLanguage("tr", "ترکی", "Turkish"),
        SpeechLanguage("ja", "ژاپنی", "Japanese"),
        SpeechLanguage("ko", "کره‌ای", "Korean")
    )

    private const val BASE_URL = "https://alphacephei.com/vosk/models/"

    val all: List<SpeechModel> = listOf(
        SpeechModel(
            id = "en-small",
                languageCode = "en",
            title = "انگلیسی — مدل کوچک (vosk-model-small-en-us-0.15)",
            description = "مدل سبک و سریع برای گوشی‌های معمولی. همین مدل داخل APK است و به اینترنت نیاز ندارد.",
            sizeLabel = "حدود ۴۰ مگابایت (داخل APK)",
            url = null,
            assetName = "vosk-model-en.zip"
        ),
        SpeechModel(
            id = "en-large",
            languageCode = "en",
            title = "انگلیسی — مدل بزرگ (vosk-model-en-us-0.22)",
            description = "دقت بسیار بالاتر برای گفتار سریع و لهجه‌دار. برای گوشی‌های قوی‌تر با رم و فضای کافی مناسب است.",
            sizeLabel = "حدود ۱٫۸ گیگابایت",
            url = BASE_URL + "vosk-model-en-us-0.22.zip"
        ),
        SpeechModel(
            id = "de-small",
            languageCode = "de",
            title = "آلمانی — مدل کوچک (vosk-model-small-de-0.15)",
            description = "تشخیص گفتار آلمانی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۵ مگابایت",
            url = BASE_URL + "vosk-model-small-de-0.15.zip"
        ),
        SpeechModel(
            id = "de-large",
            languageCode = "de",
            title = "آلمانی — مدل بزرگ (vosk-model-de-0.21)",
            description = "دقت بالاتر برای گفتار آلمانی؛ نیازمند رم و فضای بیشتر.",
            sizeLabel = "حدود ۱٫۹ گیگابایت",
            url = BASE_URL + "vosk-model-de-0.21.zip"
        ),
        SpeechModel(
            id = "es-small",
            languageCode = "es",
            title = "اسپانیایی — مدل کوچک (vosk-model-small-es-0.42)",
            description = "تشخیص گفتار اسپانیایی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۳۹ مگابایت",
            url = BASE_URL + "vosk-model-small-es-0.42.zip"
        ),
        SpeechModel(
            id = "es-large",
            languageCode = "es",
            title = "اسپانیایی — مدل بزرگ (vosk-model-es-0.42)",
            description = "دقت بالاتر برای گفتار اسپانیایی؛ نیازمند رم و فضای بیشتر.",
            sizeLabel = "حدود ۱٫۴ گیگابایت",
            url = BASE_URL + "vosk-model-es-0.42.zip"
        ),
        SpeechModel(
            id = "tr-small",
            languageCode = "tr",
            title = "ترکی — مدل کوچک (vosk-model-small-tr-0.3)",
            description = "تشخیص گفتار ترکی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۳۵ مگابایت",
            url = BASE_URL + "vosk-model-small-tr-0.3.zip"
        ),
        SpeechModel(
            id = "ja-small",
            languageCode = "ja",
            title = "ژاپنی — مدل کوچک (vosk-model-small-ja-0.22)",
            description = "تشخیص گفتار ژاپنی برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۴۸ مگابایت",
            url = BASE_URL + "vosk-model-small-ja-0.22.zip"
        ),
        SpeechModel(
            id = "ja-large",
            languageCode = "ja",
            title = "ژاپنی — مدل بزرگ (vosk-model-ja-0.22)",
            description = "دقت بالاتر برای گفتار ژاپنی؛ نیازمند رم و فضای بیشتر.",
            sizeLabel = "حدود ۱ گیگابایت",
            url = BASE_URL + "vosk-model-ja-0.22.zip"
        ),
        SpeechModel(
            id = "ko-small",
            languageCode = "ko",
            title = "کره‌ای — مدل کوچک (vosk-model-small-ko-0.22)",
            description = "تشخیص گفتار کره‌ای برای گوشی‌های معمولی.",
            sizeLabel = "حدود ۸۲ مگابایت",
            url = BASE_URL + "vosk-model-small-ko-0.22.zip"
        )
    )

    fun byId(id: String?): SpeechModel =
        all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_ID }

    fun forLanguage(code: String): List<SpeechModel> =
        all.filter { it.languageCode == code }

    fun defaultForLanguage(code: String): SpeechModel? =
        forLanguage(code).firstOrNull { it.id == DEFAULT_ID }
            ?: forLanguage(code).firstOrNull { it.id.endsWith("-small") }
            ?: forLanguage(code).firstOrNull()

    fun language(code: String): SpeechLanguage =
        languages.firstOrNull { it.code == code }
            ?: SpeechLanguage(code, code, code)

    fun persianName(code: String): String = language(code).persianName

    fun englishName(code: String): String = language(code).englishName
}
