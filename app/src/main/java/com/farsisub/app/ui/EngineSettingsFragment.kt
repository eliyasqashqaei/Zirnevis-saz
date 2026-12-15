package com.farsisub.app.ui

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.VoskModelInstaller
import com.farsisub.app.translate.TranslationManager
import com.farsisub.app.translate.TranslationMode
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

class EngineSettingsFragment : Fragment(R.layout.fragment_engine_settings) {

    private lateinit var prefs: Prefs
    private var binding = false

    private lateinit var tvSttStatus: TextView
    private lateinit var rgTranslationMode: RadioGroup
    private lateinit var rbOffline: RadioButton
    private lateinit var rbOnline: RadioButton
    private lateinit var tvModeNote: TextView
    private lateinit var etTest: EditText
    private lateinit var btnTestTranslate: MaterialButton
    private lateinit var tvTestResult: TextView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvSttStatus = view.findViewById(R.id.tvSttStatus)
        rgTranslationMode = view.findViewById(R.id.rgTranslationMode)
        rbOffline = view.findViewById(R.id.rbOffline)
        rbOnline = view.findViewById(R.id.rbOnline)
        tvModeNote = view.findViewById(R.id.tvModeNote)
        etTest = view.findViewById(R.id.etTest)
        btnTestTranslate = view.findViewById(R.id.btnTestTranslate)
        tvTestResult = view.findViewById(R.id.tvTestResult)

        rgTranslationMode.setOnCheckedChangeListener { _, checkedId ->
            if (!binding) {
                prefs.translationMode =
                    if (checkedId == R.id.rbOnline) TranslationMode.ONLINE else TranslationMode.OFFLINE
                updateModeNote()
            }
        }
        btnTestTranslate.setOnClickListener { runTest() }

        bindModeRadio()
        refreshSttStatus()
        updateModeNote()
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        bindModeRadio()
        refreshSttStatus()
        updateModeNote()
    }

    private fun bindModeRadio() {
        binding = true
        rgTranslationMode.check(
            if (prefs.translationMode == TranslationMode.ONLINE) R.id.rbOnline else R.id.rbOffline
        )
        binding = false
    }

    private fun refreshSttStatus() {
        tvSttStatus.text = if (VoskModelInstaller.isReady(requireContext())) {
            "مدل صوتی انگلیسی: آماده (استخراج‌شده در حافظهٔ برنامه)"
        } else {
            "مدل صوتی انگلیسی: داخل APK است و در اولین شروع آماده می‌شود"
        }
    }

    private fun updateModeNote() {
        tvModeNote.text = if (prefs.translationMode == TranslationMode.OFFLINE) {
            "ترجمه کاملاً روی گوشی انجام می‌شود. مدل ترجمه در اولین استفاده یا از بخش «مدل‌ها» دانلود می‌شود و بعد از آن به اینترنت نیاز ندارد."
        } else {
            "متن انگلیسی تشخیص‌داده‌شده برای ترجمه به سرویس آنلاین فرستاده می‌شود. اگر اتصال قطع شود، خطای اینترنت نمایش داده می‌شود و برنامه از کار نمی‌افتد."
        }
    }

    private fun runTest() {
        val input = etTest.text?.toString()?.trim().orEmpty()
        if (input.isEmpty()) {
            tvTestResult.text = "یک جملهٔ انگلیسی بنویسید."
            return
        }
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etTest.windowToken, 0)

        btnTestTranslate.isEnabled = false
        tvTestResult.text = "در حال ترجمه…"
        val mode = prefs.translationMode
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch {
            val manager = TranslationManager(appContext)
            val result = try {
                manager.translate(input, mode)
            } finally {
                manager.close()
            }
            if (!isAdded) return@launch
            btnTestTranslate.isEnabled = true
            result.onSuccess { translated ->
                tvTestResult.text = "فارسی: $translated"
            }.onFailure { error ->
                tvTestResult.text = "خطا: ${error.message ?: "ترجمه ناموفق بود."}"
            }
        }
    }
}
