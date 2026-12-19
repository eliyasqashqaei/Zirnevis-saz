package com.farsisub.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.farsisub.app.MainActivity
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.service.VideoSubtitleService
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.translate.TranslationMode
import com.farsisub.app.video.VideoStage
import com.farsisub.app.video.VideoState
import com.farsisub.app.video.VideoTaskState
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class VideoFragment : Fragment(R.layout.fragment_video) {

    private lateinit var prefs: Prefs
    private var selectedUri: Uri? = null
    private var selectedName: String = ""
    private var bindingLanguage = false
    private var currentState: VideoTaskState = VideoState.current()
    private var lastResultName: String = ""
    private var previewPlaying = false
    private var previewPrepared = false
    private var previewRequested = false
    private var previewSyncJob: Job? = null

    private lateinit var tvVideoName: TextView
    private lateinit var btnPickVideo: MaterialButton
    private lateinit var spVideoLanguage: Spinner
    private lateinit var tvVideoModelStatus: TextView
    private lateinit var btnVideoGoModels: MaterialButton
    private lateinit var tvVideoTranslationSummary: TextView
    private lateinit var btnVideoGoEngine: MaterialButton
    private lateinit var btnStartVideo: MaterialButton
    private lateinit var cardVideoProgress: MaterialCardView
    private lateinit var tvVideoStage: TextView
    private lateinit var pbVideoProgress: ProgressBar
    private lateinit var tvVideoProgressDetail: TextView
    private lateinit var btnCancelVideo: MaterialButton
    private lateinit var cardVideoResult: MaterialCardView
    private lateinit var tvVideoResult: TextView
    private lateinit var cardVideoPreview: MaterialCardView
    private lateinit var videoView: VideoView
    private lateinit var tvPreviewSubtitle: TextView
    private lateinit var btnPlayPreview: MaterialButton
    private lateinit var btnOpenVideo: MaterialButton
    private lateinit var btnShareSrt: MaterialButton
    private lateinit var btnShareVideo: MaterialButton

    private val pickVideoLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            runCatching {
                requireContext().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            selectedUri = uri
            selectedName = queryDisplayName(uri) ?: "video"
            tvVideoName.text = "ویدیوی انتخاب‌شده: $selectedName"
            resetPreview()
            renderState(VideoState.current())
            renderStartEnabled()
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvVideoName = view.findViewById(R.id.tvVideoName)
        btnPickVideo = view.findViewById(R.id.btnPickVideo)
        spVideoLanguage = view.findViewById(R.id.spVideoLanguage)
        tvVideoModelStatus = view.findViewById(R.id.tvVideoModelStatus)
        btnVideoGoModels = view.findViewById(R.id.btnVideoGoModels)
        tvVideoTranslationSummary = view.findViewById(R.id.tvVideoTranslationSummary)
        btnVideoGoEngine = view.findViewById(R.id.btnVideoGoEngine)
        btnStartVideo = view.findViewById(R.id.btnStartVideo)
        cardVideoProgress = view.findViewById(R.id.cardVideoProgress)
        tvVideoStage = view.findViewById(R.id.tvVideoStage)
        pbVideoProgress = view.findViewById(R.id.pbVideoProgress)
        tvVideoProgressDetail = view.findViewById(R.id.tvVideoProgressDetail)
        btnCancelVideo = view.findViewById(R.id.btnCancelVideo)
        cardVideoResult = view.findViewById(R.id.cardVideoResult)
        tvVideoResult = view.findViewById(R.id.tvVideoResult)
        cardVideoPreview = view.findViewById(R.id.cardVideoPreview)
        videoView = view.findViewById(R.id.videoView)
        tvPreviewSubtitle = view.findViewById(R.id.tvPreviewSubtitle)
        btnPlayPreview = view.findViewById(R.id.btnPlayPreview)
        btnOpenVideo = view.findViewById(R.id.btnOpenVideo)
        btnShareSrt = view.findViewById(R.id.btnShareSrt)
        btnShareVideo = view.findViewById(R.id.btnShareVideo)

        val labels = SpeechModels.languages.map { it.persianName }
        spVideoLanguage.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            labels
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        bindingLanguage = true
        val langIndex = SpeechModels.languages.indexOfFirst { it.code == prefs.videoLanguage }
            .coerceAtLeast(0)
        spVideoLanguage.setSelection(langIndex)
        bindingLanguage = false
        spVideoLanguage.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (bindingLanguage) return
                prefs.videoLanguage = SpeechModels.languages[position].code
                refreshModelStatus()
                renderStartEnabled()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        btnPickVideo.setOnClickListener {
            if (!VideoState.current().running) {
                try {
                    pickVideoLauncher.launch(arrayOf("video/*"))
                } catch (t: Throwable) {
                    toast("باز کردن انتخاب‌گر ویدیو ممکن نشد: ${t.message ?: "نامشخص"}")
                }
            }
        }
        btnVideoGoModels.setOnClickListener { (activity as? MainActivity)?.openTab(R.id.nav_models) }
        btnVideoGoEngine.setOnClickListener { (activity as? MainActivity)?.openTab(R.id.nav_engine) }
        btnStartVideo.setOnClickListener { startProcessing() }
        btnCancelVideo.setOnClickListener {
            VideoSubtitleService.cancel(requireContext().applicationContext)
            toast("در حال لغو پردازش…")
        }
        btnPlayPreview.setOnClickListener { togglePreview() }
        btnOpenVideo.setOnClickListener { openWithExternalPlayer() }
        btnShareSrt.setOnClickListener { shareSrt() }
        btnShareVideo.setOnClickListener { shareVideo() }

        videoView.setOnPreparedListener {
            previewPrepared = true
            if (previewRequested) {
                previewRequested = false
                runCatching { videoView.start() }
                previewPlaying = true
                btnPlayPreview.text = "توقف پیش‌نمایش"
                startPreviewSync()
            }
        }
        videoView.setOnCompletionListener {
            previewPlaying = false
            btnPlayPreview.text = "پخش پیش‌نمایش"
            previewSyncJob?.cancel()
            tvPreviewSubtitle.text = ""
            tvPreviewSubtitle.visibility = View.GONE
        }
        videoView.setOnErrorListener { _, what, extra ->
            previewPlaying = false
            previewRequested = false
            previewPrepared = false
            btnPlayPreview.text = "پخش پیش‌نمایش"
            toast("پخش‌کنندهٔ داخلی این فرمت را پخش نکرد (خطای $what/$extra). می‌توانید «پخش با برنامهٔ دیگر» را بزنید.")
            true
        }

        savedInstanceState?.getString(STATE_URI)?.let { uriText ->
            selectedUri = Uri.parse(uriText)
            selectedName = savedInstanceState.getString(STATE_NAME).orEmpty().ifBlank { "video" }
            tvVideoName.text = "ویدیوی انتخاب‌شده: $selectedName"
        }

        VideoState.liveData.observe(viewLifecycleOwner) { state ->
            currentState = state
            renderState(state)
        }
        refreshModelStatus()
        renderState(currentState)
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        refreshModelStatus()
        renderState(VideoState.current())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        selectedUri?.let { outState.putString(STATE_URI, it.toString()) }
        outState.putString(STATE_NAME, selectedName)
    }

    override fun onDestroyView() {
        resetPreview()
        super.onDestroyView()
    }

    // ---------------------------------------------------------------- state / rendering

    private fun refreshModelStatus() {
        val context = context ?: return
        val appContext = requireContext().applicationContext
        val lang = prefs.videoLanguage
        val installed = SpeechModels.forLanguage(lang).filter {
            SpeechModelManager.isInstalled(appContext, it)
        }
        if (installed.isEmpty()) {
            val suggestion = SpeechModels.defaultForLanguage(lang)
            tvVideoModelStatus.text = "مدل صوتی ${SpeechModels.persianName(lang)} نصب نیست. " +
                "از بخش «مدل‌ها» مدل ${suggestion?.title ?: "زبانی"} را دانلود کنید."
            tvVideoModelStatus.setTextColor(ContextCompat.getColor(context, R.color.error))
            btnVideoGoModels.visibility = View.VISIBLE
        } else {
            val chosen = installed.firstOrNull { it.id == prefs.speechModelId } ?: installed.first()
            tvVideoModelStatus.text = "مدل صوتی آماده: ${chosen.title}"
            tvVideoModelStatus.setTextColor(ContextCompat.getColor(context, R.color.success))
            btnVideoGoModels.visibility = View.GONE
        }
        tvVideoTranslationSummary.text = if (prefs.translationMode == TranslationMode.OFFLINE) {
            "روش ترجمه: آفلاین (${prefs.selectedTranslationTitle} روی گوشی)"
        } else {
            "روش ترجمه: آنلاین — ${prefs.onlineProvider.title}"
        }
    }

    private fun renderStartEnabled() {
        val context = context ?: return
        val running = currentState.running
        val lang = prefs.videoLanguage
        val modelReady = SpeechModels.forLanguage(lang).any {
            SpeechModelManager.isInstalled(requireContext().applicationContext, it)
        }
        btnPickVideo.isEnabled = !running
        spVideoLanguage.isEnabled = !running
        btnStartVideo.isEnabled = !running && selectedUri != null && modelReady
        btnStartVideo.alpha = if (btnStartVideo.isEnabled) 1f else 0.45f
    }

    private fun renderState(state: VideoTaskState) {
        val context = context ?: return

        if (!state.running && state.videoUri.isNotBlank() &&
            (selectedUri == null || (state.stage == VideoStage.DONE && state.videoName.isNotBlank() && selectedName != state.videoName))
        ) {
            // After switching tabs, restore the last processed video so preview/share still work.
            if (selectedUri == null) {
                selectedUri = Uri.parse(state.videoUri)
                selectedName = state.videoName.ifBlank { "video" }
                tvVideoName.text = "ویدیوی انتخاب‌شده: $selectedName"
            }
        }

        val showProgress = state.running || state.stage == VideoStage.ERROR || state.stage == VideoStage.CANCELLED
        cardVideoProgress.visibility = if (showProgress) View.VISIBLE else View.GONE
        val stageLabel = when (state.stage) {
            VideoStage.IDLE -> "آماده"
            VideoStage.PREPARING -> "آماده‌سازی مدل صوتی"
            VideoStage.TRANSCRIBING -> "تشخیص گفتار ویدیو"
            VideoStage.TRANSLATING -> "ترجمه به فارسی"
            VideoStage.SAVING -> "ذخیرهٔ زیرنویس"
            VideoStage.DONE -> "انجام شد"
            VideoStage.ERROR -> "خطا در پردازش"
            VideoStage.CANCELLED -> "لغو شد"
        }
        tvVideoStage.text = stageLabel
        pbVideoProgress.progress = state.progress.coerceIn(0, 100)
        tvVideoProgressDetail.text = state.detail
        btnCancelVideo.visibility = if (state.running) View.VISIBLE else View.GONE
        btnCancelVideo.isEnabled = state.running

        val done = state.stage == VideoStage.DONE && state.outputName.isNotBlank()
        cardVideoResult.visibility = if (done) View.VISIBLE else View.GONE
        cardVideoPreview.visibility = if (done) View.VISIBLE else View.GONE
        if (done) {
            tvVideoResult.text = buildString {
                append("فایل زیرنویس فارسی: ")
                append(state.outputPath)
                append("\nتعداد جمله‌ها: ")
                append(state.cues.size)
                append("\nبا دکمهٔ «پخش پیش‌نمایش» ویدیو را داخل برنامه همراه با زیرنویس فارسی ببینید.")
            }
            if (lastResultName != state.outputName) {
                resetPreview()
                lastResultName = state.outputName
            }
            val hasCues = state.cues.isNotEmpty()
            btnPlayPreview.isEnabled = hasCues
            btnPlayPreview.alpha = if (hasCues) 1f else 0.45f
        } else if (state.running) {
            if (lastResultName.isNotBlank()) {
                resetPreview()
                lastResultName = ""
            }
        }
        renderStartEnabled()
    }

    // ---------------------------------------------------------------- actions

    private fun startProcessing() {
        val uri = selectedUri
        if (uri == null) {
            toast("اول یک ویدیو از حافظهٔ گوشی انتخاب کنید.")
            return
        }
        val appContext = requireContext().applicationContext
        val lang = prefs.videoLanguage
        val ready = SpeechModels.forLanguage(lang).any { SpeechModelManager.isInstalled(appContext, it) }
        if (!ready) {
            val suggestion = SpeechModels.defaultForLanguage(lang)
            toast("مدل صوتی ${SpeechModels.persianName(lang)} نصب نیست؛ آن را از بخش «مدل‌ها» دانلود کنید.")
            Toast.makeText(
                requireContext(),
                suggestion?.title ?: "",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val name = selectedName.ifBlank { queryDisplayName(uri) ?: "video" }
        resetPreview()
        try {
            VideoSubtitleService.start(appContext, uri, name, lang)
        } catch (t: Throwable) {
            toast("شروع پردازش ویدیو ممکن نشد: ${t.message ?: "نامشخص"}")
        }
    }

    private fun togglePreview() {
        val state = currentState
        if (state.stage != VideoStage.DONE || state.cues.isEmpty() || state.videoUri.isBlank()) return
        if (previewPlaying) {
            runCatching { videoView.pause() }
            previewPlaying = false
            previewSyncJob?.cancel()
            btnPlayPreview.text = "ادامهٔ پیش‌نمایش"
            return
        }
        if (previewPrepared && !videoView.isPlaying && videoView.currentPosition in 1 until videoView.duration) {
            runCatching { videoView.start() }
            previewPlaying = true
            btnPlayPreview.text = "توقف پیش‌نمایش"
            startPreviewSync()
            return
        }
        previewPrepared = false
        previewRequested = true
        try {
            videoView.setVideoURI(Uri.parse(state.videoUri))
        } catch (t: Throwable) {
            previewRequested = false
            previewPrepared = false
            toast("پخش پیش‌نمایش ممکن نشد: ${t.message ?: "نامشخص"}")
        }
    }

    private fun startPreviewSync() {
        previewSyncJob?.cancel()
        previewSyncJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive && previewPlaying) {
                val position = runCatching { videoView.currentPosition }.getOrDefault(0).toLong()
                val cue = currentState.cues.firstOrNull {
                    position >= it.startMs && position < it.endMs
                }
                if (cue != null) {
                    tvPreviewSubtitle.text = cue.text
                    tvPreviewSubtitle.visibility = View.VISIBLE
                } else {
                    tvPreviewSubtitle.text = ""
                    tvPreviewSubtitle.visibility = View.GONE
                }
                delay(100)
            }
        }
    }

    private fun resetPreview() {
        previewSyncJob?.cancel()
        previewSyncJob = null
        previewPlaying = false
        previewPrepared = false
        previewRequested = false
        if (::videoView.isInitialized) {
            runCatching { videoView.stopPlayback() }
        }
        if (::tvPreviewSubtitle.isInitialized) {
            tvPreviewSubtitle.text = ""
            tvPreviewSubtitle.visibility = View.GONE
        }
        if (::btnPlayPreview.isInitialized) {
            btnPlayPreview.text = "پخش پیش‌نمایش"
        }
    }

    private fun openWithExternalPlayer() {
        val uri = currentState.videoUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: selectedUri
        if (uri == null) {
            toast("ویدیویی انتخاب نشده است.")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "پخش ویدیو با برنامهٔ دیگر"))
        } catch (t: Throwable) {
            toast("برنامهٔ پخش‌کنندهٔ ویدیو روی گوشی پیدا نشد.")
        }
    }

    private fun shareSrt() {
        val state = currentState
        if (state.outputUri.isBlank()) {
            toast("اول زیرنویس ساخته شود.")
            return
        }
        try {
            val uri = Uri.parse(state.outputUri)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, state.outputName)
                putExtra(Intent.EXTRA_TEXT, "زیرنویس فارسی ${state.outputName}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "اشتراک‌گذاری فایل زیرنویس"))
        } catch (t: Throwable) {
            toast("اشتراک‌گذاری زیرنویس ممکن نشد: ${t.message ?: "نامشخص"}")
        }
    }

    private fun shareVideo() {
        val state = currentState
        val uri = state.videoUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: selectedUri
        if (uri == null) {
            toast("ویدیویی انتخاب نشده است.")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "video/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "اشتراک‌گذاری ویدیو"))
        } catch (t: Throwable) {
            toast("اشتراک‌گذاری ویدیو ممکن نشد: ${t.message ?: "نامشخص"}")
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        val context = context ?: return null
        var name: String? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) name = cursor.getString(index)
                }
            }
        }
        return name ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun toast(message: String) {
        val context = context ?: return
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val STATE_URI = "video_selected_uri"
        private const val STATE_NAME = "video_selected_name"
    }
}
