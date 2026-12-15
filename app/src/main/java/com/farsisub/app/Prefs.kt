package com.farsisub.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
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

    var livePartialTranslation: Boolean
        get() = sp.getBoolean(KEY_LIVE_PARTIAL, true)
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

    var offlineModelDownloaded: Boolean
        get() = sp.getBoolean(KEY_OFFLINE_MODEL_DOWNLOADED, false)
        set(value) = sp.edit().putBoolean(KEY_OFFLINE_MODEL_DOWNLOADED, value).apply()

    fun resetSubtitleSettings() {
        sp.edit()
            .putInt(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE)
            .putInt(KEY_TEXT_COLOR, Color.WHITE)
            .putInt(KEY_BG_ALPHA, DEFAULT_BG_ALPHA)
            .putInt(KEY_BG_COLOR, Color.BLACK)
            .putBoolean(KEY_SHOW_ENGLISH, true)
            .putBoolean(KEY_LIVE_PARTIAL, true)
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
        const val CLOSE_STOP_SERVICE = "service"
        const val CLOSE_WINDOW = "window"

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
        private const val KEY_LIVE_PARTIAL = "live_partial_translation"
        private const val KEY_WINDOW_WIDTH = "window_width_dp"
        private const val KEY_WINDOW_HEIGHT = "window_height_dp"
        private const val KEY_WINDOW_X = "window_x"
        private const val KEY_WINDOW_Y = "window_y"
        private const val KEY_CLOSE_BEHAVIOR = "close_behavior"
        private const val KEY_TRANSLATION_MODE = "translation_mode"
        private const val KEY_OFFLINE_MODEL_DOWNLOADED = "offline_model_downloaded"
        private const val MODE_OFFLINE = "offline"
        private const val MODE_ONLINE = "online"
    }
}
