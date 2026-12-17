package com.farsisub.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.SpeechModel
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.translate.FoxletManager
import com.farsisub.app.translate.OfflineTranslationEngine
import com.farsisub.app.translate.TranslationManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ModelsFragment : Fragment(R.layout.fragment_models) {

    private lateinit var prefs: Prefs
    private lateinit var tvSelectedSpeechModel: TextView
    private lateinit var speechContainer: LinearLayout
    private lateinit var translationContainer: LinearLayout
    private lateinit var tvDownloadFolder: TextView
    private lateinit var btnCopyFolderPath: MaterialButton
    private lateinit var btnScanFolder: MaterialButton
    private lateinit var btnPickFolder: MaterialButton
    private lateinit var rgOfflineEngine: RadioGroup
    private lateinit var rbEngineMlkit: android.widget.RadioButton
    private lateinit var rbEngineFoxlet: android.widget.RadioButton
    private lateinit var tvOfflineEngineNote: TextView
    private lateinit var tvFoxletSupport: TextView
    private lateinit var foxletContainer: LinearLayout

    private var pendingImportModelId: String? = null

    private val importFileLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val modelId = pendingImportModelId
            pendingImportModelId = null
            if (uri != null && modelId != null) {
                importSpeechModelFromUri(SpeechModels.byId(modelId), uri)
            }
        }

    private val pickFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) scanTree(uri)
        }

    private data class SpeechRow(
        val root: MaterialCardView,
        val tvTitle: TextView,
        val tvDetails: TextView,
        val tvLink: TextView,
        val tvStatus: TextView,
        val progress: ProgressBar,
        val tvProgress: TextView,
        val btnCopyLink: MaterialButton,
        val btnImport: MaterialButton,
        val btnSelect: MaterialButton,
        val btnDownload: MaterialButton,
        val btnDelete: MaterialButton
    )

    private data class TranslationRow(
        val root: MaterialCardView,
        val tvTitle: TextView,
        val tvDetails: TextView,
        val tvStatus: TextView,
        val btnDownload: MaterialButton
    )

    private data class FoxletRow(
        val root: MaterialCardView,
        val tvTitle: TextView,
        val tvDetails: TextView,
        val tvStatus: TextView,
        val progress: ProgressBar,
        val tvProgress: TextView,
        val btnDownload: MaterialButton,
        val btnDelete: MaterialButton
    )

    private val speechRows = mutableMapOf<String, SpeechRow>()
    private val speechJobs = mutableMapOf<String, Job>()
    private val speechProgress = mutableMapOf<String, String>()
    private val speechErrors = mutableMapOf<String, String>()

    private val translationRows = mutableMapOf<String, TranslationRow>()
    private val translationJobs = mutableMapOf<String, Job>()
    private val translationErrors = mutableMapOf<String, String>()

    private val foxletRows = mutableMapOf<String, FoxletRow>()
    private val foxletJobs = mutableMapOf<String, Job>()
    private val foxletProgress = mutableMapOf<String, String>()
    private val foxletErrors = mutableMapOf<String, String>()
    private val foxletPrepared = mutableMapOf<String, Boolean>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvSelectedSpeechModel = view.findViewById(R.id.tvSelectedSpeechModel)
        speechContainer = view.findViewById(R.id.speechModelsContainer)
        translationContainer = view.findViewById(R.id.translationModelsContainer)
        tvDownloadFolder = view.findViewById(R.id.tvDownloadFolder)
        btnCopyFolderPath = view.findViewById(R.id.btnCopyFolderPath)
        btnScanFolder = view.findViewById(R.id.btnScanFolder)
        btnPickFolder = view.findViewById(R.id.btnPickFolder)
        rgOfflineEngine = view.findViewById(R.id.rgOfflineEngine)
        rbEngineMlkit = view.findViewById(R.id.rbEngineMlkit)
        rbEngineFoxlet = view.findViewById(R.id.rbEngineFoxlet)
        tvOfflineEngineNote = view.findViewById(R.id.tvOfflineEngineNote)
        tvFoxletSupport = view.findViewById(R.id.tvFoxletSupport)
        foxletContainer = view.findViewById(R.id.foxletModelsContainer)

        val folder = SpeechModelManager.downloadFolder(requireContext().applicationContext)
        tvDownloadFolder.text = folder.absolutePath
        btnCopyFolderPath.setOnClickListener { copyText("مسیر پوشه", folder.absolutePath) }
        btnScanFolder.setOnClickListener { scanAppFolder() }
        btnPickFolder.setOnClickListener { runCatching { pickFolderLauncher.launch(null) } }

        rbEngineFoxlet.isEnabled = FoxletManager.isSupported()
        rbEngineFoxlet.alpha = if (rbEngineFoxlet.isEnabled) 1f else 0.5f
        rgOfflineEngine.setOnCheckedChangeListener { _, checkedId ->
            val engine = if (checkedId == R.id.rbEngineFoxlet) {
                OfflineTranslationEngine.FOXLET
            } else {
                OfflineTranslationEngine.MLKIT
            }
            prefs.offlineTranslationEngine = engine
            updateOfflineEngineViews()
            Toast.makeText(requireContext(), "موتور ترجمهٔ آفلاین: ${engine.title}", Toast.LENGTH_SHORT).show()
        }

        buildSpeechRows()
        buildTranslationRows()
        buildFoxletRows()
        updateOfflineEngineViews()
        renderAll()
        refreshFoxletStatuses()
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        renderAll()
        refreshFoxletStatuses()
    }

    override fun onDestroyView() {
        speechJobs.clear()
        translationJobs.clear()
        foxletJobs.clear()
        speechRows.clear()
        translationRows.clear()
        foxletRows.clear()
        super.onDestroyView()
    }

    private fun buildSpeechRows() {
        for (model in SpeechModels.all) {
            val root = layoutInflater.inflate(R.layout.item_speech_model, speechContainer, false)
                as MaterialCardView
            val row = SpeechRow(
                root = root,
                tvTitle = root.findViewById(R.id.tvModelTitle),
                tvDetails = root.findViewById(R.id.tvModelDetails),
                tvLink = root.findViewById(R.id.tvModelLink),
                tvStatus = root.findViewById(R.id.tvModelStatus),
                progress = root.findViewById(R.id.pbModelProgress),
                tvProgress = root.findViewById(R.id.tvModelProgressText),
                btnCopyLink = root.findViewById(R.id.btnModelCopyLink),
                btnImport = root.findViewById(R.id.btnModelImport),
                btnSelect = root.findViewById(R.id.btnModelSelect),
                btnDownload = root.findViewById(R.id.btnModelDownload),
                btnDelete = root.findViewById(R.id.btnModelDelete)
            )
            row.tvTitle.text = model.title
            row.tvDetails.text = "${model.description}\nحجم: ${model.sizeLabel} — زبان: ${SpeechModels.persianName(model.languageCode)} — موتور: ${model.engine.title}"
            val link = model.downloadUrl
            row.tvLink.text = link ?: "این مدل داخل APK است."
            row.tvLink.visibility = if (link != null) View.VISIBLE else View.GONE
            row.btnCopyLink.isEnabled = link != null
            row.btnCopyLink.setOnClickListener {
                if (link != null) copyText("لینک دانلود", link)
            }
            row.btnImport.visibility = if (model.isBundled) View.GONE else View.VISIBLE
            row.btnImport.setOnClickListener {
                pendingImportModelId = model.id
                runCatching { importFileLauncher.launch(arrayOf("*/*")) }
            }
            row.btnSelect.setOnClickListener { selectSpeechModel(model) }
            row.btnDownload.setOnClickListener { downloadSpeechModel(model) }
            row.btnDelete.setOnClickListener { deleteSpeechModel(model) }
            speechRows[model.id] = row
            speechContainer.addView(root)
        }
    }

    private fun buildTranslationRows() {
        for (language in SpeechModels.languages) {
            val root = layoutInflater.inflate(R.layout.item_translation_model, translationContainer, false)
                as MaterialCardView
            val row = TranslationRow(
                root = root,
                tvTitle = root.findViewById(R.id.tvModelTitle),
                tvDetails = root.findViewById(R.id.tvModelDetails),
                tvStatus = root.findViewById(R.id.tvModelStatus),
                btnDownload = root.findViewById(R.id.btnModelDownload)
            )
            row.tvTitle.text = "ترجمهٔ آفلاین ${language.persianName} ← فارسی (ML Kit)"
            row.tvDetails.text = "مدل ترجمهٔ متن ${language.persianName} به فارسی روی گوشی. حجم حدود ۳۰ مگابایت؛ یک‌بار با اینترنت دانلود می‌شود و بعد از آن آفلاین کار می‌کند."
            row.btnDownload.setOnClickListener { downloadTranslationModel(language.code) }
            translationRows[language.code] = row
            translationContainer.addView(root)
        }
    }

    private fun buildFoxletRows() {
        for (language in SpeechModels.languages) {
            if (language.code == "fa") continue
            val root = layoutInflater.inflate(R.layout.item_foxlet_model, foxletContainer, false)
                as MaterialCardView
            val row = FoxletRow(
                root = root,
                tvTitle = root.findViewById(R.id.tvModelTitle),
                tvDetails = root.findViewById(R.id.tvModelDetails),
                tvStatus = root.findViewById(R.id.tvModelStatus),
                progress = root.findViewById(R.id.pbModelProgress),
                tvProgress = root.findViewById(R.id.tvModelProgressText),
                btnDownload = root.findViewById(R.id.btnModelDownload),
                btnDelete = root.findViewById(R.id.btnModelDelete)
            )
            row.tvTitle.text = "ترجمهٔ Foxlet ${language.persianName} ← فارسی (Mozilla Bergamot)"
            row.tvDetails.text = if (language.code == "en") {
                "مدل en→fa موزیلای فایرفاکس؛ حجم حدود ۲۲ مگابایت. کیفیت بالاتر از ML Kit و کاملاً آفلاین پس از دانلود."
            } else {
                "دو مدل ${language.englishName}→English و English→فارسی (حدود ۶۰ تا ۸۰ مگابایت). ترجمه از مسیر انگلیسی انجام می‌شود."
            }
            row.btnDownload.setOnClickListener { prepareFoxlet(language.code) }
            row.btnDelete.setOnClickListener { deleteFoxlet(language.code) }
            foxletRows[language.code] = row
            foxletContainer.addView(root)
        }
    }

    private fun updateOfflineEngineViews() {
        val engine = prefs.offlineTranslationEngine
        rgOfflineEngine.check(
            if (engine == OfflineTranslationEngine.FOXLET) R.id.rbEngineFoxlet else R.id.rbEngineMlkit
        )
        tvOfflineEngineNote.text = when (engine) {
            OfflineTranslationEngine.MLKIT ->
                "ML Kit روی همهٔ گوشی‌های اندروید ۹+ کار می‌کند و هر زبان حدود ۳۰ مگابایت مدل دارد. کیفیت آن برای جمله‌های کوتاه متوسط است."
            OfflineTranslationEngine.FOXLET ->
                "Foxlet از مدل‌های موزیلای فایرفاکس استفاده می‌کند و کیفیت ترجمهٔ بالاتری دارد. ${FoxletManager.supportNote()} ${FoxletManager.modelDirectoryNote()}"
        }
        tvFoxletSupport.text = "این موتور جایگزین ML Kit است. ${FoxletManager.supportNote()} مدل‌ها را از همین بخش آماده کنید؛ Foxlet دانلود را با ادامهٔ خودکار انجام می‌دهد."
    }

    private fun renderAll() {
        val context = context ?: return
        val selected = SpeechModels.byId(prefs.speechModelId)
        val ready = SpeechModelManager.isInstalled(requireContext().applicationContext, selected)
        tvSelectedSpeechModel.text = buildString {
            append("مدل صوتی انتخاب‌شده برای حالت زنده و مستقل:\n")
            append(selected.title)
            append("\nزبان: ")
            append(SpeechModels.persianName(selected.languageCode))
            append(" — موتور: ")
            append(selected.engine.title)
            append(" — وضعیت: ")
            append(if (ready) "آماده" else "آماده نشده؛ دکمهٔ آماده‌سازی/دانلود یا انتخاب فایل را بزنید")
            append("\nموتور ترجمهٔ آفلاین: ")
            append(prefs.offlineTranslationEngine.title)
        }
        tvSelectedSpeechModel.setTextColor(
            ContextCompat.getColor(context, if (ready) R.color.textPrimary else R.color.error)
        )
        tvDownloadFolder.text = SpeechModelManager.downloadFolder(requireContext().applicationContext).absolutePath
        for (model in SpeechModels.all) renderSpeechRow(model)
        for (language in SpeechModels.languages) renderTranslationRow(language.code)
        for (language in SpeechModels.languages) {
            if (language.code != "fa") renderFoxletRow(language.code)
        }
    }

    private fun renderSpeechRow(model: SpeechModel) {
        val context = context ?: return
        val row = speechRows[model.id] ?: return
        val installed = SpeechModelManager.isInstalled(requireContext().applicationContext, model)
        val selected = prefs.speechModelId == model.id
        val downloading = speechJobs[model.id] != null

        row.root.strokeWidth = dp(if (selected) 2 else 1)
        row.root.strokeColor = ContextCompat.getColor(
            context,
            if (selected) R.color.accentRed else R.color.stroke
        )

        if (downloading) {
            row.tvStatus.text = when {
                model.isBundled -> "در حال آماده‌سازی مدل از داخل APK…"
                speechProgress[model.id] != null -> "در حال دانلود/ورود مدل…"
                else -> "در حال آماده‌سازی…"
            }
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.warning))
            row.progress.visibility = View.VISIBLE
            row.progress.isIndeterminate = model.isBundled
            speechProgress[model.id]?.let { row.tvProgress.text = it }
            row.tvProgress.visibility = if (speechProgress[model.id] != null) View.VISIBLE else View.GONE
            row.btnSelect.isEnabled = false
            row.btnDownload.isEnabled = false
            row.btnDelete.isEnabled = false
            row.btnImport.isEnabled = false
            return
        }

        row.progress.visibility = View.GONE
        row.progress.isIndeterminate = false
        row.btnImport.isEnabled = true
        val error = speechErrors[model.id]
        if (error != null) {
            row.tvProgress.text = "خطا: $error"
            row.tvProgress.visibility = View.VISIBLE
        } else {
            row.tvProgress.visibility = View.GONE
        }

        when {
            installed && selected -> {
                row.tvStatus.text = "وضعیت: آماده و انتخاب‌شده برای حالت زنده."
                row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.success))
            }
            installed -> {
                row.tvStatus.text = "وضعیت: آماده (دانلود یا استخراج شده)."
                row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.success))
            }
            model.isBundled -> {
                row.tvStatus.text = "وضعیت: داخل APK است؛ با اولین شروع یا دکمهٔ «آماده‌سازی» باز می‌شود."
                row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.primary))
            }
            else -> {
                row.tvStatus.text = "وضعیت: دانلود نشده (${model.sizeLabel}). اگر دانلود قطع شد، لینک را کپی کنید و با ADM دانلود کنید یا «انتخاب فایل» را بزنید."
                row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.textSecondary))
            }
        }

        row.btnSelect.visibility = if (installed) View.VISIBLE else View.GONE
        row.btnSelect.isEnabled = installed && !selected
        row.btnSelect.text = if (selected) "انتخاب‌شده" else "انتخاب"
        row.btnSelect.alpha = if (row.btnSelect.isEnabled) 1f else 0.55f

        if (model.isBundled) {
            row.btnDownload.visibility = View.VISIBLE
            row.btnDownload.isEnabled = true
            row.btnDownload.text = if (installed) "آماده‌سازی دوباره از APK" else "آماده‌سازی از داخل APK"
            row.btnDelete.visibility = View.GONE
        } else if (installed) {
            row.btnDownload.visibility = View.GONE
            row.btnDelete.visibility = View.VISIBLE
            row.btnDelete.isEnabled = true
        } else {
            row.btnDownload.visibility = View.VISIBLE
            row.btnDownload.isEnabled = true
            row.btnDownload.text = "دانلود (${model.sizeLabel})"
            row.btnDelete.visibility = View.GONE
        }
    }

    private fun renderTranslationRow(languageCode: String) {
        val context = context ?: return
        val row = translationRows[languageCode] ?: return
        val downloaded = prefs.isTranslationModelDownloaded(languageCode)
        val downloading = translationJobs[languageCode] != null
        row.btnDownload.isEnabled = !downloading
        if (downloading) {
            row.tvStatus.text = "در حال دانلود مدل ترجمه (ممکن است چند دقیقه طول بکشد)…"
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.warning))
            row.btnDownload.text = "در حال دانلود…"
            return
        }
        val error = translationErrors[languageCode]
        if (error != null) {
            row.tvStatus.text = "خطا: $error"
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.error))
        } else if (downloaded) {
            row.tvStatus.text = "وضعیت: آماده — مدل این زبان دانلود شده است."
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.success))
        } else {
            row.tvStatus.text = "وضعیت: دانلود نشده — برای ترجمهٔ آفلاین این زبان لازم است."
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.primary))
        }
        row.btnDownload.text = if (downloaded) "بررسی / به‌روزرسانی مدل" else "دانلود مدل ترجمه"
    }

    private fun renderFoxletRow(languageCode: String) {
        val context = context ?: return
        val row = foxletRows[languageCode] ?: return
        val supported = FoxletManager.isSupported()
        val downloading = foxletJobs[languageCode] != null
        val prepared = foxletPrepared[languageCode]

        if (downloading) {
            row.tvStatus.text = "در حال آماده‌سازی مدل Foxlet…"
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.warning))
            row.progress.visibility = View.VISIBLE
            row.progress.isIndeterminate = foxletProgress[languageCode] == null
            foxletProgress[languageCode]?.let {
                row.tvProgress.text = it
                row.tvProgress.visibility = View.VISIBLE
            }
            row.btnDownload.isEnabled = false
            row.btnDelete.isEnabled = false
            return
        }

        row.progress.visibility = View.GONE
        row.progress.isIndeterminate = false
        row.btnDownload.isEnabled = supported
        val error = foxletErrors[languageCode]
        if (error != null) {
            row.tvStatus.text = "خطا: $error"
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.error))
            row.tvProgress.visibility = View.GONE
        } else if (!supported) {
            row.tvStatus.text = "روی این گوشی پشتیبانی نمی‌شود."
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.error))
            row.tvProgress.visibility = View.GONE
        } else if (prepared == true) {
            row.tvStatus.text = "وضعیت: آماده — مدل Foxlet دانلود شده است."
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.success))
            row.tvProgress.visibility = View.GONE
        } else if (prepared == null) {
            row.tvStatus.text = "در حال بررسی وضعیت مدل…"
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.textSecondary))
            row.tvProgress.visibility = View.GONE
        } else {
            row.tvStatus.text = "وضعیت: آماده نشده — برای استفاده از ترجمهٔ Foxlet این مدل را آماده کنید."
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.primary))
            row.tvProgress.visibility = View.GONE
        }
        row.btnDownload.text = if (prepared == true) "بررسی / آماده‌سازی دوباره" else "آماده‌سازی و دانلود مدل Foxlet"
        row.btnDelete.visibility = if (prepared == true) View.VISIBLE else View.GONE
        row.btnDelete.isEnabled = supported
    }

    private fun refreshFoxletStatuses() {
        if (!FoxletManager.isSupported()) {
            for (language in SpeechModels.languages) {
                if (language.code != "fa") {
                    foxletPrepared[language.code] = false
                    renderFoxletRow(language.code)
                }
            }
            return
        }
        val appContext = requireContext().applicationContext
        for (language in SpeechModels.languages) {
            if (language.code == "fa") continue
            viewLifecycleOwner.lifecycleScope.launch {
                val prepared = FoxletManager.isPrepared(appContext, language.code)
                foxletPrepared[language.code] = prepared
                if (isAdded) renderFoxletRow(language.code)
            }
        }
    }

    private fun prepareFoxlet(languageCode: String) {
        val context = context ?: return
        if (foxletJobs[languageCode]?.isActive == true) return
        if (!FoxletManager.isSupported()) {
            Toast.makeText(context, FoxletManager.supportNote(), Toast.LENGTH_LONG).show()
            return
        }
        foxletErrors.remove(languageCode)
        foxletProgress.remove(languageCode)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val result = FoxletManager.prepare(appContext, languageCode) { downloaded, total, percent ->
                val text = if (percent >= 0 && total > 0) {
                    val dMb = downloaded / (1024 * 1024)
                    val tMb = total / (1024 * 1024)
                    "${persianDigits(percent)}٪ — ${persianDigits(dMb.toInt())} از ${persianDigits(tMb.toInt())} مگابایت"
                } else if (downloaded > 0) {
                    "${persianDigits((downloaded / (1024 * 1024)).toInt())} مگابایت دانلود شد"
                } else {
                    "در حال آماده‌سازی مدل Foxlet…"
                }
                foxletProgress[languageCode] = text
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    val row = foxletRows[languageCode] ?: return@runOnUiThread
                    if (foxletJobs[languageCode] != null) {
                        row.progress.visibility = View.VISIBLE
                        row.progress.isIndeterminate = percent < 0
                        if (percent >= 0) row.progress.progress = percent.coerceIn(0, 100)
                        row.tvProgress.text = text
                        row.tvProgress.visibility = View.VISIBLE
                    }
                }
            }
            foxletJobs.remove(languageCode)
            if (!isAdded) return@launch
            result.onSuccess {
                foxletProgress.remove(languageCode)
                foxletPrepared[languageCode] = true
                renderFoxletRow(languageCode)
                Toast.makeText(
                    requireContext(),
                    "مدل Foxlet برای ${SpeechModels.persianName(languageCode)} آماده است.",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { error ->
                foxletProgress.remove(languageCode)
                foxletErrors[languageCode] = error.message ?: "آماده‌سازی ناموفق بود."
                renderFoxletRow(languageCode)
            }
        }
        foxletJobs[languageCode] = job
        renderFoxletRow(languageCode)
        job.start()
    }

    private fun deleteFoxlet(languageCode: String) {
        val context = context ?: return
        if (foxletJobs[languageCode]?.isActive == true) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            FoxletManager.delete(appContext, languageCode)
            foxletPrepared[languageCode] = false
            foxletErrors.remove(languageCode)
            if (isAdded) {
                renderFoxletRow(languageCode)
                Toast.makeText(context, "مدل Foxlet حذف شد.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun selectSpeechModel(model: SpeechModel) {
        val context = context ?: return
        if (!SpeechModelManager.isInstalled(requireContext().applicationContext, model)) {
            Toast.makeText(context, "اول این مدل را دانلود یا آماده کنید.", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.speechModelId = model.id
        renderAll()
        Toast.makeText(
            context,
            "مدل «${model.title}» برای حالت زنده انتخاب شد.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun downloadSpeechModel(model: SpeechModel) {
        val context = context ?: return
        if (speechJobs[model.id]?.isActive == true) return
        val appContext = requireContext().applicationContext
        if (model.isBundled && SpeechModelManager.isInstalled(appContext, model)) {
            Toast.makeText(context, "مدل کوچک انگلیسی آماده است.", Toast.LENGTH_SHORT).show()
            return
        }
        speechErrors.remove(model.id)
        speechProgress.remove(model.id)
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                if (model.isBundled) {
                    withContext(Dispatchers.IO) {
                        SpeechModelManager.ensureInstalled(appContext, model.id)
                    }
                    Result.success(Unit)
                } else {
                    SpeechModelManager.downloadModel(appContext, model) { downloaded, total, percent ->
                        val text = if (percent >= 0 && total > 0) {
                            val dMb = downloaded / (1024 * 1024)
                            val tMb = total / (1024 * 1024)
                            "${persianDigits(percent)}٪ — ${persianDigits(dMb.toInt())} از ${persianDigits(tMb.toInt())} مگابایت"
                        } else {
                            "${persianDigits((downloaded / (1024 * 1024)).toInt())} مگابایت دانلود شد"
                        }
                        speechProgress[model.id] = text
                        activity?.runOnUiThread {
                            if (!isAdded) return@runOnUiThread
                            val row = speechRows[model.id] ?: return@runOnUiThread
                            if (speechJobs[model.id] != null) {
                                row.progress.visibility = View.VISIBLE
                                row.progress.isIndeterminate = percent < 0
                                if (percent >= 0) row.progress.progress = percent.coerceIn(0, 100)
                                row.tvProgress.text = text
                                row.tvProgress.visibility = View.VISIBLE
                            }
                        }
                    }
                    Result.success(Unit)
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
            speechJobs.remove(model.id)
            if (!isAdded) return@launch
            result.onSuccess {
                speechProgress.remove(model.id)
                renderAll()
                Toast.makeText(
                    requireContext(),
                    "مدل صوتی آماده است. اگر می‌خواهید در حالت زنده استفاده شود، «انتخاب» را بزنید.",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { error ->
                speechProgress.remove(model.id)
                speechErrors[model.id] = error.message ?: "دانلود مدل ناموفق بود."
                renderAll()
            }
        }
        speechJobs[model.id] = job
        renderSpeechRow(model)
        job.start()
    }

    private fun importSpeechModelFromUri(model: SpeechModel, uri: Uri) {
        val context = context ?: return
        if (speechJobs[model.id]?.isActive == true) return
        speechErrors.remove(model.id)
        speechProgress.remove(model.id)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                withContext(Dispatchers.IO) {
                    SpeechModelManager.importFromUri(appContext, model, uri)
                }
                Result.success(Unit)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            speechJobs.remove(model.id)
            speechProgress.remove(model.id)
            if (!isAdded) return@launch
            result.onSuccess {
                renderAll()
                Toast.makeText(
                    requireContext(),
                    "فایل مدل «${model.title}» با موفقیت وارد شد.",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { error ->
                speechErrors[model.id] = error.message ?: "ورود فایل ناموفق بود."
                renderAll()
            }
        }
        speechJobs[model.id] = job
        renderSpeechRow(model)
        job.start()
    }

    private fun scanAppFolder() {
        val context = context ?: return
        val folder = SpeechModelManager.downloadFolder(requireContext().applicationContext)
        viewLifecycleOwner.lifecycleScope.launch {
            val outcomes = SpeechModelManager.scanFolder(context.applicationContext, folder)
            if (!isAdded) return@launch
            var ok = 0
            var failed = 0
            for (outcome in outcomes) {
                if (outcome.error == null) {
                    ok++
                } else {
                    failed++
                    speechErrors[outcome.model.id] = outcome.error ?: "ورود ناموفق"
                }
            }
            renderAll()
            val message = when {
                outcomes.isEmpty() -> "فایلی برای مدل‌های شناخته‌شده در این پوشه پیدا نشد. نام فایل باید مثل لینک دانلود باشد (مثلاً ${SpeechModels.byId("sherpa-en-kroko").archiveFileName})."
                failed == 0 -> "${persianDigits(ok)} مدل با موفقیت وارد شد."
                else -> "${persianDigits(ok)} مدل وارد شد و ${persianDigits(failed)} مدل خطا داد."
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun scanTree(uri: Uri) {
        val context = context ?: return
        runCatching {
            requireContext().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val root = DocumentFile.fromTreeUri(requireContext(), uri)
            if (root == null) {
                Toast.makeText(context, "خواندن پوشه ممکن نشد.", Toast.LENGTH_LONG).show()
                return@launch
            }
            var ok = 0
            var failed = 0
            var found = 0
            val appContext = requireContext().applicationContext
            for (doc in root.listFiles()) {
                if (!doc.isFile) continue
                val name = doc.name ?: continue
                val model = SpeechModelManager.matchModelForFile(name) ?: continue
                found++
                if (SpeechModelManager.isInstalled(appContext, model)) continue
                try {
                    withContext(Dispatchers.IO) {
                        SpeechModelManager.importFromUri(appContext, model, doc.uri)
                    }
                    ok++
                } catch (t: Throwable) {
                    failed++
                    speechErrors[model.id] = t.message ?: "ورود ناموفق"
                }
            }
            if (!isAdded) return@launch
            renderAll()
            val message = when {
                found == 0 -> "در این پوشه فایل ZIP یا TAR.BZ2 مربوط به مدل‌های شناخته‌شده پیدا نشد."
                failed == 0 -> "${persianDigits(ok)} مدل از پوشه وارد شد."
                else -> "${persianDigits(ok)} مدل وارد شد و ${persianDigits(failed)} مدل خطا داد."
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun deleteSpeechModel(model: SpeechModel) {
        val context = context ?: return
        if (model.isBundled) return
        if (speechJobs[model.id]?.isActive == true) return
        SpeechModelManager.delete(requireContext().applicationContext, model)
        speechErrors.remove(model.id)
        speechProgress.remove(model.id)
        if (prefs.speechModelId == model.id) {
            prefs.speechModelId = SpeechModels.DEFAULT_ID
        }
        renderAll()
        Toast.makeText(context, "مدل حذف شد.", Toast.LENGTH_SHORT).show()
    }

    private fun downloadTranslationModel(languageCode: String) {
        if (translationJobs[languageCode]?.isActive == true) return
        translationErrors.remove(languageCode)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val manager = TranslationManager(appContext)
            val result = try {
                manager.downloadOfflineModel(languageCode)
            } finally {
                manager.close()
            }
            translationJobs.remove(languageCode)
            if (!isAdded) return@launch
            result.onSuccess {
                renderTranslationRow(languageCode)
                Toast.makeText(
                    requireContext(),
                    "مدل ترجمهٔ آفلاین ${SpeechModels.persianName(languageCode)} آماده است.",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { error ->
                translationErrors[languageCode] = error.message ?: "دانلود ناموفق بود."
                renderTranslationRow(languageCode)
            }
        }
        translationJobs[languageCode] = job
        renderTranslationRow(languageCode)
        job.start()
    }

    private fun copyText(label: String, text: String) {
        val c = context ?: return
        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(c, "$label کپی شد.", Toast.LENGTH_SHORT).show()
    }

    private fun persianDigits(value: Int): String {
        val digits = "۰۱۲۳۴۵۶۷۸۹"
        return value.toString().map { ch ->
            if (ch in '0'..'9') digits[ch - '0'] else ch
        }.joinToString("")
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
