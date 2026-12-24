package com.farsisub.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.farsisub.app.MainActivity
import com.farsisub.app.PermissionUtils
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.RunMode
import com.farsisub.app.ServiceSnapshot
import com.farsisub.app.ServiceState
import com.farsisub.app.SubtitleStatus
import com.farsisub.app.audio.MicAudioSource
import com.farsisub.app.audio.PcmAudioSource
import com.farsisub.app.audio.PlaybackAudioSource
import com.farsisub.app.overlay.OverlayController
import com.farsisub.app.speech.GeminiEngine
import com.farsisub.app.speech.SherpaEngine
import com.farsisub.app.speech.SpeechEngine
import com.farsisub.app.speech.SpeechEngineType
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModelMissingException
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.speech.SpeechSegment
import com.farsisub.app.speech.VoskEngine
import com.farsisub.app.translate.TranslationErrorKind
import com.farsisub.app.translate.TranslationException
import com.farsisub.app.translate.TranslationManager
import com.farsisub.app.translate.TranslationMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that owns the whole live pipeline:
 * audio capture -> Vosk English speech recognition -> English-to-Persian translation
 * -> real overlay window + notification.
 */
class SubtitleService : Service() {

    private lateinit var prefs: Prefs
    private lateinit var overlay: OverlayController
    private lateinit var translationManager: TranslationManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var sessionJob: Job? = null
    private var translationWorkerJob: Job? = null
    private var partialTranslationJob: Job? = null
    private var translationChannel: Channel<LiveSegment>? = null

    @Volatile
    private var sessionActive: Boolean = false
    @Volatile
    private var paused: Boolean = false
    private var stopping: Boolean = false
    private var currentMode: RunMode = RunMode.NONE

    private var audioSource: PcmAudioSource? = null
    private var speechEngine: SpeechEngine? = null
    private var captureThread: Thread? = null
    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null

    // Main-thread-only subtitle bookkeeping.
    private var lastPartialEnglish: String = ""
    private var lastPersianLine: String = ""
    private var partialSeq: Long = 0
    private var finalSeq: Long = 0
    private var latestFinalId: Long = 0
    private var lastAcceptedFinalNormalized: String = ""
    private var lastAcceptedFinalAtMs: Long = 0
    private var pendingTranslations: Int = 0
    private var translationBusy: Boolean = false

