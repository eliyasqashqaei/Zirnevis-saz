package com.farsisub.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.speech.SpeechEngineType
import com.farsisub.app.speech.SpeechModelManager
import com.farsisub.app.speech.SpeechModels
import com.farsisub.app.translate.OnlineProvider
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
    private lateinit var layoutOnlineProviders: LinearLayout
    private lateinit var rgOnlineProvider: RadioGroup
    private lateinit var rbProviderMyMemory: RadioButton
    private lateinit var rbProviderGoogle: RadioButton
    private lateinit var rbProviderGemini: RadioButton
    private lateinit var rbProviderLibre: RadioButton
    private lateinit var tvProviderHint: TextView
    private lateinit var layoutGemini: LinearLayout
    private lateinit var etGeminiKey: EditText
    private lateinit var etGeminiModel: EditText
    private lateinit var layoutLibre: LinearLayout
    private lateinit var etLibreUrl: EditText
    private lateinit var etLibreApiKey: EditText
    private lateinit var btnSaveProviderSettings: MaterialButton
    private lateinit var etTest: EditText
    private lateinit var btnTestTranslate: MaterialButton
    private lateinit var tvTestResult: TextView
    private lateinit var btnOpenGeminiKeyPage: MaterialButton

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvSttStatus = view.findViewById(R.id.tvSttStatus)
        rgTranslationMode = view.findViewById(R.id.rgTranslationMode)
        rbOffline = view.findViewById(R.id.rbOffline)
        rbOnline = view.findViewById(R.id.rbOnline)
        tvModeNote = view.findViewById(R.id.tvModeNote)
        layoutOnlineProviders = view.findViewById(R.id.layoutOnlineProviders)
        rgOnlineProvider = view.findViewById(R.id.rgOnlineProvider)
        rbProviderMyMemory = view.findViewById(R.id.rbProviderMyMemory)
        rbProviderGoogle = view.findViewById(R.id.rbProviderGoogle)
        rbProviderGemini = view.findViewById(R.id.rbProviderGemini)
        rbProviderLibre = view.findViewById(R.id.rbProviderLibre)
        tvProviderHint = view.findViewById(R.id.tvProviderHint)
        layoutGemini = view.findViewById(R.id.layoutGemini)
        etGeminiKey = view.findViewById(R.id.etGeminiKey)
        etGeminiModel = view.findViewById(R.id.etGeminiModel)
        layoutLibre = view.findViewById(R.id.layoutLibre)
        etLibreUrl = view.findViewById(R.id.etLibreUrl)
        etLibreApiKey = view.findViewById(R.id.etLibreApiKey)
        btnSaveProviderSettings = view.findViewById(R.id.btnSaveProviderSettings)
        etTest = view.findViewById(R.id.etTest)
        btnTestTranslate = view.findViewById(R.id.btnTestTranslate)
        tvTestResult = view.findViewById(R.id.tvTestResult)
        btnOpenGeminiKeyPage = view.findViewById(R.id.btnOpenGeminiKeyPage)

        rgTranslationMode.setOnCheckedChangeListener { _, checkedId ->
            if (!binding) {
                prefs.translationMode =
                    if (checkedId == R.id.rbOnline) TranslationMode.ONLINE else TranslationMode.OFFLINE
                updateModeViews()
            }
        }
        rgOnlineProvider.setOnCheckedChangeListener { _, checkedId ->
            if (!binding) {
                prefs.onlineProvider = when (checkedId) {
                    R.id.rbProviderGoogle -> OnlineProvider.GOOGLE
                    R.id.rbProviderGemini -> OnlineProvider.GEMINI
                    R.id.rbProviderLibre -> OnlineProvider.LIBRETRANSLATE
                    else -> OnlineProvider.MYMEMORY
                }
                updateProviderViews()
            }
        }
        btnSaveProviderSettings.setOnClickListener {
            saveProviderFields(showToast = true)
            updateProviderViews()
            refreshSttStatus()
        }
        btnTestTranslate.setOnClickListener { runTest() }
        btnOpenGeminiKeyPage.setOnClickListener {
            try {
                val intent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://aistudio.google.com/apikey")
                )
                startActivity(intent)
            } catch (t: Throwable) {
                Toast.makeText(
                    requireContext(),
                    "باز کردن مرورگر ممکن نشد. این نشانی را در مرورگر باز کنید: aistudio.google.com/apikey",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        bindSettings()
        refreshSttStatus()
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        bindModeAndProvider()
        refreshSttStatus()
        updateModeViews()
    }

    private fun bindSettings() {
        binding = true
        rgTranslationMode.check(
            if (prefs.translationMode == TranslationMode.ONLINE) R.id.rbOnline else R.id.rbOffline
        )
        rgOnlineProvider.check(
            when (prefs.onlineProvider) {
                OnlineProvider.GOOGLE -> R.id.rbProviderGoogle
                OnlineProvider.GEMINI -> R.id.rbProviderGemini
                OnlineProvider.LIBRETRANSLATE -> R.id.rbProviderLibre
                else -> R.id.rbProviderMyMemory
            }
        )
        etGeminiKey.setText(prefs.geminiApiKey)
        etGeminiModel.setText(prefs.geminiModel)
        etLibreUrl.setText(prefs.libreTranslateUrl)
        etLibreApiKey.setText(prefs.libreTranslateApiKey)
        binding = false
        updateModeViews()
    }

    private fun bindModeAndProvider() {
        binding = true
        rgTranslationMode.check(
            if (prefs.translationMode == TranslationMode.ONLINE) R.id.rbOnline else R.id.rbOffline
        )
        rgOnlineProvider.check(
            when (prefs.onlineProvider) {
                OnlineProvider.GOOGLE -> R.id.rbProviderGoogle
                OnlineProvider.GEMINI -> R.id.rbProviderGemini
                OnlineProvider.LIBRETRANSLATE -> R.id.rbProviderLibre
                else -> R.id.rbProviderMyMemory
            }
        )
        binding = false
    }

    private fun saveProviderFields(showToast: Boolean) {
        prefs.geminiApiKey = etGeminiKey.text?.toString().orEmpty()
        prefs.geminiModel = etGeminiModel.text?.toString().orEmpty()
        prefs.libreTranslateUrl = etLibreUrl.text?.toString().orEmpty()
        prefs.libreTranslateApiKey = etLibreApiKey.text?.toString().orEmpty()
        if (showToast) {
            Toast.makeText(requireContext(), "تنظیمات سرویس ذخیره شد.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshSttStatus() {
        val context = context ?: return
        val appContext = requireContext().applicationContext
        val model = SpeechModels.byId(prefs.speechModelId)
        val online = model.engine == SpeechEngineType.ONLINE
        val keyMissing = online && prefs.geminiApiKey.isBlank()
        val ready = SpeechModelManager.isInstalled(appContext, model) && !keyMissing
        val language = SpeechModels.persianName(model.languageCode)
        tvSttStatus.text = when {
            keyMissing -> "مدل انتخاب‌شده: ${model.title}\nزبان: $language — موتور: ${model.engine.title} — کلید Gemini وارد نشده است؛ آن را پایین در همین صفحه وارد و ذخیره کنید."
            ready -> "مدل انتخاب‌شده: ${model.title}\nزبان: $language — موتور: ${model.engine.title} — وضعیت: آماده (در حالت زنده، مستقل و ویدیو استفاده می‌شود)."
            else -> "مدل انتخاب‌شده: ${model.title}\nزبان: $language — موتور: ${model.engine.title} — وضعیت: آماده نیست؛ از بخش «مدل‌ها» دانلود یا انتخاب کنید."
        }
        tvSttStatus.setTextColor(
            ContextCompat.getColor(context, if (ready) R.color.success else R.color.error)
        )
    }

    private fun updateModeViews() {
        val online = prefs.translationMode == TranslationMode.ONLINE
        val sttOnline = SpeechModels.byId(prefs.speechModelId).engine == SpeechEngineType.ONLINE
        layoutOnlineProviders.visibility = if (online || sttOnline) View.VISIBLE else View.GONE
        val onlineSttNote = if (sttOnline) {
            " برای تشخیص گفتار آنلاین (Gemini Transcribe) کلید Gemini را در پایین همین صفحه وارد و ذخیره کنید؛ این کلید برای صدا به متن هم استفاده می‌شود و به اینترنت (در ایران احتمالاً VPN) نیاز دارد."
        } else ""
        tvModeNote.text = if (!online) {
            "ترجمه کاملاً روی گوشی انجام می‌شود. مدل آفلاین را از بخش «مدل‌ها» انتخاب و دانلود کنید: ML Kit (سبک، حدود ۳۰ مگابایت برای هر زبان و نیازمند Google Play)، Marian انگلیسی←فارسی (حدود ۸۲ مگابایت و سریع) یا M2M100 چندزبانه (حدود ۶۳۵ مگابایت، بدون Google Play؛ انگلیسی، آلمانی، فرانسوی، اسپانیایی، ایتالیایی، پرتغالی، روسی، عربی، چینی، ترکی، ژاپنی و کره‌ای ← فارسی). فقط یک مدل ترجمه در هر لحظه انتخاب می‌شود.$onlineSttNote"
        } else {
            "متن تشخیص‌داده‌شده برای ترجمه به سرویس آنلاین انتخابی فرستاده می‌شود. در صورت خطا یا پایان زمان، سرویس‌های جایگزین سریع امتحان می‌شوند و اگر هیچ‌کدام پاسخ ندهند، خطای واضح فارسی نمایش داده می‌شود.$onlineSttNote"
        }
        updateProviderViews()
    }

    private fun updateProviderViews() {
        val provider = prefs.onlineProvider
        val sttOnline = SpeechModels.byId(prefs.speechModelId).engine == SpeechEngineType.ONLINE
        layoutGemini.visibility = if (provider == OnlineProvider.GEMINI || sttOnline) View.VISIBLE else View.GONE
        layoutLibre.visibility = if (provider == OnlineProvider.LIBRETRANSLATE) View.VISIBLE else View.GONE
        val providerHint = when (provider) {
            OnlineProvider.MYMEMORY ->
                "بدون کلید. سقف رایگان روزانه دارد و جمله‌های بلند را تکه‌تکه ترجمه می‌کند. اگر در دسترس نباشد، Google امتحان می‌شود."
            OnlineProvider.GOOGLE ->
                "بدون کلید؛ از نقطهٔ پایانی عمومی Google Translate استفاده می‌کند. ممکن است توسط Google محدود شود؛ در صورت خطا MyMemory امتحان می‌شود."
            OnlineProvider.GEMINI ->
                "با کلید رایگان شخصی شما از Google AI Studio کار می‌کند. کلید داخل برنامه نیست و فقط در حافظهٔ خصوصی همین گوشی ذخیره می‌شود. برای متن‌های طولانی و کیفیت بهتر مناسب است."
            OnlineProvider.LIBRETRANSLATE ->
                "به آدرس کامل یک سرور سازگار با LibreTranslate (با HTTPS) نیاز دارد. سرور رسمی libretranslate.com کلید می‌خواهد؛ می‌توانید نسخهٔ خودمیزبان را وارد کنید."
        }
        tvProviderHint.text = if (sttOnline) {
            "$providerHint\nبرای تشخیص گفتار آنلاین Gemini، کلید Gemini را در کادر پایین وارد و ذخیره کنید."
        } else providerHint
    }

    private fun runTest() {
        val input = etTest.text?.toString()?.trim().orEmpty()
        if (input.isEmpty()) {
            tvTestResult.text = "یک جملهٔ انگلیسی بنویسید."
            return
        }
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etTest.windowToken, 0)

        // Make sure the key/URL just typed is used for this test as well.
        saveProviderFields(showToast = false)
        updateProviderViews()

        btnTestTranslate.isEnabled = false
        tvTestResult.text = "در حال ترجمه…"
        val mode = prefs.translationMode
        val provider = prefs.onlineProvider
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch {
            val manager = TranslationManager(appContext)
            val result = try {
                manager.translate(input, mode, "en", provider)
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
