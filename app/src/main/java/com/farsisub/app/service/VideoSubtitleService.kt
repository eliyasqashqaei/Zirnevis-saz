package com.farsisub.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.farsisub.app.MainActivity
import com.farsisub.app.PermissionUtils
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModelMissingException
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.video.VideoState
import com.farsisub.app.video.VideoStage
import com.farsisub.app.video.VideoSubtitleProcessor
import com.farsisub.app.video.VideoTaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that processes a selected video in the background:
 * speech recognition + translation + SRT save in Downloads. It keeps running when the
 * user switches apps and shows progress in its notification.
 */
class VideoSubtitleService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!safePromote("FarsiSub • پردازش ویدیو")) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val uriText = intent.getStringExtra(EXTRA_URI)
                val name = intent.getStringExtra(EXTRA_NAME)?.takeIf { it.isNotBlank() } ?: "video"
                val language = intent.getStringExtra(EXTRA_LANGUAGE)
                    ?: Prefs(this).videoLanguage
                if (uriText.isNullOrBlank()) {
                    VideoState.set(
                        VideoTaskState(
                            running = false,
                            stage = VideoStage.ERROR,
                            error = "نشانی ویدیو مشخص نیست.",
                            detail = "نشانی ویدیو مشخص نیست؛ دوباره ویدیو را انتخاب کنید."
                        )
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                startProcessing(uriText, name, language)
            }

            ACTION_CANCEL -> {
                if (job?.isActive == true) {
                    VideoState.update { state ->
                        if (state.running) state.copy(detail = "در حال لغو پردازش…") else state
                    }
                    job?.cancel()
                } else if (!VideoState.current().running) {
                    stopSelf()
                }
            }

            else -> {
                if (job?.isActive != true) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        serviceScope.cancel()
        if (VideoState.current().running) {
            VideoState.update {
                it.copy(
                    running = false,
                    stage = VideoStage.CANCELLED,
                    detail = "پردازش ویدیو متوقف شد."
                )
            }
        }
        super.onDestroy()
    }

    private fun startProcessing(uriText: String, name: String, language: String) {
        job?.cancel()
        VideoState.set(
            VideoTaskState(
                running = true,
                stage = VideoStage.PREPARING,
                progress = 0,
                title = name,
                detail = "در حال آماده‌سازی پردازش ویدیو…",
                videoUri = uriText,
                videoName = name,
                languageCode = language
            )
        )
        updateNotification("در حال آماده‌سازی پردازش ویدیو…")

        job = serviceScope.launch {
            try {
                val uri = Uri.parse(uriText)
                val prefs = Prefs(applicationContext)
                val installed = SpeechModels.forLanguage(language)
                    .filter { SpeechModelManager.isInstalled(applicationContext, it) }
                val speechModel = installed.firstOrNull { it.id == prefs.speechModelId }
                    ?: installed.firstOrNull()
                    ?: throw SpeechModelMissingException(
                        SpeechModels.defaultForLanguage(language)
                            ?: SpeechModels.byId(SpeechModels.DEFAULT_ID)
                    )

                val result = VideoSubtitleProcessor(applicationContext).process(
                    uri = uri,
                    videoName = name,
                    languageCode = language,
                    speechModel = speechModel,
                    onStage = { stage, progress, detail ->
                        val line = detail.replace(Regex("\\s+"), " ").trim().take(160)
                        VideoState.update { state ->
                            if (!state.running || state.videoUri != uriText) state
                            else state.copy(
                                stage = stage,
                                progress = progress.coerceIn(0, 100),
                                detail = line
                            )
                        }
                        runCatching { updateNotification(line) }
                    }
                )

                VideoState.set(
                    VideoTaskState(
                        running = false,
                        stage = VideoStage.DONE,
                        progress = 100,
                        title = name,
                        detail = "زیرنویس فارسی با ${result.cues.size} جمله ساخته و ذخیره شد.",
                        error = "",
                        videoUri = uriText,
                        videoName = name,
                        outputName = result.saved.displayName,
                        outputPath = result.saved.locationLabel,
                        outputUri = result.saved.shareUri.toString(),
                        srtContent = result.srtContent,
                        cues = result.cues,
                        languageCode = language
                    )
                )
                runCatching {
                    updateNotification("زیرنویس فارسی آماده شد: ${result.saved.displayName}")
                }
            } catch (e: CancellationException) {
                VideoState.update { state ->
                    state.copy(
                        running = false,
                        stage = VideoStage.CANCELLED,
                        detail = "پردازش لغو شد.",
                        error = ""
                    )
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Video processing failed", t)
                val message = t.message?.takeIf { it.isNotBlank() } ?: "پردازش ویدیو ناموفق بود."
                VideoState.update { state ->
                    state.copy(
                        running = false,
                        stage = VideoStage.ERROR,
                        detail = message,
                        error = message
                    )
                }
                runCatching { updateNotification("خطا در پردازش ویدیو") }
            } finally {
                runCatching {
                    ServiceCompat.stopForeground(
                        this@VideoSubtitleService,
                        ServiceCompat.STOP_FOREGROUND_REMOVE
                    )
                }
                stopSelf()
            }
        }
    }

    private fun safePromote(text: String): Boolean {
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, VIDEO_NOTIFICATION_ID, buildNotification(text), type)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed", t)
            false
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "پردازش ویدیو FarsiSub",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "پیشرفت ساخت زیرنویس فارسی برای ویدیو"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentIntent = PendingIntent.getActivity(
            this,
            11,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            flags
        )
        val cancelIntent = PendingIntent.getService(
            this,
            12,
            Intent(this, VideoSubtitleService::class.java).setAction(ACTION_CANCEL),
            flags
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_subtitles)
            .setContentTitle("FarsiSub • زیرنویس ویدیو")
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "لغو پردازش", cancelIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        if (!PermissionUtils.hasNotifications(this)) return
        try {
            NotificationManagerCompat.from(this).notify(VIDEO_NOTIFICATION_ID, buildNotification(text))
        } catch (t: Throwable) {
            Log.w(TAG, "Notification update failed", t)
        }
    }

    companion object {
        private const val TAG = "VideoSubtitleService"
        private const val CHANNEL_ID = "farsisub_video"
        private const val VIDEO_NOTIFICATION_ID = 1002

        const val ACTION_START = "com.farsisub.app.action.START_VIDEO"
        const val ACTION_CANCEL = "com.farsisub.app.action.CANCEL_VIDEO"
        const val EXTRA_URI = "extra_video_uri"
        const val EXTRA_NAME = "extra_video_name"
        const val EXTRA_LANGUAGE = "extra_video_language"

        fun start(context: Context, uri: Uri, name: String, language: String) {
            val intent = Intent(context, VideoSubtitleService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_LANGUAGE, language)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, VideoSubtitleService::class.java).setAction(ACTION_CANCEL)
            runCatching { context.startService(intent) }
        }
    }
}