    private data class LiveSegment(
        val id: Long,
        val english: String,
        val normalized: String
    )

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> {
                    if (sessionActive && ServiceState.current().overlayVisible) {
                        overlay.ensureVisible()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        translationManager = TranslationManager(this)
        overlay = OverlayController(
            context = this,
            prefs = prefs,
            onCloseClicked = { handleOverlayClose() },
            onPauseToggle = { togglePause() }
        )
        createNotificationChannel()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_LIVE -> {
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                } else {
                    0
                }
                if (!safePromote("FarsiSub • حالت زنده", type)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startLiveSession(
                    intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED),
                    extractResultData(intent)
                )
            }

            ACTION_START_MIC -> {
                if (!PermissionUtils.hasMic(this)) {
                    safePromote("FarsiSub", 0)
                    failSession(SubtitleStatus.PERMISSION_ERROR, "اجازهٔ دسترسی به میکروفون داده نشده است.")
                } else {
                    val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    } else {
                        0
                    }
                    if (!safePromote("FarsiSub • حالت مستقل", type)) {
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    startMicSession()
                }
            }

            ACTION_STOP -> {
                stopSession(SubtitleStatus.IDLE, "سرویس متوقف شد", notifyStop = true)
            }

            ACTION_SHOW_OVERLAY -> {
                if (sessionActive) {
                    if (overlay.ensureVisible()) {
                        ServiceState.update {
                            it.copy(overlayVisible = true, detail = "پنجرهٔ زیرنویس نمایش داده شد.")
                        }
                    } else {
                        ServiceState.update {
                            it.copy(
                                overlayVisible = false,
                                detail = "اجازهٔ نمایش روی برنامه‌های دیگر داده نشده است."
                            )
                        }
                    }
                } else {
                    stopSelf()
                }
            }

            else -> {
                // Restarted without a command: MediaProjection consent cannot be reused, so stop.
                if (!sessionActive) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (sessionActive || mediaProjection != null || speechEngine != null || audioSource != null) {
            teardownPipeline()
        }
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { overlay.destroy() }
        runCatching { translationManager.close() }
        serviceScope.cancel()
        if (ServiceState.current().running) {
            ServiceState.set(ServiceSnapshot(status = SubtitleStatus.IDLE, detail = "آماده به کار"))
        }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- startup

    private fun safePromote(text: String, requestedType: Int): Boolean {
        return try {
            promoteToForeground(text, requestedType)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed", t)
            false
        }
    }

    private fun promoteToForeground(text: String, requestedType: Int) {
        val notification = buildNotification(text)
        val type = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> requestedType
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                requestedType == ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION -> requestedType

            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun startLiveSession(resultCode: Int, data: Intent?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            failSession(
                SubtitleStatus.PERMISSION_ERROR,
                "حالت زنده به اندروید ۱۰ یا بالاتر نیاز دارد. از حالت مستقل (میکروفون) استفاده کنید."
            )
            return
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            failSession(SubtitleStatus.PERMISSION_ERROR, "اجازهٔ دریافت صدای داخلی داده نشد.")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            failSession(SubtitleStatus.PERMISSION_ERROR, "اجازهٔ نمایش پنجره روی برنامه‌های دیگر داده نشده است.")
            return
        }

        teardownPipeline()

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("MediaProjection دریافت نشد")
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    if (sessionActive) {
                        serviceScope.launch {
                            if (sessionActive) {
                                failSession(
                                    SubtitleStatus.PERMISSION_ERROR,
                                    "اشتراک صدای داخلی از سوی سیستم متوقف شد."
                                )
                            }
                        }
                    }
                }
            }
            projection.registerCallback(callback, Handler(Looper.getMainLooper()))
            mediaProjection = projection
            projectionCallback = callback
            val source = PlaybackAudioSource(applicationContext, projection)
            beginSession(RunMode.LIVE, source)
        } catch (t: Throwable) {
            Log.e(TAG, "Starting live capture failed", t)
            failSession(SubtitleStatus.PERMISSION_ERROR, "دریافت صدای داخلی شروع نشد: ${friendlyMessage(t)}")
        }
    }

    private fun startMicSession() {
        if (!PermissionUtils.hasMic(this)) {
            failSession(SubtitleStatus.PERMISSION_ERROR, "اجازهٔ دسترسی به میکروفون داده نشده است.")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            failSession(SubtitleStatus.PERMISSION_ERROR, "اجازهٔ نمایش پنجره روی برنامه‌های دیگر داده نشده است.")
            return
        }

        teardownPipeline()
        beginSession(RunMode.MIC, MicAudioSource(applicationContext))
    }

    private fun beginSession(mode: RunMode, source: PcmAudioSource) {
        currentMode = mode
        sessionActive = true
        paused = false
        stopping = false
        audioSource = source

        if (!overlay.show()) {
            failSession(
                SubtitleStatus.PERMISSION_ERROR,
                "پنجرهٔ شناور نمایش داده نشد؛ مجوز نمایش روی برنامه‌های دیگر را بررسی کنید."
            )
            return
        }

        overlay.setSubtitle("", "در حال آماده‌سازی مدل صوتی…")
        translationChannel = Channel(Channel.UNLIMITED)
        startTranslationWorker()
        ServiceState.set(
            ServiceSnapshot(
                running = true,
                mode = mode,
                status = SubtitleStatus.PREPARING,
                detail = "در حال آماده‌سازی مدل تشخیص گفتار (بار اول چند ثانیه طول می‌کشد)…",
                overlayVisible = true
            )
        )
        updateNotification(if (mode == RunMode.LIVE) "حالت زنده • در حال آماده‌سازی" else "حالت مستقل • در حال آماده‌سازی")

        val selectedModel = SpeechModels.byId(prefs.speechModelId)
        sessionJob = serviceScope.launch {
            try {
                val modelDir = withContext(Dispatchers.IO) {
                    if (selectedModel.engine == SpeechEngineType.ONLINE) applicationContext.filesDir
                    else SpeechModelManager.ensureInstalled(applicationContext, selectedModel.id)
                }
                if (!sessionActive) return@launch

                val engine = withContext(Dispatchers.Default) {
                    val onPartial: (String) -> Unit = { text -> serviceScope.launch { handlePartial(text) } }
                    val onFinal: (SpeechSegment) -> Unit = { segment ->
                        serviceScope.launch { handleFinal(segment.text) }
                    }
                    val created: SpeechEngine = when (selectedModel.engine) {
                        SpeechEngineType.ONLINE -> GeminiEngine(
                            apiKey = prefs.geminiApiKey,
                            languageCode = selectedModel.languageCode,
                            onPartial = onPartial,
                            onFinal = onFinal
                        )
                        SpeechEngineType.SHERPA -> SherpaEngine(
                            modelDir = modelDir,
                            onPartial = onPartial,
                            onFinal = onFinal,
                            modelType = selectedModel.modelType ?: "zipformer2",
                            featureDim = selectedModel.featureDim,
                            streamLanguage = if (selectedModel.modelType == "") selectedModel.languageCode else null
                        )
                        SpeechEngineType.VOSK -> VoskEngine(
                            modelDir = modelDir,
                            onPartial = onPartial,
                            onFinal = onFinal
                        )
                    }
                    created.also { it.load() }
                    created
                }
                if (!sessionActive) {
                    runCatching { engine.close() }
                    return@launch
                }
                speechEngine = engine

                withContext(Dispatchers.IO) { source.start() }
                if (!sessionActive) {
                    runCatching { source.stop() }
                    runCatching { source.release() }
                    return@launch
                }

                val thread = Thread({ captureLoop(source, engine) }, "farsisub-capture")
                captureThread = thread
                thread.start()

                ServiceState.update {
                    it.copy(
                        status = SubtitleStatus.RECEIVING,
                        detail = "در حال دریافت صدا؛ منتظر گفتار ${SpeechModels.persianName(selectedModel.languageCode)}…"
                    )
                }
                overlay.setSubtitle("", "در حال گوش دادن…")
                updateNotification(
                    if (mode == RunMode.LIVE) "حالت زنده • در حال دریافت صدا"
                    else "حالت مستقل • در حال دریافت صدا"
                )
            } catch (e: CancellationException) {
                Log.d(TAG, "Session preparation cancelled")
                runCatching { source.stop() }
                runCatching { source.release() }
            } catch (e: SpeechModelMissingException) {
                Log.w(TAG, "Selected speech model is not installed", e)
                if (sessionActive) {
                    failSession(
                        SubtitleStatus.MODEL_ERROR,
                        e.message ?: "مدل صوتی انتخاب‌شده نصب نشده است؛ از بخش «مدل‌ها» آن را دانلود کنید."
                    )
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Speech pipeline failed to start", t)
                if (sessionActive) {
                    failSession(SubtitleStatus.MODEL_ERROR, "خطا در آماده‌سازی موتور تشخیص گفتار: ${friendlyMessage(t)}")
                }
            }
        }
    }

    // ---------------------------------------------------------------- capture

    private fun captureLoop(source: PcmAudioSource, engine: SpeechEngine) {
        var silentChunks = 0
        var hintedSilence = false
        try {
            while (sessionActive && !Thread.currentThread().isInterrupted) {
                if (paused) {
                    Thread.sleep(200)
                    continue
                }
                val chunk = source.read()
                if (chunk.isEmpty()) {
                    if (!sessionActive) break
                    continue
                }

                var maxAbs = 0
                for (sample in chunk) {
                    val value = sample.toInt()
                    val absolute = if (value < 0) -value else value
                    if (absolute > maxAbs) maxAbs = absolute
                }
                if (maxAbs <= 2) {
                    silentChunks++
                    // About 8 seconds of digital silence. This is normal during a pause, but it
                    // also happens when an app refuses internal capture, so show a gentle hint.
                    if (!hintedSilence && silentChunks >= 80 && sessionActive) {
                        hintedSilence = true
                        serviceScope.launch {
                            if (sessionActive) {
                                ServiceState.update { snapshot ->
                                    if (snapshot.status == SubtitleStatus.RECEIVING) {
                                        snapshot.copy(
                                            detail = "هنوز صدایی دریافت نشده؛ پخش را شروع کنید. برخی برنامه‌ها اجازهٔ ضبط صدای داخلی نمی‌دهند."
                                        )
                                    } else {
                                        snapshot
                                    }
                                }
                            }
                        }
                    }
                } else {
                    silentChunks = 0
                    if (hintedSilence) hintedSilence = false
                }

                engine.accept(chunk, chunk.size)
            }
        } catch (t: Throwable) {
            if (sessionActive) {
                Log.e(TAG, "Audio capture failed", t)
                serviceScope.launch {
                    if (sessionActive) {
                        failSession(SubtitleStatus.ERROR, "خطای دریافت صدا: ${friendlyMessage(t)}")
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- subtitles

    private fun currentSpeechLanguage(): String = SpeechModels.byId(prefs.speechModelId).languageCode

    /**
     * Single FIFO worker. Every finalized sentence is translated exactly once, in arrival
     * order, and a new sentence never cancels a translation that is still waiting or running.
     */
    private fun startTranslationWorker() {
        translationWorkerJob?.cancel()
        translationWorkerJob = serviceScope.launch {
            val channel = translationChannel ?: return@launch
            for (segment in channel) {
                translationBusy = true
                try {
                    if (!sessionActive) break
                    val mode = prefs.translationMode
                    val provider = prefs.onlineProvider
                    val sourceLang = currentSpeechLanguage()
                    val result = translationManager.translate(segment.english, mode, sourceLang, provider)
                    if (!sessionActive) break
                    result.onSuccess { translated -> handleTranslated(segment, translated) }
                        .onFailure { error -> handleTranslationFailure(segment, error) }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (sessionActive) handleTranslationFailure(segment, t)
                } finally {
                    translationBusy = false
                    pendingTranslations = (pendingTranslations - 1).coerceAtLeast(0)
                    if (sessionActive) {
                        ServiceState.update { snapshot ->
                            if (snapshot.status == SubtitleStatus.TRANSLATING && pendingTranslations > 0) {
                                snapshot.copy(detail = queueDetail())
                            } else {
                                snapshot
                            }
                        }
                    }
                }
            }
        }
    }

    private fun queueDetail(): String =
        if (pendingTranslations <= 1) "در حال ترجمه به فارسی…"
        else "در حال ترجمه به فارسی… ($pendingTranslations جمله در صف)"

    private fun handleTranslated(segment: LiveSegment, translated: String) {
        if (!sessionActive) return
        val persian = translated.trim()
        if (persian.isEmpty()) {
            if (segment.id == latestFinalId) {
                showTranslationError(
                    segment.english,
                    TranslationException(TranslationErrorKind.UNKNOWN, "ترجمهٔ خالی دریافت شد.")
                )
            }
            return
        }
        // Older results are kept in the translation cache. Do not overwrite the English text
        // of a newer sentence that is already on screen.
        if (segment.id != latestFinalId) return
        lastPersianLine = persian
        overlay.setSubtitle(segment.english, persian)
        ServiceState.update {
            it.copy(
                status = SubtitleStatus.SHOWING,
                detail = "نمایش زیرنویس",
                english = segment.english,
                persian = persian
            )
        }
        updateNotification(
            if (currentMode == RunMode.LIVE) "FarsiSub • حالت زنده" else "FarsiSub • حالت مستقل"
        )
    }

    private fun handleTranslationFailure(segment: LiveSegment, error: Throwable) {
        // A failure of an older queued sentence must not replace the current subtitle.
        if (segment.id != latestFinalId) return
        showTranslationError(segment.english, error)
    }

    private fun handlePartial(text: String) {
        if (!sessionActive) return
        val clean = text.trim()
        if (clean.isEmpty() || clean == lastPartialEnglish) return
        lastPartialEnglish = clean

        partialSeq++
        val myPartial = partialSeq
        val myFinal = finalSeq

        // Show the new English text immediately, but keep the previous Persian translation
        // visible until the new one is ready so the user has time to read it.
        overlay.setSubtitle(clean, if (lastPersianLine.isNotBlank()) lastPersianLine else "…")
        ServiceState.update {
            it.copy(
                status = SubtitleStatus.RECOGNIZING,
                detail = "در حال تشخیص گفتار…",
                english = clean,
                persian = if (lastPersianLine.isNotBlank()) lastPersianLine else "…"
            )
        }

        partialTranslationJob?.cancel()
        partialTranslationJob = null

        // Partial translation is optional and offline-only, and only runs while the final
        // sentence queue is idle. Online mode never sends unfinished text to a server.
        if (!prefs.livePartialTranslation) return
        if (prefs.translationMode != TranslationMode.OFFLINE) return
        if (pendingTranslations > 0 || translationBusy) return
        val sourceLang = currentSpeechLanguage()
        if (!prefs.isTranslationModelDownloaded(sourceLang)) return

        partialTranslationJob = serviceScope.launch {
            delay(PARTIAL_TRANSLATE_DELAY_MS)
            if (!sessionActive || myPartial != partialSeq || myFinal != finalSeq) return@launch
            if (pendingTranslations > 0 || translationBusy) return@launch
            val result = translationManager.translate(clean, TranslationMode.OFFLINE, sourceLang, prefs.onlineProvider)
            if (!sessionActive || myPartial != partialSeq || myFinal != finalSeq) return@launch
            if (pendingTranslations > 0) return@launch
            result.onSuccess { translated ->
                val persian = translated.trim()
                if (persian.isNotEmpty()) {
                    overlay.setSubtitle(clean, persian)
                    ServiceState.update {
                        it.copy(
                            status = SubtitleStatus.SHOWING,
                            detail = "نمایش زیرنویس زنده",
                            english = clean,
                            persian = persian
                        )
                    }
                }
            }
        }
    }

    private fun handleFinal(text: String) {
        if (!sessionActive) return
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return
        val normalized = normalizeForDedupe(clean)
        if (normalized.isEmpty()) return

        // Drop only an immediate duplicate of the previous final (Vosk sometimes repeats the
        // same endpoint). A sentence repeated later in the video is still translated.
        val now = System.currentTimeMillis()
        if (normalized == lastAcceptedFinalNormalized &&
            now - lastAcceptedFinalAtMs < FINAL_DUPLICATE_WINDOW_MS
        ) {
            return
        }
        lastAcceptedFinalNormalized = normalized
        lastAcceptedFinalAtMs = now

        lastPartialEnglish = ""
        partialTranslationJob?.cancel()
        partialTranslationJob = null
        partialSeq++
        finalSeq++
        val myFinal = finalSeq
        latestFinalId = myFinal
        pendingTranslations++

        // Show the English sentence at once; keep the previous Persian translation visible
        // until the new one is ready, then replace it.
        overlay.setSubtitle(clean, if (lastPersianLine.isNotBlank()) lastPersianLine else "…")
        ServiceState.update {
            it.copy(
                status = SubtitleStatus.TRANSLATING,
                detail = queueDetail(),
                english = clean,
                persian = if (lastPersianLine.isNotBlank()) lastPersianLine else "…"
            )
        }
        updateNotification("FarsiSub • در حال ترجمه")

        val segment = LiveSegment(myFinal, clean, normalized)
        val channel = translationChannel
        if (channel == null || channel.trySend(segment).isFailure) {
            pendingTranslations = (pendingTranslations - 1).coerceAtLeast(0)
            showTranslationError(
                clean,
                TranslationException(TranslationErrorKind.UNKNOWN, "صف ترجمه آماده نیست؛ سرویس را دوباره شروع کنید.")
            )
        }
    }

    private fun showTranslationError(english: String, error: Throwable) {
        val kind = (error as? TranslationException)?.kind ?: TranslationErrorKind.UNKNOWN
        val status = when (kind) {
            TranslationErrorKind.MODEL, TranslationErrorKind.CONFIG -> SubtitleStatus.MODEL_ERROR
            TranslationErrorKind.INTERNET, TranslationErrorKind.AUTH,
            TranslationErrorKind.RATE_LIMIT, TranslationErrorKind.TIMEOUT -> SubtitleStatus.INTERNET_ERROR
            TranslationErrorKind.UNKNOWN -> SubtitleStatus.ERROR
        }
        val detail = error.message?.takeIf { it.isNotBlank() } ?: "ترجمه ناموفق بود."
        val shortPersian = when (kind) {
            TranslationErrorKind.MODEL -> "خطای مدل ترجمه"
            TranslationErrorKind.CONFIG -> "تنظیمات سرویس ناقص است"
            TranslationErrorKind.INTERNET -> "خطای اینترنت"
            TranslationErrorKind.TIMEOUT -> "پایان زمان پاسخ سرویس"
            TranslationErrorKind.RATE_LIMIT -> "محدودیت سرویس ترجمه"
            TranslationErrorKind.AUTH -> "خطای کلید سرویس"
            TranslationErrorKind.UNKNOWN -> "خطای ترجمه"
        }
        overlay.setSubtitle(english, shortPersian)
        ServiceState.update {
            it.copy(
                status = status,
                detail = detail,
                english = english,
                persian = shortPersian
            )
        }
    }

    private fun normalizeForDedupe(value: String): String =
        value.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun togglePause() {
        paused = !paused
        overlay.setPaused(paused)
        if (paused) {
            ServiceState.update { it.copy(detail = "متوقف شد؛ برای ادامه دکمهٔ ▶ را بزنید.") }
        } else {
            ServiceState.update { it.copy(detail = "در حال دریافت صدا…") }
        }
    }

    private fun handleOverlayClose() {
        if (prefs.closeBehavior == Prefs.CLOSE_WINDOW) {
            overlay.removeAll()
            ServiceState.update {
                it.copy(
                    overlayVisible = false,
                    detail = "پنجره بسته شد؛ سرویس فعال است. برای نمایش دوباره «نمایش پنجره» را بزنید."
                )
            }
        } else {
            stopSession(SubtitleStatus.IDLE, "سرویس با دکمهٔ بستن پنجره متوقف شد", notifyStop = true)
        }
    }

    // ---------------------------------------------------------------- shutdown

    private fun failSession(status: SubtitleStatus, detail: String) {
        stopSession(status, detail, notifyStop = true)
    }

    private fun stopSession(status: SubtitleStatus, detail: String, notifyStop: Boolean) {
        if (stopping) return
        stopping = true
        teardownPipeline()
        overlay.removeAll()
        currentMode = RunMode.NONE
        ServiceState.set(
            ServiceSnapshot(
                running = false,
                mode = RunMode.NONE,
                status = status,
                detail = detail,
                overlayVisible = true
            )
        )
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        if (notifyStop) stopSelf()
        stopping = false
    }

    /** Stops the audio thread, recognizer, projection and overlay without touching the notification. */
    private fun teardownPipeline() {
        sessionActive = false
        sessionJob?.cancel()
        sessionJob = null
        translationWorkerJob?.cancel()
        translationWorkerJob = null
        partialTranslationJob?.cancel()
        partialTranslationJob = null
        translationChannel?.close()
        translationChannel = null
        serviceScope.coroutineContext.cancelChildren()

        val source = audioSource
        audioSource = null
        runCatching { source?.stop() }

        val thread = captureThread
        captureThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(700) }
        }
        runCatching { source?.release() }

        speechEngine?.let { engine -> runCatching { engine.close() } }
        speechEngine = null

        val projection = mediaProjection
        val callback = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (projection != null) {
            if (callback != null) runCatching { projection.unregisterCallback(callback) }
            runCatching { projection.stop() }
        }

        overlay.removeAll()
        paused = false

        lastPartialEnglish = ""
        lastPersianLine = ""
        partialSeq = 0
        finalSeq = 0
        latestFinalId = 0
        lastAcceptedFinalNormalized = ""
        lastAcceptedFinalAtMs = 0
        pendingTranslations = 0
        translationBusy = false
    }

    // ---------------------------------------------------------------- notification

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "سرویس زیرنویس FarsiSub",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "وضعیت سرویس زیرنویس زنده و ترجمه"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            flags
        )
        val showIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SubtitleService::class.java).setAction(ACTION_SHOW_OVERLAY),
            flags
        )
        val stopIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, SubtitleService::class.java).setAction(ACTION_STOP),
            flags
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_subtitles)
            .setContentTitle("FarsiSub")
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "نمایش پنجره", showIntent)
            .addAction(0, "توقف", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        if (!PermissionUtils.hasNotifications(this)) return
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(text))
        } catch (t: Throwable) {
            Log.w(TAG, "Notification update failed", t)
        }
    }

    private fun extractResultData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
            data
        }
    }

    private fun friendlyMessage(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: "نامشخص"

    companion object {
        const val ACTION_START_LIVE = "com.farsisub.app.action.START_LIVE"
        const val ACTION_START_MIC = "com.farsisub.app.action.START_MIC"
        const val ACTION_STOP = "com.farsisub.app.action.STOP"
        const val ACTION_SHOW_OVERLAY = "com.farsisub.app.action.SHOW_OVERLAY"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "farsisub_service"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "SubtitleService"
        private const val PARTIAL_TRANSLATE_DELAY_MS = 650L
        private const val FINAL_DUPLICATE_WINDOW_MS = 5000L

        fun startMic(context: Context) {
            val intent = Intent(context, SubtitleService::class.java).setAction(ACTION_START_MIC)
            ContextCompat.startForegroundService(context, intent)
        }

        fun startLive(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, SubtitleService::class.java)
                .setAction(ACTION_START_LIVE)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            ContextCompat.startForegroundService(context, intent)
        }

        fun showOverlay(context: Context) {
            val intent = Intent(context, SubtitleService::class.java).setAction(ACTION_SHOW_OVERLAY)
            context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SubtitleService::class.java))
        }
    }
}
