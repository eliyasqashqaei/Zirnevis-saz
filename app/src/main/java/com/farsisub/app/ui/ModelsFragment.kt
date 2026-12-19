package com.farsisub.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import com.farsisub.app.translate.OnnxModels
import com.farsisub.app.translate.OnnxTranslationModel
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
    private lateinit var tvSelectedTranslationModel: TextView
    private lateinit var speechContainer: LinearLayout
    private lateinit var translationContainer: LinearLayout
    private lateinit var tvDownloadFolder: TextView
    private lateinit var btnCopyFolderPath: MaterialButton
    private lateinit var btnScanFolder: MaterialButton
    private lateinit var btnPickFolder: MaterialButton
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
        val btnMainFolder: MaterialButton,
        val btnSelect: MaterialButton,
        val btnDownload: MaterialButton,
        val btnDelete: MaterialButton
    )

    private data class TranslationRow(
        val root: MaterialCardView,
        val tvTitle: TextView,
        val tvDetails: TextView,
        val tvStatus: TextView,
        val btnDownload: MaterialButton,
        val btnSelect: MaterialButton
    )

    private data class OnnxRow(
        val root: MaterialCardView,
        val tvTitle: TextView,
        val tvDetails: TextView,
        val tvStatus: TextView,
        val progress: ProgressBar,
        val tvProgress: TextView,
        val btnDownload: MaterialButton,
        val btnSelect: MaterialButton,
        val btnDelete: MaterialButton
    )

    private val speechRows = mutableMapOf<String, SpeechRow>()
    private val speechJobs = mutableMapOf<String, Job>()
    private val speechProgress = mutableMapOf<String, String>()
    private val speechErrors = mutableMapOf<String, String>()

    private val translationRows = mutableMapOf<String, TranslationRow>()
    private val translationJobs = mutableMapOf<String, Job>()
    private val translationErrors = mutableMapOf<String, String>()

    private val onnxRows = mutableMapOf<String, OnnxRow>()
    private val onnxJobs = mutableMapOf<String, Job>()
    private val onnxProgress = mutableMapOf<String, String>()
    private val onnxErrors = mutableMapOf<String, String>()
    private val onnxReady = mutableMapOf<String, Boolean>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvSelectedSpeechModel = view.findViewById(R.id.tvSelectedSpeechModel)
        tvSelectedTranslationModel = view.findViewById(R.id.tvSelectedTranslationModel)
        speechContainer = view.findViewById(R.id.speechModelsContainer)
        translationContainer = view.findViewById(R.id.translationModelsContainer)
        onnxModelContainer = view.findViewById(R.id.onnxModelContainer)
        tvOnnxSupport = view.findViewById(R.id.tvOnnxSupport)
        tvDownloadFolder = view.findViewById(R.id.tvDownloadFolder)
        btnCopyFolderPath = view.findViewById(R.id.btnCopyFolderPath)
        btnScanFolder = view.findViewById(R.id.btnScanFolder)
        btnPickFolder = view.findViewById(R.id.btnPickFolder)
        tvOfflineEngineNote = view.findViewById(R.id.tvOfflineEngineNote)

        val folder = SpeechModelManager.downloadFolder(requireContext().applicationContext)
        tvDownloadFolder.text = folder.absolutePath
        btnCopyFolderPath.setOnClickListener { copyText("مسیر پوشه", folder.absolutePath) }
        btnScanFolder.setOnClickListener { scanMainFolder() }
        btnPickFolder.setOnClickListener { runCatching { pickFolderLauncher.launch(null) } }

        tvOnnxSupport.text = "این مدل‌ها روی گوشی و با ONNX Runtime اجرا می‌شوند و به سرویس‌های Google Play نیاز ندارند. " +
            "هر مدل را جداگانه دانلود و با دکمهٔ «انتخاب مدل» انتخاب کنید. فقط یک مدل ترجمه در هر لحظه انتخاب می‌شود."

        buildSpeechRows()
        buildTranslationRows()
        buildOnnxRows()
        renderAll()
        refreshOnnxStates()
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        renderAll()
        refreshOnnxStates()
    }

    override fun onDestroyView() {
        speechJobs.clear()
        translationJobs.clear()
        onnxJobs.clear()
        speechRows.clear()
        translationRows.clear()
        onnxRows.clear()
        speechProgress.clear()
        speechErrors.clear()
        translationErrors.clear()
        onnxProgress.clear()
        onnxErrors.clear()
        onnxReady.clear()
        super.onDestroyView()
    }

    private fun refreshOnnxStates() {
        val appContext = requireContext().applicationContext
        val models = OnnxModels.all
        viewLifecycleOwner.lifecycleScope.launch {
            val states = withContext(Dispatchers.IO) {
                models.associate { it.id to OnnxTranslator.isReady(appContext, it) }
            }
            if (!isAdded) return@launch
            for ((id, ready) in states) {
                onnxReady[id] = ready
                if (prefs.isOnnxModelDownloaded(id) != ready) prefs.setOnnxModelDownloaded(id, ready)
            }
            for (model in OnnxModels.all) renderOnnxRow(model)
        }
    }

    // ---------------------------------------------------------------- speech models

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
                btnMainFolder = root.findViewById(R.id.btnModelMainFolder),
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
            row.btnMainFolder.visibility = if (model.isBundled) View.GONE else View.VISIBLE
            row.btnMainFolder.setOnClickListener { readSpeechModelFromMainFolder(model) }
            row.btnSelect.setOnClickListener { selectSpeechModel(model) }
            row.btnDownload.setOnClickListener { downloadSpeechModel(model) }
            row.btnDelete.setOnClickListener { deleteSpeechModel(model) }
            speechRows[model.id] = row
            speechContainer.addView(root)
        }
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
            installed && selected -> "آماده است — انتخاب شده"
            installed -> "آماده است"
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
        // Once the model is installed, the download button is hidden and "select model" takes its place.
        row.btnSelect.visibility = if (installed && !busy) View.VISIBLE else View.GONE
        row.btnSelect.isEnabled = installed && !busy && !selected
        row.btnSelect.text = if (selected) "انتخاب شده" else "انتخاب مدل"
        row.btnDownload.visibility = if (installed) View.GONE else View.VISIBLE
        row.btnDownload.isEnabled = !busy
        row.btnDelete.visibility = if (!model.isBundled && installed && !busy) View.VISIBLE else View.GONE
        row.btnMainFolder.visibility = if (!model.isBundled && !installed) View.VISIBLE else View.GONE
        row.root.strokeColor = if (selected) Color.parseColor("#E53935") else Color.parseColor("#333333")
    }

    private fun selectSpeechModel(model: SpeechModel) {
        val context = context ?: return
        if (!SpeechModelManager.isInstalled(requireContext().applicationContext, model)) {
            Toast.makeText(context, "اول این مدل را دانلود یا آماده کنید.", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.speechModelId = model.id
        renderAll()
        Toast.makeText(context, "مدل صوتی «${model.title}» انتخاب شد.", Toast.LENGTH_SHORT).show()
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
                    "مدل صوتی آماده است. برای انتخاب آن دکمهٔ «انتخاب مدل» را بزنید.",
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
                    "پوشهٔ مدل به پوشهٔ اصلی برنامه منتقل شد."
                } else {
                    "پوشهٔ مدل به پوشهٔ اصلی برنامه کپی شد؛ حذف پوشهٔ قبلی ممکن نشد و می‌توانید خودتان آن را حذف کنید."
                }
                Toast.makeText(
                    requireContext(),
                    "«${model.title}» آماده شد. $how برای استفاده «انتخاب مدل» را بزنید.",
                    Toast.LENGTH_LONG
                ).show()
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

    private fun readSpeechModelFromMainFolder(model: SpeechModel) {
        val context = context ?: return
        if (speechJobs[model.id]?.isActive == true) return
        speechErrors.remove(model.id)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val outcomes = try {
                withContext(Dispatchers.IO) {
                    SpeechModelManager.scanMainFolder(appContext, model.id)
                }
            } catch (t: Throwable) {
                listOf(SpeechModelManager.ImportOutcome(model, t.message ?: "خواندن پوشهٔ اصلی ناموفق بود."))
            }
            speechJobs.remove(model.id)
            speechProgress.remove(model.id)
            if (!isAdded) return@launch
            val ok = outcomes.firstOrNull { it.model.id == model.id && it.error == null }
            if (ok != null) {
                speechErrors.remove(model.id)
                renderAll()
                Toast.makeText(
                    context,
                    "«${model.title}» از پوشهٔ اصلی برنامه خوانده شد. برای استفاده «انتخاب مدل» را بزنید.",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                val error = outcomes.firstOrNull { it.model.id == model.id }?.error
                    ?: "پوشهٔ «${model.title}» در پوشهٔ اصلی برنامه پیدا نشد. پوشهٔ بازشدهٔ مدل را در مسیر بالا بگذارید و دوباره بزنید."
                speechErrors[model.id] = error
                renderAll()
                Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            }
        }
        speechJobs[model.id] = job
        speechProgress[model.id] = "در حال خواندن پوشهٔ اصلی…"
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

    // ---------------------------------------------------------------- ML Kit translation models

    private fun buildTranslationRows() {
        for (language in SpeechModels.languages.filter { it.code != "fa" }) {
            val root = layoutInflater.inflate(R.layout.item_translation_model, translationContainer, false)
                as MaterialCardView
            val row = TranslationRow(
                root = root,
                tvTitle = root.findViewById(R.id.tvModelTitle),
                tvDetails = root.findViewById(R.id.tvModelDetails),
                tvStatus = root.findViewById(R.id.tvModelStatus),
                btnDownload = root.findViewById(R.id.btnModelDownload),
                btnSelect = root.findViewById(R.id.btnModelSelect)
            )
            row.tvTitle.text = "ترجمهٔ آفلاین ${language.persianName} ← فارسی (ML Kit)"
            row.tvDetails.text = "مدل ترجمهٔ متن ${language.persianName} به فارسی روی گوشی. حجم حدود ۳۰ مگابایت؛ یک‌بار با اینترنت دانلود می‌شود و بعد از آن آفلاین کار می‌کند."
            row.btnDownload.setOnClickListener { downloadTranslationModel(language.code) }
            row.btnSelect.setOnClickListener { selectMlkitModel(language.code) }
            translationRows[language.code] = row
            translationContainer.addView(root)
        }
    }

    private fun renderTranslationRow(languageCode: String) {
        val row = translationRows[languageCode] ?: return
        val downloaded = prefs.isMlkitModelDownloaded(languageCode)
        val busy = translationJobs[languageCode]?.isActive == true
        val error = translationErrors[languageCode]
        val selected = prefs.selectedTranslationModelId == Prefs.MODEL_MLKIT &&
            prefs.selectedMlkitLanguage == languageCode && downloaded
        row.tvStatus.text = when {
            busy -> "در حال دانلود…"
            error != null -> "خطا: $error"
            selected -> "آماده است (ML Kit) — انتخاب شده"
            downloaded -> "آماده است (ML Kit)"
            else -> "دانلود نشده"
        }
        row.btnDownload.visibility = if (downloaded) View.GONE else View.VISIBLE
        row.btnDownload.isEnabled = !busy
        row.btnSelect.visibility = if (downloaded && !busy) View.VISIBLE else View.GONE
        row.btnSelect.isEnabled = downloaded && !busy && !selected
        row.btnSelect.text = if (selected) "انتخاب شده" else "انتخاب مدل"
        row.root.strokeColor = if (selected) Color.parseColor("#E53935") else Color.parseColor("#333333")
    }

    private fun downloadTranslationModel(languageCode: String) {
        if (translationJobs[languageCode]?.isActive == true) return
        translationErrors.remove(languageCode)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val manager = TranslationManager(appContext)
            val result = try {
                manager.downloadMlkitModel(languageCode)
            } finally {
                manager.close()
            }
            translationJobs.remove(languageCode)
            if (!isAdded) return@launch
            result.onSuccess {
                renderAll()
                Toast.makeText(
                    requireContext(),
                    "مدل ترجمهٔ آفلاین ${SpeechModels.persianName(languageCode)} آماده است. برای انتخاب «انتخاب مدل» را بزنید.",
                    Toast.LENGTH_LONG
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

    private fun selectMlkitModel(languageCode: String) {
        val context = context ?: return
        if (!prefs.isMlkitModelDownloaded(languageCode)) {
            Toast.makeText(context, "اول مدل ML Kit این زبان را دانلود کنید.", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.selectedMlkitLanguage = languageCode
        prefs.selectedTranslationModelId = Prefs.MODEL_MLKIT
        renderAll()
        Toast.makeText(
            context,
            "مدل ترجمهٔ ML Kit (${SpeechModels.persianName(languageCode)} ← فارسی) انتخاب شد.",
            Toast.LENGTH_SHORT
        ).show()
    }

    // ---------------------------------------------------------------- ONNX translation models

    private fun buildOnnxRows() {
        for (model in OnnxModels.all) {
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
                btnSelect = root.findViewById(R.id.btnModelSelect),
                btnDelete = root.findViewById(R.id.btnModelDelete)
            )
            val languages = model.languages.joinToString("، ") { SpeechModels.persianName(it) }
            row.tvTitle.text = model.title
            row.tvDetails.text = "${model.description}\nزبان‌ها: $languages ← فارسی — حجم: ${model.sizeLabel} — مجوز: ${model.licenseNote}"
            row.btnDownload.setOnClickListener { downloadOnnxModel(model) }
            row.btnSelect.setOnClickListener { selectOnnxModel(model) }
            row.btnDelete.setOnClickListener { deleteOnnxModel(model) }
            onnxRows[model.id] = row
            onnxModelContainer.addView(root)
        }
    }

    private fun downloadOnnxModel(model: OnnxTranslationModel) {
        if (onnxJobs[model.id]?.isActive == true) return
        onnxErrors.remove(model.id)
        onnxProgress.remove(model.id)
        val appContext = requireContext().applicationContext
        val job = viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                OnnxTranslator.downloadModel(appContext, model) { downloaded, total, percent ->
                    val text = "${persianDigits(percent)}٪ — ${persianDigits((downloaded / (1024 * 1024)).toInt())} از ${persianDigits((total / (1024 * 1024)).toInt())} مگابایت"
                    onnxProgress[model.id] = text
                    activity?.runOnUiThread {
                        if (!isAdded) return@runOnUiThread
                        val row = onnxRows[model.id] ?: return@runOnUiThread
                        if (onnxJobs[model.id] != null) {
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
            onnxJobs.remove(model.id)
            if (!isAdded) return@launch
            onnxProgress.remove(model.id)
            result.onSuccess {
                onnxReady[model.id] = true
                prefs.setOnnxModelDownloaded(model.id, true)
                renderAll()
                Toast.makeText(
                    requireContext(),
                    "مدل «${model.shortTitle}» آماده است. برای استفاده دکمهٔ «انتخاب مدل» را بزنید.",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { error ->
                onnxErrors[model.id] = error.message ?: "دانلود مدل ONNX ناموفق بود."
                renderAll()
            }
        }
        onnxJobs[model.id] = job
        job.start()
        renderOnnxRow(model)
    }

    private fun deleteOnnxModel(model: OnnxTranslationModel) {
        if (onnxJobs[model.id]?.isActive == true) return
        onnxErrors.remove(model.id)
        onnxProgress.remove(model.id)
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { OnnxTranslator.deleteModel(appContext, model) }
            if (!isAdded) return@launch
            onnxReady[model.id] = false
            prefs.setOnnxModelDownloaded(model.id, false)
            if (prefs.selectedTranslationModelId == model.id) {
                prefs.selectedTranslationModelId = Prefs.MODEL_MLKIT
            }
            renderAll()
            Toast.makeText(requireContext(), "مدل «${model.shortTitle}» حذف شد.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun selectOnnxModel(model: OnnxTranslationModel) {
        val context = context ?: return
        val ready = onnxReady[model.id] == true || prefs.isOnnxModelDownloaded(model.id)
        if (!ready) {
            Toast.makeText(context, "اول مدل «${model.shortTitle}» را دانلود کنید.", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.selectedTranslationModelId = model.id
        renderAll()
        Toast.makeText(context, "مدل ترجمهٔ «${model.shortTitle}» انتخاب شد.", Toast.LENGTH_SHORT).show()
    }

    private fun renderOnnxRow(model: OnnxTranslationModel) {
        val row = onnxRows[model.id] ?: return
        val busy = onnxJobs[model.id]?.isActive == true
        val ready = onnxReady[model.id] ?: prefs.isOnnxModelDownloaded(model.id)
        val progressText = onnxProgress[model.id]
        val error = onnxErrors[model.id]
        val selected = prefs.selectedTranslationModelId == model.id
        row.tvStatus.text = when {
            busy && progressText != null -> "در حال دانلود مدل ${model.shortTitle}…"
            busy -> "در حال آماده‌سازی…"
            error != null -> "خطا: $error"
            ready && selected -> "آماده است (${model.shortTitle}) — انتخاب شده"
            ready -> "آماده است (${model.shortTitle})"
            else -> "دانلود نشده"
        }
        row.tvStatus.setTextColor(if (ready) Color.parseColor("#4CAF50") else Color.GRAY)
        val showProgress = busy && progressText != null
        row.progress.visibility = if (showProgress) View.VISIBLE else View.GONE
        row.progress.isIndeterminate = false
        row.tvProgress.visibility = if (showProgress) View.VISIBLE else View.GONE
        if (showProgress) row.tvProgress.text = progressText
        // Download is hidden after install; "select model" appears in its place.
        row.btnSelect.visibility = if (ready && !busy) View.VISIBLE else View.GONE
        row.btnSelect.isEnabled = ready && !busy && !selected
        row.btnSelect.text = if (selected) "انتخاب شده" else "انتخاب مدل"
        row.btnDownload.visibility = if (ready) View.GONE else View.VISIBLE
        row.btnDownload.isEnabled = !busy
        row.btnDelete.visibility = if (ready && !busy) View.VISIBLE else View.GONE
    }

    // ---------------------------------------------------------------- shared

    private fun renderAll() {
        tvSelectedSpeechModel.text = "مدل صوتی انتخاب‌شده: ${SpeechModels.byId(prefs.speechModelId).title}"
        val selectedTranslation = prefs.selectedTranslationModelId
        val translationTitle = if (selectedTranslation == Prefs.MODEL_MLKIT) {
            "ML Kit (مدل هر زبان جداگانه)"
        } else {
            OnnxModels.byId(selectedTranslation).title
        }
        tvSelectedTranslationModel.text = "مدل ترجمهٔ آفلاین انتخاب‌شده: $translationTitle"
        for (model in SpeechModels.all) renderSpeechRow(model)
        for (language in translationRows.keys) renderTranslationRow(language)
        for (model in OnnxModels.all) renderOnnxRow(model)
        updateTranslationNote()
    }

    private fun updateTranslationNote() {
        val id = prefs.selectedTranslationModelId
        tvOfflineEngineNote.text = if (id == Prefs.MODEL_MLKIT) {
            "ML Kit: سبک و سریع، حدود ۳۰ مگابایت برای هر زبان، به سرویس‌های Google Play نیاز دارد. مدل هر زبان را از پایین دانلود کنید و با «انتخاب مدل» انتخاب کنید."
        } else {
            val model = OnnxModels.byId(id)
            val languages = model.languages.joinToString("، ") { SpeechModels.persianName(it) }
            "${model.shortTitle}: ${model.sizeLabel} — بدون نیاز به Google Play. زبان‌ها: $languages ← فارسی." +
                if (model.id == OnnxModels.marianEnFa.id) " برای زبان‌های دیگر مدل M2M100 را انتخاب کنید." else ""
        }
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
