package com.farsisub.app.overlay

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.translate.OnlineProvider
import com.farsisub.app.translate.TranslationMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Real Android overlay (TYPE_APPLICATION_OVERLAY) showing live Persian subtitles.
 * Supports dragging, corner resizing, collapse to a bubble, close, opacity, colors and text size.
 */
class OverlayController(
    private val context: Context,
    private val prefs: Prefs,
    private val onCloseClicked: () -> Unit,
    private val onPauseToggle: () -> Unit = {}
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private val subtitleView: View = LayoutInflater.from(context).inflate(R.layout.overlay_subtitle, null)
    private val bubbleView: View = LayoutInflater.from(context).inflate(R.layout.overlay_bubble, null)
    private val closeTargetView: View = LayoutInflater.from(context).inflate(R.layout.overlay_close_target, null)

    private val tvPersian: TextView = subtitleView.findViewById(R.id.tvPersian)
    private val tvEnglish: TextView = subtitleView.findViewById(R.id.tvEnglish)
    private val tvHandle: TextView = subtitleView.findViewById(R.id.tvHandle)
    private val btnSettings: TextView = subtitleView.findViewById(R.id.btnSettings)
    private val btnPause: TextView = subtitleView.findViewById(R.id.btnPause)
    private val btnCollapse: TextView = subtitleView.findViewById(R.id.btnCollapse)
    private val btnClose: TextView = subtitleView.findViewById(R.id.btnClose)
    private val settingsPanel: View = subtitleView.findViewById(R.id.settingsPanel)
    private val tvConnected: TextView = subtitleView.findViewById(R.id.tvConnected)
    private val btnToggleMode: TextView = subtitleView.findViewById(R.id.btnToggleMode)
    private val btnCycleProvider: TextView = subtitleView.findViewById(R.id.btnCycleProvider)
    private val btnCycleSpeech: TextView = subtitleView.findViewById(R.id.btnCycleSpeech)
    private val btnOpenAppSettings: TextView = subtitleView.findViewById(R.id.btnOpenAppSettings)
    private val resizeHandle: TextView = subtitleView.findViewById(R.id.resizeHandle)

    private var subtitleParams: WindowManager.LayoutParams? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var closeTargetParams: WindowManager.LayoutParams? = null
    private var subtitleAttached: Boolean = false
    private var bubbleAttached: Boolean = false
    private var closeTargetAttached: Boolean = false
    private var collapsed: Boolean = false
    private var destroyed: Boolean = false
    private var paused: Boolean = false

    private var lastEnglish: String = ""
    private var lastPersian: String = "…"

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (!destroyed) mainHandler.post { applyAppearance() }
    }

    init {
        prefs.registerListener(prefsListener)
        setupTouchHandlers()
    }

    /** Adds the subtitle window if overlay permission exists. Must run on the main thread. */
    fun show(): Boolean {
        if (destroyed) return false
        collapsed = false
        return attachSubtitle()
    }

    /** Re-adds a window that an OEM removed when the screen was locked or another app opened. */
    fun ensureVisible(): Boolean {
        if (destroyed) return false
        return if (collapsed) {
            if (bubbleAttached) true else (attachBubble() || attachSubtitle())
        } else {
            attachSubtitle()
        }
    }

    fun setSubtitle(english: String, persian: String) {
        lastEnglish = english
        lastPersian = persian
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setSubtitle(english, persian) }
            return
        }
        tvPersian.text = persian.ifBlank { "…" }
        if (english.isBlank()) {
            tvEnglish.text = ""
            tvEnglish.visibility = View.GONE
        } else {
            tvEnglish.text = english
            tvEnglish.visibility = if (prefs.showEnglish) View.VISIBLE else View.GONE
        }
    }

    /** Removes every overlay window but keeps the controller usable for a later show(). */
    fun removeAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { removeAll() }
            return
        }
        removeSubtitle()
        removeBubble()
        removeCloseTarget()
        collapsed = false
    }

    fun destroy() {
        destroyed = true
        runCatching { prefs.unregisterListener(prefsListener) }
        removeAll()
    }

    private fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    private fun attachSubtitle(): Boolean {
        if (destroyed) return false
        if (subtitleAttached) return true
        if (!canDraw()) return false
        removeBubble()

        val screen = screenSize()
        val width = dp(prefs.windowWidthDp).coerceIn(dp(MIN_WIDTH_DP), (screen.width - dp(8)).coerceAtLeast(dp(MIN_WIDTH_DP)))
        val height = dp(prefs.windowHeightDp).coerceIn(dp(MIN_HEIGHT_DP), (screen.height - dp(48)).coerceAtLeast(dp(MIN_HEIGHT_DP)))
        val params = baseParams(width, height)
        val maxX = (screen.width - width).coerceAtLeast(0)
        val maxY = (screen.height - height).coerceAtLeast(0)
        val savedX = prefs.windowX
        val savedY = prefs.windowY
        params.x = if (savedX >= 0) savedX.coerceIn(0, maxX) else ((screen.width - width) / 2).coerceAtLeast(0)
        params.y = if (savedY >= 0) savedY.coerceIn(0, maxY) else (screen.height / 3).coerceAtLeast(0)
        subtitleParams = params

        return try {
            windowManager.addView(subtitleView, params)
            subtitleAttached = true
            applyAppearance()
            setSubtitle(lastEnglish, lastPersian)
            true
        } catch (t: Throwable) {
            subtitleParams = null
            false
        }
    }

    private fun attachBubble(): Boolean {
        if (destroyed) return false
        if (bubbleAttached) return true
        if (!canDraw()) return false

        val screen = screenSize()
        val width = dp(BUBBLE_SIZE_DP)
        val height = dp(BUBBLE_SIZE_DP)
        val params = baseParams(width, height)
        val savedX = prefs.windowX
        val savedY = prefs.windowY
        params.x = if (savedX >= 0) savedX.coerceIn(0, (screen.width - width).coerceAtLeast(0))
        else (screen.width - width - dp(10)).coerceAtLeast(0)
        params.y = if (savedY >= 0) savedY.coerceIn(0, (screen.height - height).coerceAtLeast(0))
        else (screen.height / 3).coerceAtLeast(0)
        bubbleParams = params

        return try {
            windowManager.addView(bubbleView, params)
            bubbleAttached = true
            snapBubbleToCorner()
            true
        } catch (t: Throwable) {
            bubbleParams = null
            false
        }
    }

    private fun attachCloseTarget(): Boolean {
        if (destroyed || closeTargetAttached) return closeTargetAttached
        if (!canDraw()) return false
        val screen = screenSize()
        val size = dp(CLOSE_TARGET_SIZE_DP)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.x = ((screen.width - size) / 2).coerceAtLeast(0)
        params.y = ((screen.height - size) / 2).coerceAtLeast(0)
        closeTargetParams = params
        return try {
            windowManager.addView(closeTargetView, params)
            closeTargetAttached = true
            true
        } catch (t: Throwable) {
            closeTargetParams = null
            closeTargetAttached = false
            false
        }
    }

    private fun removeCloseTarget() {
        if (closeTargetAttached) {
            runCatching { windowManager.removeView(closeTargetView) }
            closeTargetAttached = false
        }
        closeTargetParams = null
        runCatching { closeTargetView.scaleX = 1f; closeTargetView.scaleY = 1f; closeTargetView.alpha = 1f }
    }

    private fun isOverCloseTarget(x: Int, y: Int, width: Int, height: Int): Boolean {
        val screen = screenSize()
        val cx = x + width / 2f
        val cy = y + height / 2f
        val dx = cx - screen.width / 2f
        val dy = cy - screen.height / 2f
        val radius = dp(CLOSE_TARGET_SIZE_DP) * 0.78f
        return dx * dx + dy * dy <= radius * radius
    }

    private fun snapBubbleToCorner() {
        val params = bubbleParams ?: return
        if (!bubbleAttached) return
        val screen = screenSize()
        val margin = dp(10)
        val left = margin
        val right = (screen.width - params.width - margin).coerceAtLeast(left)
        val top = margin
        val bottom = (screen.height - params.height - margin).coerceAtLeast(top)
        val corners = listOf(
            left to top,
            right to top,
            left to bottom,
            right to bottom
        )
        val cx = params.x + params.width / 2f
        val cy = params.y + params.height / 2f
        val nearest = corners.minByOrNull { (x, y) ->
            val dx = cx - (x + params.width / 2f)
            val dy = cy - (y + params.height / 2f)
            dx * dx + dy * dy
        } ?: (left to top)
        params.x = nearest.first
        params.y = nearest.second
        runCatching { windowManager.updateViewLayout(bubbleView, params) }
        prefs.windowX = params.x
        prefs.windowY = params.y
    }

    private fun removeSubtitle() {
        if (subtitleAttached) {
            runCatching { windowManager.removeView(subtitleView) }
            subtitleAttached = false
        }
        subtitleParams = null
    }

    private fun removeBubble() {
        if (bubbleAttached) {
            runCatching { windowManager.removeView(bubbleView) }
            bubbleAttached = false
        }
        bubbleParams = null
    }

    private fun collapse() {
        if (!subtitleAttached) return
        removeSubtitle()
        collapsed = true
        if (!attachBubble()) {
            collapsed = false
            attachSubtitle()
        }
    }

    private fun expand() {
        removeBubble()
        collapsed = false
        if (!attachSubtitle()) {
            collapsed = true
            attachBubble()
        }
    }

    fun setPaused(value: Boolean) {
        paused = value
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setPaused(value) }
            return
        }
        btnPause.text = if (value) "▶" else "⏸"
        refreshConnectedInfo()
    }

    private fun toggleSettingsPanel() {
        settingsPanel.visibility = if (settingsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (settingsPanel.visibility == View.VISIBLE) refreshConnectedInfo()
    }

    private fun refreshConnectedInfo() {
        val mode = prefs.translationMode
        val modeText = if (mode == TranslationMode.OFFLINE) {
            "آفلاین (${prefs.offlineTranslationEngine.title})"
        } else {
            "آنلاین (${prefs.onlineProvider.title})"
        }
        val speech = SpeechModels.byId(prefs.speechModelId)
        tvConnected.text = "حالت: $modeText\nتشخیص صدا: ${speech.title} (${SpeechModels.persianName(speech.languageCode)})\nترجمه: ${if (paused) "متوقف" else "فعال"}"
        btnToggleMode.text = "حالت: ${if (mode == TranslationMode.OFFLINE) "آفلاین" else "آنلاین"}"
        btnCycleProvider.text = "سرویس: ${prefs.onlineProvider.title}"
        btnCycleSpeech.text = "مدل صدا: ${speech.title}"
    }

    private fun toggleTranslationMode() {
        prefs.translationMode = if (prefs.translationMode == TranslationMode.OFFLINE) TranslationMode.ONLINE else TranslationMode.OFFLINE
        refreshConnectedInfo()
    }

    private fun cycleOnlineProvider() {
        val values = OnlineProvider.values()
        val idx = values.indexOf(prefs.onlineProvider)
        prefs.onlineProvider = values[(idx + 1) % values.size]
        refreshConnectedInfo()
    }

    private fun cycleSpeechModel() {
        val all = SpeechModels.all
        val idx = all.indexOfFirst { it.id == prefs.speechModelId }
        prefs.speechModelId = all[(idx + 1).coerceAtLeast(0) % all.size].id
        refreshConnectedInfo()
    }

    private fun openAppSettings() {
        val intent = android.content.Intent(context, com.farsisub.app.MainActivity::class.java).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun applyAppearance() {
        if (destroyed) return
        val textSize = prefs.textSizeSp.toFloat()
        val textColor = prefs.textColor
        val bgColor = prefs.bgColor
        val alpha = prefs.bgAlpha.coerceIn(0, 100) * 255 / 100

        val background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(Color.argb(alpha, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)))
            setStroke((1f * density).roundToInt().coerceAtLeast(1), Color.argb(70, 255, 255, 255))
        }
        subtitleView.background = background

        tvPersian.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize)
        tvPersian.setTextColor(textColor)

        tvEnglish.setTextSize(TypedValue.COMPLEX_UNIT_SP, (textSize - 5f).coerceAtLeast(11f))
        tvEnglish.setTextColor(Color.argb(205, Color.red(textColor), Color.green(textColor), Color.blue(textColor)))
        tvEnglish.visibility = if (lastEnglish.isNotBlank() && prefs.showEnglish) View.VISIBLE else View.GONE

        val buttonColor = Color.argb(225, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
        btnClose.setTextColor(buttonColor)
        btnCollapse.setTextColor(buttonColor)
        resizeHandle.setTextColor(buttonColor)
        tvHandle.setTextColor(Color.argb(150, Color.red(textColor), Color.green(textColor), Color.blue(textColor)))

        if (subtitleAttached) {
            val params = subtitleParams ?: return
            val screen = screenSize()
            val width = dp(prefs.windowWidthDp).coerceIn(dp(MIN_WIDTH_DP), (screen.width - dp(8)).coerceAtLeast(dp(MIN_WIDTH_DP)))
            val height = dp(prefs.windowHeightDp).coerceIn(dp(MIN_HEIGHT_DP), (screen.height - dp(48)).coerceAtLeast(dp(MIN_HEIGHT_DP)))
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
            }
            params.x = params.x.coerceIn(0, (screen.width - params.width).coerceAtLeast(0))
            params.y = params.y.coerceIn(0, (screen.height - params.height).coerceAtLeast(0))
            runCatching { windowManager.updateViewLayout(subtitleView, params) }
        }
        refreshConnectedInfo()
    }

    private fun setupTouchHandlers() {
        btnClose.setOnClickListener { collapse() }
        btnCollapse.setOnClickListener { collapse() }
        btnSettings.setOnClickListener { toggleSettingsPanel() }
        btnPause.setOnClickListener { onPauseToggle() }
        btnToggleMode.setOnClickListener { toggleTranslationMode() }
        btnCycleProvider.setOnClickListener { cycleOnlineProvider() }
        btnCycleSpeech.setOnClickListener { cycleSpeechModel() }
        btnOpenAppSettings.setOnClickListener { openAppSettings() }

        // Drag the subtitle window by its top handle.
        var dragDownX = 0f
        var dragDownY = 0f
        var dragStartX = 0
        var dragStartY = 0
        var dragMoved = false
        tvHandle.setOnTouchListener { _, event ->
            val params = subtitleParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownX = event.rawX
                    dragDownY = event.rawY
                    dragStartX = params.x
                    dragStartY = params.y
                    dragMoved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - dragDownX).toInt()
                    val dy = (event.rawY - dragDownY).toInt()
                    if (abs(dx) > 3 || abs(dy) > 3) dragMoved = true
                    val screen = screenSize()
                    params.x = (dragStartX + dx).coerceIn(0, (screen.width - params.width).coerceAtLeast(0))
                    params.y = (dragStartY + dy).coerceIn(0, (screen.height - params.height).coerceAtLeast(0))
                    runCatching { windowManager.updateViewLayout(subtitleView, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragMoved) {
                        prefs.windowX = params.x
                        prefs.windowY = params.y
                    }
                    true
                }
                else -> true
            }
        }

        // Resize from the bottom-left handle. Dragging left widens the window.
        var resizeDownX = 0f
        var resizeDownY = 0f
        var resizeStartWidth = 0
        var resizeStartHeight = 0
        var resizeStartX = 0
        resizeHandle.setOnTouchListener { _, event ->
            val params = subtitleParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resizeDownX = event.rawX
                    resizeDownY = event.rawY
                    resizeStartWidth = params.width
                    resizeStartHeight = params.height
                    resizeStartX = params.x
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - resizeDownX).toInt()
                    val dy = (event.rawY - resizeDownY).toInt()
                    val screen = screenSize()
                    val newWidth = (resizeStartWidth - dx)
                        .coerceIn(dp(MIN_WIDTH_DP), (screen.width - dp(4)).coerceAtLeast(dp(MIN_WIDTH_DP)))
                    val newHeight = (resizeStartHeight + dy)
                        .coerceIn(dp(MIN_HEIGHT_DP), (screen.height - dp(48)).coerceAtLeast(dp(MIN_HEIGHT_DP)))
                    params.width = newWidth
                    params.height = newHeight
                    params.x = (resizeStartX + (resizeStartWidth - newWidth))
                        .coerceIn(0, (screen.width - newWidth).coerceAtLeast(0))
                    params.y = params.y.coerceIn(0, (screen.height - newHeight).coerceAtLeast(0))
                    runCatching { windowManager.updateViewLayout(subtitleView, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.windowWidthDp = (params.width / density).roundToInt()
                    prefs.windowHeightDp = (params.height / density).roundToInt()
                    prefs.windowX = params.x
                    prefs.windowY = params.y
                    true
                }
                else -> true
            }
        }

        // Bubble: tap to expand, drag to move. Dragging shows a red X target in the
        // middle of the screen; dropping the bubble on it closes the service completely.
        // Releasing anywhere else snaps the bubble to the nearest screen corner.
        var bubbleDownX = 0f
        var bubbleDownY = 0f
        var bubbleStartX = 0
        var bubbleStartY = 0
        var bubbleMoved = false
        bubbleView.setOnTouchListener { _, event ->
            val params = bubbleParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    bubbleDownX = event.rawX
                    bubbleDownY = event.rawY
                    bubbleStartX = params.x
                    bubbleStartY = params.y
                    bubbleMoved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - bubbleDownX).toInt()
                    val dy = (event.rawY - bubbleDownY).toInt()
                    if (!bubbleMoved && (abs(dx) > dp(5) || abs(dy) > dp(5))) {
                        bubbleMoved = true
                        attachCloseTarget()
                    }
                    val screen = screenSize()
                    params.x = (bubbleStartX + dx).coerceIn(0, (screen.width - params.width).coerceAtLeast(0))
                    params.y = (bubbleStartY + dy).coerceIn(0, (screen.height - params.height).coerceAtLeast(0))
                    runCatching { windowManager.updateViewLayout(bubbleView, params) }
                    if (closeTargetAttached) {
                        val over = isOverCloseTarget(params.x, params.y, params.width, params.height)
                        runCatching {
                            val scale = if (over) 1.18f else 1f
                            closeTargetView.scaleX = scale
                            closeTargetView.scaleY = scale
                            closeTargetView.alpha = if (over) 1f else 0.9f
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (bubbleMoved && isOverCloseTarget(params.x, params.y, params.width, params.height)) {
                        removeCloseTarget()
                        onCloseClicked()
                    } else if (!bubbleMoved) {
                        removeCloseTarget()
                        expand()
                    } else {
                        removeCloseTarget()
                        snapBubbleToCorner()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCloseTarget()
                    if (bubbleMoved) snapBubbleToCorner()
                    true
                }
                else -> true
            }
        }
    }

    private fun baseParams(width: Int, height: Int): WindowManager.LayoutParams {
        val params = WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        // Use absolute LEFT (not START) so x/y are always measured from the physical left/top.
        params.gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return params
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    @Suppress("DEPRECATION")
    private fun screenSize(): ScreenSize {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            ScreenSize(bounds.width(), bounds.height())
        } else {
            val metrics = DisplayMetrics()
            windowManager.defaultDisplay.getRealMetrics(metrics)
            ScreenSize(metrics.widthPixels, metrics.heightPixels)
        }
    }

    private data class ScreenSize(val width: Int, val height: Int)

    companion object {
        private const val MIN_WIDTH_DP = 180
        private const val MIN_HEIGHT_DP = 84
        private const val BUBBLE_SIZE_DP = 58
        private const val CLOSE_TARGET_SIZE_DP = 84
    }
}
