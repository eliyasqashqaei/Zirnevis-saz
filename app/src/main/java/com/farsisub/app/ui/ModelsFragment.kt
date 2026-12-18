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
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.SpeechModel
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.translate.OfflineTranslationEngine
import com.farsisub.app.translate.OnnxTranslator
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
    private lateinit var rbEngineMlkit: RadioButton
    private lateinit var rbEngineOnnx: RadioButton
    private lateinit var tvOfflineEngineNote: TextView
    private lateinit var onnxModelContainer: LinearLayout
    private lateinit var tvOnnxSupport: TextView

    private var pendingImportModelId: String? = null

    private val importFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val modelId = pendingImportModelId
            pendingImportModelId = null
            if (uri != null && modelId != null) {
                persistFolderPermission(uri)
                importSpeechModelFolder(SpeechModels.byId(modelId), uri)
            }
        }

    private val pickFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                persistFolderPermission(uri)
                scanTree(uri)
            }
        }

    private fun persistFolderPermission(uri: Uri) {
        runCatching {
            requireContext().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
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

    private data class OnnxRow(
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

    private var onnxRow: OnnxRow? = null
    private var onnxJob: Job? = null
    private var onnxReady: Boolean = false
    private var onnxError: String? = null
    @Volatile
    private var onnxProgressText: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvSelectedSpeechModel = view.findViewById(R.id.tvSelectedSpeechModel)
        speechContainer = view.findViewById(R.id.speechModelsContainer)
        translationContainer = view.findViewById(R.id.translationModelsContainer)
        onnxModelContainer = view.findViewById(R.id.onnxModelContainer)
        tvOnnxSupport = view.findViewById(R.id.tvOnnxSupport)
        tvDownloadFolder = view.findViewById(R.id.tvDownloadFolder)
        btnCopyFolderPath = view.findViewById(R.id.btnCopyFolderPath)
        btnScanFolder = view.findViewById(R.id.btnScanFolder)
        btnPickFolder = view.findViewById(R.id.btnPickFolder)
        rgOfflineEngine = view.findViewById(R.id.rgOfflineEngine)
        rbEngineMlkit = view.findViewById(R.id.rbEngineMlkit)
        rbEngineOnnx = view.findViewById(R.id.rbEngineOnnx)
        tvOfflineEngineNote = view.findViewById(R.id.tvOfflineEngineNote)

        val folder = SpeechModelManager.downloadFolder(requireContext().applicationContext)
        tvDownloadFolder.text = folder.absolutePath
        btnCopyFolderPath.setOnClickListener { copyText("مسیر پوشه", folder.absolutePath) }
        btnScanFolder.setOnClickListener { scanMainFolder() }
        btnPickFolder.setOnClickListener { runCatching { pickFolderLauncher.launch(null) } }

        if (prefs.offlineTranslationEngine == OfflineTranslationEngine.ONNX) {
            rbEngineOnnx.isChecked = true
        } else {
            rbEngineMlkit.isChecked = true
        }
        rgOfflineEngine.setOnCheckedChangeListener { _, checkedId ->
            val engine = if (checkedId == R.id.rbEngineOnnx) {
                OfflineTranslationEngine.ONNX
            } else {
                OfflineTranslationEngine.MLKIT
            }
            prefs.offlineTranslationEngine = engine
            updateOfflineEngineViews()
            Toast.makeText(requireContext(), "موتور ترجمهٔ آفلاین: ${engine.title}", Toast.LENGTH_SHORT).show()
        }

        buildSpeechRows()
        buildTranslationRows()
        buildOnnxRow()
        updateOfflineEngineViews()
        renderAll()
        refreshOnnxState()
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        renderAll()
        refreshOnnxState()
    }

    override fun onDestroyView() {
        speechJobs.clear()
        translationJobs.clear()
        speechRows.clear()
        translationRows.clear()
        speechProgress.clear()
        speechErrors.clear()
        onnxJob = null
        onnxRow = null
        onnxProgressText = null
        super.onDestroyView()
    }

    private fun refreshOnnxState() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val ready = withContext(Dispatchers.IO) { OnnxTranslator.isReady(appContext) }
            if (!isAdded) return@launch
            onnxReady = ready
            if (ready && !prefs.onnxModelDownloaded) prefs.onnxModelDownloaded = true
            if (!ready && prefs.onnxModelDownloaded) prefs.onnxModelDownloaded = false
            renderOnnxRow()
        }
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
                runCatching { importFolderLauncher.launch(null) }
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

    private fun buildOnnxRow() {
        tvOnnxSupport.text = "یک مدل M2M100 (حدود ۶۳۵ مگابایت) برای همهٔ زبان‌ها به فارسی. روی گوشی با ONNX Runtime اجرا می‌شود، به سرویس‌های Google Play نیاز ندارد و از ML Kit کندتر است. بعد از دانلود، اینترنت لازم ندارد."
        val root = layoutInflater.inflate(R.layout.item_onnx_model, onnxModelContainer, false)
            as MaterialCardView
        val row = OnnxRow(
            root = root,
            tvTitle = root.findViewById(R.id.tvModelTitle),
            tvDetails = root.findViewById(R.id.tvModelDetails),
            tvStatus = root.findViewById(R.id.tvModelStatus),
            progress = root.findViewById(R.id.pbModelProgress),
            tvProgress = root.findViewById(R.id.tvModelProgressText),
            btnDownload = root.findViewById(R.id.btnModelDownload),
            btnDelete = root.findViewById(R.id.btnModelDelete)
        )
        row.tvTitle.text = "ONNX — ترجمهٔ آفلاین M2M100 (چندزبانه ← فارسی)"
        row.tvDetails.text = "مدل ترجمهٔ عصبی M2M100 روی گوشی. انگلیسی، آلمانی، اسپانیایی، ترکی، ژاپنی و کره‌ای را به فارسی ترجمه می‌کند. حجم حدود ۶۳۵ مگابایت؛ پس از دانلود کاملاً آفلاین کار می‌کند. برای دانلود به Wi-Fi و فضای خالی کافی نیاز دارید."
        row.btnDownload.setOnClickListener { downloadOnnxModel() }
        row.btnDelete.setOnClickListener { deleteOnnxModel() }
        onnxRow = row
        onnxModelContainer.addView(root)
    }

    private fun downloadOnnxModel() {
        if (onnxJob?.isActive == true) return
        onnxError = null
        onnxProgressText = null
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                OnnxTranslator.downloadModel(appContext) { downloaded, total, percent ->
                    val text = "${persianDigits(percent)}٪ — ${persianDigits((downloaded / (1024 * 1024)).toInt())} از ${persianDigits((total / (1024 * 1024)).toInt())} مگابایت"
                    onnxProgressText = text
                    activity?.runOnUiThread {
                        if (!isAdded) return@runOnUiThread
                        val row = onnxRow ?: return@runOnUiThread
                        if (onnxJob != null) {
                            row.progress.visibility = View.VISIBLE
                            row.progress.isIndeterminate = false
                            row.progress.progress = percent.coerceIn(0, 100)
                            row.tvProgress.text = text
                            row.tvProgress.visibility = View.VISIBLE
                        }
                    }
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
            onnxJob = null
            if (!isAdded) return@launch
            onnxProgressText = null
            result.onSuccess {
                onnxReady = true
                prefs.onnxModelDownloaded = true
                renderAll()
                Toast.makeText(requireContext(), "مدل ترجمهٔ ONNX آماده است.", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                onnxError = error.message ?: "دانلود مدل ONNX ناموفق بود."
                renderAll()
            }
        }
        onnxJob = job
        job.start()
        renderOnnxRow()
    }

    private fun deleteOnnxModel() {
        if (onnxJob?.isActive == true) return
        onnxError = null
        onnxProgressText = null
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { OnnxTranslator.deleteModel(appContext) }
            if (!isAdded) return@launch
            onnxReady = false
            prefs.onnxModelDownloaded = false
            renderAll()
            Toast.makeText(requireContext(), "مدل ONNX حذف شد.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderOnnxRow() {
        val row = onnxRow ?: return
        val busy = onnxJob != null
        val progressText = onnxProgressText
        val error = onnxError
        row.tvStatus.text = when {
            busy && progressText != null -> "در حال دانلود مدل ONNX…"
            busy -> "در حال آماده‌سازی…"
            error != null -> "خطا: $error"
            onnxReady -> "آماده است (ONNX M2M100)"
            else -> "دانلود نشده — برای استفاده از موتور ONNX این مدل را دانلود کنید."
        }
        row.tvStatus.setTextColor(
            if (onnxReady) android.graphics.Color.parseColor("#4CAF50")
            else android.graphics.Color.GRAY
        )
        val showProgress = busy && progressText != null
        row.progress.visibility = if (showProgress) View.VISIBLE else View.GONE
        row.progress.isIndeterminate = false
        row.tvProgress.visibility = if (showProgress) View.VISIBLE else View.GONE
        if (showProgress) row.tvProgress.text = progressText
        row.btnDownload.visibility = if (onnxReady && !busy) View.GONE else View.VISIBLE
        row.btnDownload.isEnabled = !busy
        row.btnDelete.visibility = if (onnxReady && !busy) View.VISIBLE else View.GONE
    }

    private fun renderSpeechRow(model: SpeechModel) {
        val row = speechRows[model.id] ?: return
        val appContext = requireContext().applicationContext
        val installed = SpeechModelManager.isInstalled(appContext, model)
        val busy = speechJobs[model.id]?.isActive == true
        val selected = prefs.speechModelId == model.id
        val progressText = speechProgress[model.id]
        val error = speechErrors[model.id]
        row.tvStatus.text = when {
            busy && progressText != null && progressText.startsWith("در حال") -> progressText
            busy -> "در حال دانلود…"
            error != null -> "خطا: $error"
            installed -> if (selected) "انتخاب شده" else "آماده است"
            model.isBundled -> "داخل APK — آماده"
            else -> "دانلود نشده"
        }
        if (busy && progressText != null) {
            row.progress.visibility = View.VISIBLE
            row.tvProgress.visibility = View.VISIBLE
            row.tvProgress.text = progressText
            val indeterminate = progressText.startsWith("در حال")
            row.progress.isIndeterminate = indeterminate
            if (!indeterminate) {
                val match = Regex("([۰-۹0-9]+)٪").find(progressText)
                val pct = match?.groupValues?.get(1)
                    ?.map { ch -> if (ch in '۰'..'۹') ('0' + (ch - '۰')) else ch }
                    ?.joinToString("")?.toIntOrNull()
                if (pct != null) row.progress.progress = pct.coerceIn(0, 100)
            }
        } else {
            row.progress.visibility = View.GONE
            row.tvProgress.visibility = View.GONE
        }
        row.btnSelect.visibility = if (installed && !busy) View.VISIBLE else View.GONE
        row.btnSelect.isEnabled = installed && !busy && !selected
        row.btnSelect.text = if (selected) "انتخاب شده" else "انتخاب"
        row.btnDownload.visibility = if (installed) View.GONE else View.VISIBLE
        row.btnDownload.isEnabled = !busy
        row.btnDelete.visibility = if (!model.isBundled && installed && !busy) View.VISIBLE else View.GONE
        row.root.strokeColor = if (selected) android.graphics.Color.parseColor("#E53935") else android.graphics.Color.parseColor("#333333")
    }

    private fun renderTranslationRow(languageCode: String) {
        val row = translationRows[languageCode] ?: return
        val downloaded = prefs.isMlkitModelDownloaded(languageCode)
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
        for (language in SpeechModels.languages) renderTranslationRow(language.code)
        renderOnnxRow()
        updateOfflineEngineViews()
    }

    private fun updateOfflineEngineViews() {
        val engine = prefs.offlineTranslationEngine
        tvOfflineEngineNote.text = when (engine) {
            OfflineTranslationEngine.MLKIT ->
                "ML Kit: سبک و سریع، روی همهٔ گوشی‌ها، هر زبان حدود ۳۰ مگابایت، به سرویس‌های Google Play نیاز دارد."
            OfflineTranslationEngine.ONNX ->
                "ONNX (M2M100): یک مدل حدود ۶۳۵ مگابایتی برای همهٔ زبان‌ها، بدون نیاز به Google Play، کندتر از ML Kit."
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
                    "مدل صوتی آماده است. برای انتخاب آن دکمهٔ «انتخاب» را بزنید.",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { error ->
                speechProgress.remove(model.id)
                speechErrors[model.id] = error.message ?: "دانلود مدل ناموفق بود."
                renderAll()
            }
        }
        speechJobs[model.id] = job
        job.start()
        renderSpeechRow(model)
    }

    private fun importSpeechModelFolder(model: SpeechModel, uri: Uri) {
        val context = context ?: return
        if (speechJobs[model.id]?.isActive == true) return
        speechErrors.remove(model.id)
        speechProgress.remove(model.id)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                val outcome = withContext(Dispatchers.IO) {
                    SpeechModelManager.importFolderFromTree(appContext, model, uri)
                }
                Result.success(outcome)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            speechJobs.remove(model.id)
            speechProgress.remove(model.id)
            if (!isAdded) return@launch
            result.onSuccess { outcome ->
                speechErrors.remove(model.id)
                renderAll()
                val how = if (outcome.moved) {
                    "پوشهٔ مدل به برنامه منتقل شد."
                } else {
                    "پوشهٔ مدل کپی شد؛ حذف پوشهٔ اصلی ممکن نشد و می‌توانید خودتان آن را حذف کنید."
                }
                Toast.makeText(requireContext(), "«${model.title}» آماده شد. $how", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                speechErrors[model.id] = error.message ?: "ورود پوشه ناموفق بود."
                renderAll()
            }
        }
        speechJobs[model.id] = job
        speechProgress[model.id] = "در حال انتقال پوشه…"
        job.start()
        renderSpeechRow(model)
    }

    private fun scanMainFolder() {
        val context = context ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val outcomes = withContext(Dispatchers.IO) {
                SpeechModelManager.scanMainFolder(appContext)
            }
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
            val exampleFolder = SpeechModels.byId("en-large").archiveFileName.substringBeforeLast(".zip")
            val message = when {
                outcomes.isEmpty() ->
                    "پوشهٔ مدلی در پوشهٔ اصلی برنامه پیدا نشد. پوشهٔ بازشدهٔ مدل (مثلاً «$exampleFolder») را داخل همان مسیر بالا بگذارید و دوباره بزنید."
                failed == 0 -> "${persianDigits(ok)} مدل از پوشهٔ اصلی برنامه آماده شد."
                else -> "${persianDigits(ok)} مدل آماده شد و ${persianDigits(failed)} مدل خطا داد."
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun scanTree(uri: Uri) {
        val context = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val appContext = requireContext().applicationContext
            val outcomes = withContext(Dispatchers.IO) {
                SpeechModelManager.scanTree(appContext, uri)
            }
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
                outcomes.isEmpty() ->
                    "در این پوشه فایل ZIP/TAR.BZ2 یا پوشهٔ مدل‌های شناخته‌شده پیدا نشد. نام پوشه یا فایل باید نام همان مدل باشد."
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
        job.start()
        renderTranslationRow(languageCode)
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
}
