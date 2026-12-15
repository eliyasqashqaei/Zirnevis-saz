package com.farsisub.app.ui

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.VoskModelInstaller
import com.farsisub.app.translate.TranslationManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ModelsFragment : Fragment(R.layout.fragment_models) {

    private lateinit var prefs: Prefs
    private lateinit var tvVoskModelStatus: TextView
    private lateinit var btnPrepareVosk: MaterialButton
    private lateinit var tvTranslateModelStatus: TextView
    private lateinit var btnDownloadTranslate: MaterialButton

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvVoskModelStatus = view.findViewById(R.id.tvVoskModelStatus)
        btnPrepareVosk = view.findViewById(R.id.btnPrepareVosk)
        tvTranslateModelStatus = view.findViewById(R.id.tvTranslateModelStatus)
        btnDownloadTranslate = view.findViewById(R.id.btnDownloadTranslate)

        btnPrepareVosk.setOnClickListener { prepareVoskModel() }
        btnDownloadTranslate.setOnClickListener { downloadTranslationModel() }
        renderVoskStatus()
        renderTranslationModelStatus()
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        renderVoskStatus()
        renderTranslationModelStatus()
    }

    private fun renderVoskStatus() {
        val context = context ?: return
        if (VoskModelInstaller.isReady(context)) {
            tvVoskModelStatus.text = "وضعیت: آماده — ${VoskModelInstaller.modelDir(context).absolutePath}"
        } else {
            tvVoskModelStatus.text = "وضعیت: هنوز استخراج نشده؛ با اولین شروع یا دکمهٔ زیر آماده می‌شود."
        }
    }

    private fun renderTranslationModelStatus() {
        if (prefs.offlineModelDownloaded) {
            tvTranslateModelStatus.text = "وضعیت: مدل آفلاین قبلاً دانلود شده است (بر اساس آخرین دانلود یا ترجمهٔ موفق)."
            btnDownloadTranslate.text = "بررسی / به‌روزرسانی مدل ترجمه"
        } else {
            tvTranslateModelStatus.text = "وضعیت: دانلود نشده — برای ترجمهٔ آفلاین به اینترنت نیاز است."
            btnDownloadTranslate.text = "دانلود مدل ترجمه"
        }
    }

    private fun prepareVoskModel() {
        btnPrepareVosk.isEnabled = false
        tvVoskModelStatus.text = "در حال آماده‌سازی مدل صوتی (ممکن است چند ثانیه طول بکشد)…"
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { VoskModelInstaller.ensureInstalled(appContext) }
            }
            if (!isAdded) return@launch
            btnPrepareVosk.isEnabled = true
            result.onSuccess {
                renderVoskStatus()
                Toast.makeText(requireContext(), "مدل صوتی آماده است.", Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                tvVoskModelStatus.text = "آماده‌سازی ناموفق بود: ${error.message ?: "نامشخص"}"
            }
        }
    }

    private fun downloadTranslationModel() {
        btnDownloadTranslate.isEnabled = false
        tvTranslateModelStatus.text = "در حال دانلود مدل ترجمه (به اینترنت نیاز دارد)…"
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch {
            val manager = TranslationManager(appContext)
            val result = try {
                manager.downloadOfflineModel()
            } finally {
                manager.close()
            }
            if (!isAdded) return@launch
            btnDownloadTranslate.isEnabled = true
            result.onSuccess {
                renderTranslationModelStatus()
                Toast.makeText(requireContext(), "مدل ترجمهٔ آفلاین آماده است.", Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                tvTranslateModelStatus.text = "دانلود ناموفق بود: ${error.message ?: "نامشخص"}"
            }
        }
    }
}
