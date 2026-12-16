package com.farsisub.app.ui

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.SpeechModel
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.translate.TranslationManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class ModelsFragment : Fragment(R.layout.fragment_models) {

    private lateinit var prefs: Prefs
    private lateinit var tvSelectedSpeechModel: TextView
    private lateinit var speechContainer: LinearLayout
    private lateinit var translationContainer: LinearLayout

    private data class SpeechRow(
        val root: MaterialCardView,
        val tvTitle: TextView,
        val tvDetails: TextView,
        val tvStatus: TextView,
        val progress: ProgressBar,
        val tvProgress: TextView,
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

    private val speechRows = mutableMapOf<String, SpeechRow>()
    private val speechJobs = mutableMapOf<String, Job>()
    private val speechProgress = mutableMapOf<String, String>()
    private val speechErrors = mutableMapOf<String, String>()

    private val translationRows = mutableMapOf<String, TranslationRow>()
    private val translationJobs = mutableMapOf<String, Job>()
    private val translationErrors = mutableMapOf<String, String>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        tvSelectedSpeechModel = view.findViewById(R.id.tvSelectedSpeechModel)
        speechContainer = view.findViewById(R.id.speechModelsContainer)
        translationContainer = view.findViewById(R.id.translationModelsContainer)

        buildSpeechRows()
        buildTranslationRows()
        renderAll()
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        renderAll()
    }

    override fun onDestroyView() {
        // Running jobs are tied to viewLifecycleOwner and will be cancelled automatically,
        // and SpeechModelManager cleans its temporary files on cancellation.
        speechJobs.clear()
        translationJobs.clear()
        speechRows.clear()
        translationRows.clear()
        super.onDestroyView()
    }

    private fun buildSpeechRows() {
        val context = context ?: return
        for (model in SpeechModels.all) {
            val root = layoutInflater.inflate(R.layout.item_speech_model, speechContainer, false)
                as MaterialCardView
            val row = SpeechRow(
                root = root,
                tvTitle = root.findViewById(R.id.tvModelTitle),
                tvDetails = root.findViewById(R.id.tvModelDetails),
                tvStatus = root.findViewById(R.id.tvModelStatus),
                progress = root.findViewById(R.id.pbModelProgress),
                tvProgress = root.findViewById(R.id.tvModelProgressText),
                btnSelect = root.findViewById(R.id.btnModelSelect),
                btnDownload = root.findViewById(R.id.btnModelDownload),
                btnDelete = root.findViewById(R.id.btnModelDelete)
            )
            row.tvTitle.text = model.title
            row.tvDetails.text = "${model.description}\nحجم: ${model.sizeLabel} — زبان: ${SpeechModels.persianName(model.languageCode)}"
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

    private fun renderAll() {
        val context = context ?: return
        val selected = SpeechModels.byId(prefs.speechModelId)
        val ready = SpeechModelManager.isInstalled(requireContext().applicationContext, selected)
        tvSelectedSpeechModel.text = buildString {
            append("مدل صوتی انتخاب‌شده برای حالت زنده و مستقل:\n")
            append(selected.title)
            append("\nزبان: ")
            append(SpeechModels.persianName(selected.languageCode))
            append(" — وضعیت: ")
            append(if (ready) "آماده" else "آماده نشده؛ دکمهٔ آماده‌سازی/دانلود را بزنید")
        }
        tvSelectedSpeechModel.setTextColor(
            ContextCompat.getColor(context, if (ready) R.color.textPrimary else R.color.error)
        )
        for (model in SpeechModels.all) renderSpeechRow(model)
        for (language in SpeechModels.languages) renderTranslationRow(language.code)
    }

    private fun renderSpeechRow(model: SpeechModel) {
        val context = context ?: return
        val row = speechRows[model.id] ?: return
        val installed = SpeechModelManager.isInstalled(requireContext().applicationContext, model)
        val selected = prefs.speechModelId == model.id
        val downloading = speechJobs[model.id]?.isActive == true

        row.root.strokeWidth = dp(if (selected) 2 else 1)
        row.root.strokeColor = ContextCompat.getColor(
            context,
            if (selected) R.color.primary else R.color.stroke
        )

        if (downloading) {
            row.tvStatus.text = when {
                model.isBundled -> "در حال آماده‌سازی مدل از داخل APK…"
                speechProgress[model.id] != null -> "در حال دانلود و استخراج مدل…"
                else -> "در حال آماده‌سازی دانلود مدل…"
            }
            row.tvStatus.setTextColor(ContextCompat.getColor(context, R.color.warning))
            row.progress.visibility = View.VISIBLE
            row.progress.isIndeterminate = model.isBundled
            speechProgress[model.id]?.let { row.tvProgress.text = it }
            row.tvProgress.visibility = if (speechProgress[model.id] != null) View.VISIBLE else View.GONE
            row.btnSelect.isEnabled = false
            row.btnDownload.isEnabled = false
            row.btnDelete.isEnabled = false
            return
        }

        row.progress.visibility = View.GONE
        row.progress.isIndeterminate = false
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
                row.tvStatus.text = "وضعیت: دانلود نشده (${model.sizeLabel})."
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
        val downloading = translationJobs[languageCode]?.isActive == true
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
                        val text = if (percent >= 0) {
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
                            if (speechJobs[model.id]?.isActive == true) {
                                row.progress.isIndeterminate = false
                                row.progress.progress = percent.coerceIn(0, 100)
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
                speechErrors[model.id] = error.message ?: "دانلود مدل ناموفق بود."
                renderAll()
            }
        }
        speechJobs[model.id] = job
        renderSpeechRow(model)
        job.start()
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

    private fun persianDigits(value: Int): String {
        val digits = "۰۱۲۳۴۵۶۷۸۹"
        return value.toString().map { ch ->
            if (ch in '0'..'9') digits[ch - '0'] else ch
        }.joinToString("")
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
