package com.farsisub.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.translate.OfflineTranslationEngine
import com.farsisub.app.translate.OnlineProvider
import com.farsisub.app.translate.OnnxModels
import com.farsisub.app.translate.TranslationMode

/** All user settings live in one private SharedPreferences file. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    var textSizeSp: Int
        get() = sp.getInt(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)
        set(value) = sp.edit().putInt(KEY_TEXT_SIZE, value.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)).apply()

    var textColor: Int
        get() = sp.getInt(KEY_TEXT_COLOR, Color.WHITE)
        set(value) = sp.edit().putInt(KEY_TEXT_COLOR, value).apply()

    var bgAlpha: Int
        get() = sp.getInt(KEY_BG_ALPHA, DEFAULT_BG_ALPHA).coerceIn(0, 100)
        set(value) = sp.edit().putInt(KEY_BG_ALPHA, value.coerceIn(0, 100)).apply()

    var bgColor: Int
        get() = sp.getInt(KEY_BG_COLOR, Color.BLACK)
        set(value) = sp.edit().putInt(KEY_BG_COLOR, value).apply()

    var showEnglish: Boolean
        get() = sp.getBoolean(KEY_SHOW_ENGLISH, true)
        set(value) = sp.edit().putBoolean(KEY_SHOW_ENGLISH, value).apply()

    /** In-app dark skin. Default is dark because the app is designed for subtitles at night. */
    var darkTheme: Boolean
        get() = sp.getBoolean(KEY_DARK_THEME, true)
        set(value) = sp.edit().putBoolean(KEY_DARK_THEME, value).apply()

    /**
     * Experimental: translate partial (unfinished) text. Off by default because it adds
     * latency/traffic; finalized sentences are always translated from a FIFO queue.
     */
    var livePartialTranslation: Boolean
        get() = sp.getBoolean(KEY_LIVE_PARTIAL, false)
        set(value) = sp.edit().putBoolean(KEY_LIVE_PARTIAL, value).apply()

    var windowWidthDp: Int
        get() = sp.getInt(KEY_WINDOW_WIDTH, DEFAULT_WINDOW_WIDTH_DP).coerceIn(MIN_WINDOW_WIDTH_DP, MAX_WINDOW_WIDTH_DP)
        set(value) = sp.edit().putInt(KEY_WINDOW_WIDTH, value.coerceIn(MIN_WINDOW_WIDTH_DP, MAX_WINDOW_WIDTH_DP)).apply()

    var windowHeightDp: Int
        get() = sp.getInt(KEY_WINDOW_HEIGHT, DEFAULT_WINDOW_HEIGHT_DP).coerceIn(MIN_WINDOW_HEIGHT_DP, MAX_WINDOW_HEIGHT_DP)
        set(value) = sp.edit().putInt(KEY_WINDOW_HEIGHT, value.coerceIn(MIN_WINDOW_HEIGHT_DP, MAX_WINDOW_HEIGHT_DP)).apply()

    /** -1 means "not positioned yet". */
    var windowX: Int
        get() = sp.getInt(KEY_WINDOW_X, -1)
        set(value) = sp.edit().putInt(KEY_WINDOW_X, value).apply()

    var windowY: Int
        get() = sp.getInt(KEY_WINDOW_Y, -1)
        set(value) = sp.edit().putInt(KEY_WINDOW_Y, value).apply()

    var closeBehavior: String
        get() = sp.getString(KEY_CLOSE_BEHAVIOR, CLOSE_STOP_SERVICE) ?: CLOSE_STOP_SERVICE
        set(value) = sp.edit().putString(KEY_CLOSE_BEHAVIOR, value).apply()

    var translationMode: TranslationMode
        get() = if (sp.getString(KEY_TRANSLATION_MODE, MODE_OFFLINE) == MODE_ONLINE) {
            TranslationMode.ONLINE
        } else {
            TranslationMode.OFFLINE
        }
        set(value) = sp.edit().putString(
            KEY_TRANSLATION_MODE,
            if (value == TranslationMode.ONLINE) MODE_ONLINE else MODE_OFFLINE
        ).apply()

    /** Selected online translation provider (only used when translationMode is ONLINE). */
    var onlineProvider: OnlineProvider
        get() = OnlineProvider.fromName(sp.getString(KEY_ONLINE_PROVIDER, OnlineProvider.GOOGLE.name))
        set(value) = sp.edit().putString(KEY_ONLINE_PROVIDER, value.name).apply()

    /** Optional user-supplied Gemini API key. No key is bundled with the app. */
    var geminiApiKey: String
        get() = sp.getString(KEY_GEMINI_API_KEY, "") ?: ""
        set(value) = sp.edit().putString(KEY_GEMINI_API_KEY, value.trim()).apply()

    /** Gemini model id; can be changed by the user if Google renames models. */
    var geminiModel: String
        get() = sp.getString(KEY_GEMINI_MODEL, DEFAULT_GEMINI_MODEL) ?: DEFAULT_GEMINI_MODEL
        set(value) = sp.edit().putString(KEY_GEMINI_MODEL, value.trim().ifBlank { DEFAULT_GEMINI_MODEL }).apply()

    /** Full endpoint URL of a LibreTranslate-compatible server, for example https://host/translate. */
    var libreTranslateUrl: String
        get() = sp.getString(KEY_LIBRE_URL, "") ?: ""
        set(value) = sp.edit().putString(KEY_LIBRE_URL, value.trim()).apply()

    var libreTranslateApiKey: String
        get() = sp.getString(KEY_LIBRE_API_KEY, "") ?: ""
        set(value) = sp.edit().putString(KEY_LIBRE_API_KEY, value.trim()).apply()

    /**
     * Selected offline translation model id: "mlkit" or an id from OnnxModels.
     * Only one translation model is selected at any time.
     */
    var selectedTranslationModelId: String
        get() {
            val saved = sp.getString(KEY_SELECTED_TRANSLATION_MODEL, null)
            if (saved == null) {
                // Migrate installs of older versions that stored only ML Kit / ONNX.
                val legacy = sp.getString(KEY_OFFLINE_ENGINE, OfflineTranslationEngine.MLKIT.name)
                return if (legacy == OfflineTranslationEngine.ONNX.name) OnnxModels.defaultId else MODEL_MLKIT
            }
            if (saved == MODEL_MLKIT) return MODEL_MLKIT
            return if (OnnxModels.byIdOrNull(saved) != null) saved else MODEL_MLKIT
        }
        set(value) {
            val clean = if (value == MODEL_MLKIT) MODEL_MLKIT
            else (OnnxModels.byIdOrNull(value)?.id ?: MODEL_MLKIT)
            sp.edit()
                .putString(KEY_SELECTED_TRANSLATION_MODEL, clean)
                .putString(
                    KEY_OFFLINE_ENGINE,
                    if (clean == MODEL_MLKIT) OfflineTranslationEngine.MLKIT.name else OfflineTranslationEngine.ONNX.name
                )
                .apply()
        }

    /** Which ML Kit language row is shown as selected in the models screen. */
    var selectedMlkitLanguage: String
        get() {
            val saved = sp.getString(KEY_SELECTED_MLKIT_LANG, "en") ?: "en"
            return if (SpeechModels.languages.any { it.code == saved }) saved else "en"
        }
        set(value) = sp.edit().putString(KEY_SELECTED_MLKIT_LANG, value).apply()

    /** Selected offline translation engine, derived from the selected model. */
    var offlineTranslationEngine: OfflineTranslationEngine
        get() = if (selectedTranslationModelId == MODEL_MLKIT) {
            OfflineTranslationEngine.MLKIT
        } else {
            OfflineTranslationEngine.ONNX
        }
        set(value) {
            if (value == OfflineTranslationEngine.MLKIT) {
                selectedTranslationModelId = MODEL_MLKIT
            } else if (selectedTranslationModelId == MODEL_MLKIT) {
                selectedTranslationModelId = OnnxModels.defaultId
            }
        }

    /** The selected ONNX translation model (falls back to the default one). */
    val selectedOnnxModelId: String
        get() = if (selectedTranslationModelId == MODEL_MLKIT) OnnxModels.defaultId else selectedTranslationModelId

    /** True when the selected offline translation model supports this source language. */
    fun isSelectedModelForLanguage(languageCode: String): Boolean {
        if (selectedTranslationModelId == MODEL_MLKIT) return true
        return OnnxModels.byId(selectedTranslationModelId).supports(languageCode)
    }

    /** Short name of the selected offline translation model, for UI summaries. */
    val selectedTranslationTitle: String
        get() = if (selectedTranslationModelId == MODEL_MLKIT) "ML Kit"
        else OnnxModels.byId(selectedTranslationModelId).shortTitle

    /** True after the given ONNX translation model finished downloading. */
    fun isOnnxModelDownloaded(id: String): Boolean {
        if (id in sp.getStringSet(KEY_ONNX_READY_MODELS, emptySet()).orEmpty()) return true
        return id == OnnxModels.defaultId && sp.getBoolean(KEY_ONNX_DOWNLOADED, false)
    }

    fun setOnnxModelDownloaded(id: String, ready: Boolean) {
        val set = HashSet(sp.getStringSet(KEY_ONNX_READY_MODELS, emptySet()).orEmpty())
        if (ready) set.add(id) else set.remove(id)
        val editor = sp.edit().putStringSet(KEY_ONNX_READY_MODELS, set)
        if (id == OnnxModels.defaultId) {
            if (ready) editor.putBoolean(KEY_ONNX_DOWNLOADED, true) else editor.remove(KEY_ONNX_DOWNLOADED)
        }
        editor.apply()
    }

    /** Backwards-compatible flag for the shared M2M100 ONNX model. */
    var onnxModelDownloaded: Boolean
        get() = isOnnxModelDownloaded(OnnxModels.defaultId)
        set(value) = setOnnxModelDownloaded(OnnxModels.defaultId, value)

    /** Direct folder path for a speech model placed by the user (outside private storage). */
    fun speechModelPath(modelId: String): String? =
        sp.getString(KEY_SPEECH_MODEL_PATH_PREFIX + modelId, null)

    fun setSpeechModelPath(modelId: String, path: String?) {
        val key = KEY_SPEECH_MODEL_PATH_PREFIX + modelId
        val editor = sp.edit()
        if (path.isNullOrBlank()) editor.remove(key) else editor.putString(key, path)
        editor.apply()
    }

    /** Currently selected speech model id (see SpeechModels). */
    var speechModelId: String
        get() {
            val saved = sp.getString(KEY_SPEECH_MODEL, SpeechModels.DEFAULT_ID) ?: SpeechModels.DEFAULT_ID
            return if (SpeechModels.all.any { it.id == saved }) saved else SpeechModels.DEFAULT_ID
        }
        set(value) = sp.edit().putString(KEY_SPEECH_MODEL, value).apply()

    /** Source language derived from the currently selected speech model. */
    val speechLanguage: String
        get() = SpeechModels.byId(speechModelId).languageCode

    /** Language chosen for video subtitle processing. */
    var videoLanguage: String
        get() {
            val saved = sp.getString(KEY_VIDEO_LANGUAGE, "en") ?: "en"
            return if (SpeechModels.languages.any { it.code == saved }) saved else "en"
        }
        set(value) = sp.edit().putString(KEY_VIDEO_LANGUAGE, value).apply()

    var offlineModelDownloaded: Boolean
        get() = sp.getBoolean(KEY_OFFLINE_MODEL_DOWNLOADED, false) ||
            isTranslationModelDownloaded("en")
        set(value) {
            if (value) markTranslationModelDownloaded("en")
            else sp.edit().putBoolean(KEY_OFFLINE_MODEL_DOWNLOADED, false).apply()
        }

    fun isMlkitModelDownloaded(languageCode: String): Boolean {
        val saved = sp.getStringSet(KEY_TRANSLATION_MODELS, emptySet()) ?: emptySet()
        if (languageCode in saved) return true
        return languageCode == "en" && sp.getBoolean(KEY_OFFLINE_MODEL_DOWNLOADED, false)
    }

    /** True when the offline model needed by the selected offline engine is ready. */
    fun isTranslationModelDownloaded(languageCode: String): Boolean {
        val id = selectedTranslationModelId
        if (id == MODEL_MLKIT) return isMlkitModelDownloaded(languageCode)
        val model = OnnxModels.byIdOrNull(id) ?: return false
        return model.supports(languageCode) && isOnnxModelDownloaded(model.id)
    }

    fun markTranslationModelDownloaded(languageCode: String) {
        val saved = HashSet(sp.getStringSet(KEY_TRANSLATION_MODELS, emptySet()) ?: emptySet())
        saved.add(languageCode)
        val editor = sp.edit().putStringSet(KEY_TRANSLATION_MODELS, saved)
        if (languageCode == "en") editor.putBoolean(KEY_OFFLINE_MODEL_DOWNLOADED, true)
        editor.apply()
    }

    fun clearTranslationModelDownloaded(languageCode: String) {
        val saved = HashSet(sp.getStringSet(KEY_TRANSLATION_MODELS, emptySet()) ?: emptySet())
        saved.remove(languageCode)
        val editor = sp.edit().putStringSet(KEY_TRANSLATION_MODELS, saved)
        if (languageCode == "en") editor.putBoolean(KEY_OFFLINE_MODEL_DOWNLOADED, false)
        editor.apply()
    }

    fun resetSubtitleSettings() {
        sp.edit()
            .putInt(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE)
            .putInt(KEY_TEXT_COLOR, Color.WHITE)
            .putInt(KEY_BG_ALPHA, DEFAULT_BG_ALPHA)
            .putInt(KEY_BG_COLOR, Color.BLACK)
            .putBoolean(KEY_SHOW_ENGLISH, true)
            .putBoolean(KEY_LIVE_PARTIAL, false)
            .putInt(KEY_WINDOW_WIDTH, DEFAULT_WINDOW_WIDTH_DP)
            .putInt(KEY_WINDOW_HEIGHT, DEFAULT_WINDOW_HEIGHT_DP)
            .putInt(KEY_WINDOW_X, -1)
            .putInt(KEY_WINDOW_Y, -1)
            .putString(KEY_CLOSE_BEHAVIOR, CLOSE_STOP_SERVICE)
            .apply()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val MODEL_MLKIT = "mlkit"
        const val CLOSE_STOP_SERVICE = "service"
        const val CLOSE_WINDOW = "window"
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"

        const val MIN_TEXT_SIZE = 14
        const val MAX_TEXT_SIZE = 40
        const val DEFAULT_TEXT_SIZE = 22
        const val DEFAULT_BG_ALPHA = 78
        const val DEFAULT_WINDOW_WIDTH_DP = 340
        const val DEFAULT_WINDOW_HEIGHT_DP = 140
        const val MIN_WINDOW_WIDTH_DP = 180
        const val MAX_WINDOW_WIDTH_DP = 1200
        const val MIN_WINDOW_HEIGHT_DP = 84
        const val MAX_WINDOW_HEIGHT_DP = 800

        private const val FILE_NAME = "farsisub_settings"
        private const val KEY_TEXT_SIZE = "text_size_sp"
        private const val KEY_TEXT_COLOR = "text_color"
        private const val KEY_BG_ALPHA = "bg_alpha"
        private const val KEY_BG_COLOR = "bg_color"
        private const val KEY_SHOW_ENGLISH = "show_english"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_OFFLINE_ENGINE = "offline_translation_engine"
        private const val KEY_SELECTED_TRANSLATION_MODEL = "selected_translation_model"
        private const val KEY_SELECTED_MLKIT_LANG = "selected_mlkit_language"
        private const val KEY_ONNX_READY_MODELS = "onnx_ready_models"
        private const val KEY_ONNX_DOWNLOADED = "onnx_model_downloaded"
        private const val KEY_SPEECH_MODEL_PATH_PREFIX = "speech_model_path_"
        private const val KEY_LIVE_PARTIAL = "live_partial_translation"
        private const val KEY_WINDOW_WIDTH = "window_width_dp"
        private const val KEY_WINDOW_HEIGHT = "window_height_dp"
        private const val KEY_WINDOW_X = "window_x"
        private const val KEY_WINDOW_Y = "window_y"
        private const val KEY_CLOSE_BEHAVIOR = "close_behavior"
        private const val KEY_TRANSLATION_MODE = "translation_mode"
        private const val KEY_OFFLINE_MODEL_DOWNLOADED = "offline_model_downloaded"
        private const val KEY_ONLINE_PROVIDER = "online_provider"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_LIBRE_URL = "libre_translate_url"
        private const val KEY_LIBRE_API_KEY = "libre_translate_api_key"
        private const val KEY_SPEECH_MODEL = "speech_model_id"
        private const val KEY_VIDEO_LANGUAGE = "video_language"
        private const val KEY_TRANSLATION_MODELS = "translation_models_downloaded"
        private const val MODE_OFFLINE = "offline"
        private const val MODE_ONLINE = "online"
    }
}
