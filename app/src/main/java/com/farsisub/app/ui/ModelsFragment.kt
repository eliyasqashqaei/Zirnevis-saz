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
    private lateinit var foxletModelsContainer: LinearLayout
    private lateinit var tvFoxletSupport: TextView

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
        foxletModelsContainer = view.findViewById(R.id.foxletModelsContainer)
        tvFoxletSupport = view.findViewById(R.id.tvFoxletSupport)
        tvDownloadFolder = view.findViewById(R.id.tvDownloadFolder)
        btnCopyFolderPath = view.findViewById(R.id.btnCopyFolderPath)
        btnScanFolder = view.findViewById(R.id.btnScanFolder)
        btnPickFolder = view.findViewById(R.id.btnPickFolder)
        rgOfflineEngine = view.findViewById(R.id.rgOfflineEngine)
        rbEngineMlkit = view.findViewById(R.id.rbEngineMlkit)
        rbEngineFoxlet = view.findViewById(R.id.rbEngineFoxlet)
        tvOfflineEngineNote = view.findViewById(R.id.tvOfflineEngineNote)

        val folder = SpeechModelManager.downloadFolder(requireContext().applicationContext)
        tvDownloadFolder.text = folder.absolutePath
        btnCopyFolderPath.setOnClickListener { copyText("مسیر پوشه", folder.absolutePath) }
        btnScanFolder.setOnClickListener { scanAppFolder() }
        btnPickFolder.setOnClickListener { runCatching { pickFolderLauncher.launch(null) } }

        rbEngineFoxlet.isEnabled = FoxletManager.isSupported()
        rbEngineFoxlet.alpha = if (FoxletManager.isSupported()) 1f else 0.4f
        if (prefs.offlineTranslationEngine == OfflineTranslationEngine.FOXLET && FoxletManager.isSupported()) {
            rbEngineFoxlet.isChecked = true
        } else {
            rbEngineMlkit.isChecked = true
        }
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
        viewLifecycleOwner.lifecycleScope.launch {
            if (!FoxletManager.isSupported()) return@launch
            val appContext = requireContext().applicationContext
            for (language in SpeechModels.languages) {
                foxletPrepared[language.code] = runCatching {
                    withContext(Dispatchers.IO) { FoxletManager.isPrepared(appContext, language.code) }
                }.getOrDefault(false)
            }
            if (isAdded) renderAll()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        viewLifecycleOwner.lifecycleScope.launch {
            if (FoxletManager.isSupported()) {
                val appContext = requireContext().applicationContext
                for (language in SpeechModels.languages) {
                    foxletPrepared[language.code] = runCatching {
                        withContext(Dispatchers.IO) { FoxletManager.isPrepared(appContext, language.code) }
                    }.getOrDefault(false)
                }
            }
            if (isAdded) renderAll()
        }
    }

    override fun onDestroyView() {
        speechJobs.clear()
        translationJobs.clear()
        speechRows.clear()
        translationRows.clear()
        foxletJobs.clear()
        foxletRows.clear()
        foxletProgress.clear()
        foxletErrors.clear()
        foxletPrepared.clear()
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
        tvFoxletSupport.text = FoxletManager.supportNote()
        if (!FoxletManager.isSupported()) {
            val note = view?.findViewById<TextView>(R.id.tvFoxletSupport)
            note?.text = FoxletManager.supportNote() + " موتور Foxlet روی این گوشی غیرفعال است."
            return
        }
        for (language in SpeechModels.languages) {
            val root = layoutInflater.inflate(R.layout.item_foxlet_model, foxletModelsContainer, false)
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
            row.tvTitle.text = "Foxlet: ${language.persianName} ← فارسی (Bergamot)"
            row.tvDetails.text = "مدل ترجمهٔ آفلاین Foxlet/Bergamot برای ${language.persianName} به فارسی. کیفیت بالاتر از ML Kit. حجم حدود ۴۰ مگابایت. نیاز به arm64 و اندروید ۹+."
            row.btnDownload.setOnClickListener { downloadFoxletModel(language.code) }
            row.btnDelete.setOnClickListener { deleteFoxletModel(language.code) }
            foxletRows[language.code] = row
            foxletModelsContainer.addView(root)
        }
    }

    private fun downloadFoxletModel(languageCode: String) {
        if (foxletJobs[languageCode]?.isActive == true) return
        foxletErrors.remove(languageCode)
        foxletProgress.remove(languageCode)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                FoxletManager.prepare(appContext, languageCode) { downloaded, total, percent ->
                    val text = if (percent >= 0 && total > 0) {
                        val dMb = downloaded / (1024 * 1024)
                        val tMb = total / (1024 * 1024)
                        "${persianDigits(percent)}٪ — ${persianDigits(dMb.toInt())} از ${persianDigits(tMb.toInt())} مگابایت"
                    } else {
                        "${persianDigits((downloaded / (1024 * 1024)).toInt())} مگابایت"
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
            } catch (t: Throwable) {
                Result.failure(t)
            }
            foxletJobs.remove(languageCode)
            if (!isAdded) return@launch
            foxletProgress.remove(languageCode)
            result.onSuccess {
                foxletPrepared[languageCode] = true
                renderFoxletRow(languageCode)
                Toast.makeText(
                    requireContext(),
                    "مدل Foxlet برای ${SpeechModels.persianName(languageCode)} آماده است.",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { error ->
                foxletErrors[languageCode] = error.message ?: "آماده‌سازی Foxlet ناموفق بود."
                renderFoxletRow(languageCode)
            }
        }
        foxletJobs[languageCode] = job
        renderFoxletRow(languageCode)
        job.start()
    }

    private fun deleteFoxletModel(languageCode: String) {
        val context = context ?: return
        if (foxletJobs[languageCode]?.isActive == true) return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    FoxletManager.delete(appContext, languageCode)
                }
            } catch (t: Throwable) {
                foxletErrors[languageCode] = t.message ?: "حذف ناموفق بود."
            }
            if (!isAdded) return@launch
            foxletErrors.remove(languageCode)
            foxletProgress.remove(languageCode)
            foxletPrepared[languageCode] = false
            renderFoxletRow(languageCode)
            Toast.makeText(requireContext(), "مدل Foxlet حذف شد.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderFoxletRow(languageCode: String) {
        val row = foxletRows[languageCode] ?: return
        val context = context ?: return
        val isSupported = FoxletManager.isSupported()
        val prepared = isSupported && (foxletPrepared[languageCode] == true)
        val busy = foxletJobs[languageCode]?.isActive == true
        val progressText = foxletProgress[languageCode]
        val error = foxletErrors[languageCode]
        row.tvStatus.text = when {
            !isSupported -> "روی این گوشی پشتیبانی نمی‌شود (arm64 + اندروید ۹+ لازم است)."
            busy -> "در حال آماده‌سازی…"
            error != null -> "خطا: $error"
            prepared -> "آماده است (Foxlet)"
            else -> "آماده نیست — برای استفاده از موتور Foxlet باید این مدل را آماده کنید."
        }
        row.tvStatus.setTextColor(
            if (prepared) android.graphics.Color.parseColor("#4CAF50") else android.graphics.Color.GRAY
        )
        row.progress.visibility = if (busy && progressText != null) View.VISIBLE else View.GONE
        row.tvProgress.visibility = if (busy && progressText != null) View.VISIBLE else View.GONE
        if (busy && progressText != null) row.tvProgress.text = progressText
        row.btnDelete.visibility = if (prepared && !busy) View.VISIBLE else View.GONE
        row.btnDownload.isEnabled = !busy && isSupported
    }

    private fun renderSpeechRow(model: SpeechModel) {
        val row = speechRows[model.id] ?: return
        val context = context ?: return
        val appContext = requireContext().applicationContext
        val installed = SpeechModelManager.isInstalled(appContext, model)
        val busy = speechJobs[model.id]?.isActive == true
        val selected = prefs.speechModelId == model.id
        val progressText = speechProgress[model.id]
        val error = speechErrors[model.id]
        row.tvStatus.text = when {
            busy && progressText != null -> "در حال دانلود…"
            error != null -> "خطا: $error"
            installed -> if (selected) "انتخاب شده" else "آماده است"
            model.isBundled -> "داخل APK — آماده"
            else -> "دانلود نشده"
        }
        row.progress.visibility = if (busy && progressText != null) View.VISIBLE else View.GONE
        row.tvProgress.visibility = if (busy && progressText != null) View.VISIBLE else View.GONE
        if (busy && progressText != null) row.tvProgress.text = progressText
        row.btnSelect.isEnabled = installed && !busy
        row.btnDownload.isEnabled = !busy && !(model.isBundled && installed)
        row.btnDelete.visibility = if (!model.isBundled && installed && !busy) View.VISIBLE else View.GONE
        row.root.strokeColor = if (selected) android.graphics.Color.parseColor("#E53935") else android.graphics.Color.parseColor("#333333")
    }

    private fun renderTranslationRow(languageCode: String) {
        val row = translationRows[languageCode] ?: return
        val downloaded = prefs.isTranslationModelDownloaded(languageCode)
        val busy = translationJobs[languageCode]?.isActive == true
        val error = translationErrors[languageCode]
        row.tvStatus.text = when {
            busy -> "در حال دانلود…"
            error != null -> "خطا: $error"
            downloaded -> "آماده است (ML Kit)"
            else -> "دانلود نشده"
        }
        row.btnDownload.isEnabled = !busy
    }

    private fun renderAll() {
        tvSelectedSpeechModel.text = "مدل صوتی انتخاب‌شده: ${SpeechModels.byId(prefs.speechModelId).title}"
        for (model in SpeechModels.all) renderSpeechRow(model)
        for (language in SpeechModels.languages) {
            renderTranslationRow(language.code)
            renderFoxletRow(language.code)
        }
        updateOfflineEngineViews()
    }

    private fun updateOfflineEngineViews() {
        val engine = prefs.offlineTranslationEngine
        tvOfflineEngineNote.text = when (engine) {
            OfflineTranslationEngine.MLKIT ->
                "ML Kit: سبک، روی همهٔ گوشی‌ها، به سرویس‌های Google Play نیاز دارد."
            OfflineTranslationEngine.FOXLET ->
                "Foxlet/Bergamot: کیفیت بالاتر، فقط arm64 و اندروید ۹+. " + FoxletManager.supportNote()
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
