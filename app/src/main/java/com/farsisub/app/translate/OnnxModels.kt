package com.farsisub.app.translate

/** One remote file of an ONNX translation model. */
data class OnnxModelFile(val urlPath: String, val name: String, val bytes: Long)

/**
 * Metadata for one offline ONNX translation model (source languages -> Persian).
 * All models use the same encoder/decoder graph layout, so one runtime handles them.
 */
data class OnnxTranslationModel(
    val id: String,
    val shortTitle: String,
    val title: String,
    val description: String,
    val sizeLabel: String,
    val licenseNote: String,
    val folderName: String,
    val baseUrl: String,
    val files: List<OnnxModelFile>,
    val tokenizerFile: String,
    val sourceLangTokens: Map<String, String?>,
    val targetLangToken: String?,
    val decoderStartTokenId: Long,
    val eosId: Long,
    val padId: Long,
    val unkId: Long,
    val vocabSize: Int,
    val hiddenSize: Long,
    val languages: List<String>
) {
    val totalBytes: Long get() = files.sumOf { it.bytes }

    fun supports(languageCode: String): Boolean = languages.contains(languageCode)

    /** Human page of the model (for manual download or copying the link). */
    fun pageUrl(): String = baseUrl.substringBefore("/resolve/")
}

object OnnxModels {
    private const val M2M_BASE = "https://huggingface.co/Xenova/m2m100_418M/resolve/main/"
    private const val MARIAN_BASE = "https://huggingface.co/omid1989ahmadi/marian-en-fa/resolve/main/onnx-int8/"

    val m2m100 = OnnxTranslationModel(
        id = "onnx-m2m100",
        shortTitle = "M2M100 418M",
        title = "ONNX — M2M100 418M (چندزبانه ← فارسی)",
        description = "مدل ترجمهٔ عصبی M2M100 روی گوشی. انگلیسی، آلمانی، فرانسوی، اسپانیایی، ایتالیایی، پرتغالی، روسی، عربی، چینی، ترکی، ژاپنی و کره‌ای را به فارسی ترجمه می‌کند. " +
            "حجم حدود ۶۳۵ مگابایت؛ پس از دانلود کاملاً آفلاین کار می‌کند. برای دانلود به Wi-Fi و فضای خالی کافی نیاز دارید.",
        sizeLabel = "حدود ۶۳۵ مگابایت",
        licenseNote = "MIT",
        folderName = "onnx-m2m100",
        baseUrl = M2M_BASE,
        files = listOf(
            OnnxModelFile("onnx/encoder_model_quantized.onnx", "encoder.onnx", 287_856_370L),
            OnnxModelFile("onnx/decoder_model_quantized.onnx", "decoder.onnx", 339_181_945L),
            OnnxModelFile("tokenizer.json", "tokenizer.json", 7_988_527L)
        ),
        tokenizerFile = "tokenizer.json",
        sourceLangTokens = mapOf(
            "en" to "__en__",
            "de" to "__de__",
            "fr" to "__fr__",
            "es" to "__es__",
            "it" to "__it__",
            "pt" to "__pt__",
            "ru" to "__ru__",
            "ar" to "__ar__",
            "zh" to "__zh__",
            "tr" to "__tr__",
            "ja" to "__ja__",
            "ko" to "__ko__"
        ),
        targetLangToken = "__fa__",
        decoderStartTokenId = 2L,
        eosId = 2L,
        padId = 1L,
        unkId = 3L,
        vocabSize = 128112,
        hiddenSize = 1024L,
        languages = listOf("en", "de", "fr", "es", "it", "pt", "ru", "ar", "zh", "tr", "ja", "ko")
    )

    val marianEnFa = OnnxTranslationModel(
        id = "onnx-marian-en-fa",
        shortTitle = "Marian (انگلیسی ← فارسی)",
        title = "ONNX — Marian انگلیسی ← فارسی (سبک و سریع)",
        description = "مدل کوچک Marian (حدود ۶۰ میلیون پارامتر) که مخصوص گفت‌وگو و زیرنویس انگلیسی به فارسی آموزش دیده است. " +
            "حجم دانلود فقط حدود ۸۲ مگابایت و روی گوشی‌های معمولی سریع است. فقط انگلیسی را ترجمه می‌کند؛ برای زبان‌های دیگر M2M100 را انتخاب کنید.",
        sizeLabel = "حدود ۸۲ مگابایت",
        licenseNote = "MIT",
        folderName = "onnx-marian-en-fa",
        baseUrl = MARIAN_BASE,
        files = listOf(
            OnnxModelFile("encoder_model_quantized.onnx", "encoder.onnx", 35_626_929L),
            OnnxModelFile("decoder_model_quantized.onnx", "decoder.onnx", 42_330_508L),
            OnnxModelFile("tokenizer_source.json", "tokenizer.json", 4_293_790L)
        ),
        tokenizerFile = "tokenizer.json",
        sourceLangTokens = mapOf("en" to null),
        targetLangToken = null,
        decoderStartTokenId = 0L,
        eosId = 2L,
        padId = 0L,
        unkId = 1L,
        vocabSize = 32000,
        hiddenSize = 512L,
        languages = listOf("en")
    )

    val all: List<OnnxTranslationModel> = listOf(m2m100, marianEnFa)

    val defaultId: String get() = m2m100.id

    fun byIdOrNull(id: String?): OnnxTranslationModel? = all.firstOrNull { it.id == id }

    fun byId(id: String?): OnnxTranslationModel = byIdOrNull(id) ?: m2m100
}
