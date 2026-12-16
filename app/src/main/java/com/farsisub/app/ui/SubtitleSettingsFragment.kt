package com.farsisub.app.ui

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import com.farsisub.app.FarsiSubApp
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial

class SubtitleSettingsFragment : Fragment(R.layout.fragment_subtitle_settings) {

    private lateinit var prefs: Prefs
    private var binding = false

    private lateinit var tvTextSizeValue: TextView
    private lateinit var tvBgOpacityValue: TextView
    private lateinit var tvWindowWidthValue: TextView
    private lateinit var tvWindowHeightValue: TextView
    private lateinit var sbTextSize: SeekBar
    private lateinit var sbBgOpacity: SeekBar
    private lateinit var sbWindowWidth: SeekBar
    private lateinit var sbWindowHeight: SeekBar
    private lateinit var rgTextColor: RadioGroup
    private lateinit var rgBgColor: RadioGroup
    private lateinit var rgCloseBehavior: RadioGroup
    private lateinit var switchShowEnglish: SwitchMaterial
    private lateinit var switchPartialTranslation: SwitchMaterial
    private lateinit var switchDarkTheme: SwitchMaterial
    private lateinit var btnReset: MaterialButton

    private data class ColorOption(val id: Int, val color: Int)

    private val textColorOptions = listOf(
        ColorOption(R.id.rbTextWhite, Color.WHITE),
        ColorOption(R.id.rbTextYellow, 0xFFFFEB3B.toInt()),
        ColorOption(R.id.rbTextCyan, 0xFF4DD0E1.toInt()),
        ColorOption(R.id.rbTextGreen, 0xFF81C784.toInt()),
        ColorOption(R.id.rbTextPink, 0xFFFF8A80.toInt())
    )

    private val bgColorOptions = listOf(
        ColorOption(R.id.rbBgBlack, Color.BLACK),
        ColorOption(R.id.rbBgNavy, 0xFF0D1B3A.toInt()),
        ColorOption(R.id.rbBgPurple, 0xFF2A1238.toInt()),
        ColorOption(R.id.rbBgGreen, 0xFF103A2A.toInt())
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        tvTextSizeValue = view.findViewById(R.id.tvTextSizeValue)
        tvBgOpacityValue = view.findViewById(R.id.tvBgOpacityValue)
        tvWindowWidthValue = view.findViewById(R.id.tvWindowWidthValue)
        tvWindowHeightValue = view.findViewById(R.id.tvWindowHeightValue)
        sbTextSize = view.findViewById(R.id.sbTextSize)
        sbBgOpacity = view.findViewById(R.id.sbBgOpacity)
        sbWindowWidth = view.findViewById(R.id.sbWindowWidth)
        sbWindowHeight = view.findViewById(R.id.sbWindowHeight)
        rgTextColor = view.findViewById(R.id.rgTextColor)
        rgBgColor = view.findViewById(R.id.rgBgColor)
        rgCloseBehavior = view.findViewById(R.id.rgCloseBehavior)
        switchShowEnglish = view.findViewById(R.id.switchShowEnglish)
        switchPartialTranslation = view.findViewById(R.id.switchPartialTranslation)
        switchDarkTheme = view.findViewById(R.id.switchDarkTheme)
        btnReset = view.findViewById(R.id.btnReset)

        sbTextSize.setOnSeekBarChangeListener(simpleListener { progress ->
            prefs.textSizeSp = Prefs.MIN_TEXT_SIZE + progress
            updateLabels()
        })
        sbBgOpacity.setOnSeekBarChangeListener(simpleListener { progress ->
            prefs.bgAlpha = progress
            updateLabels()
        })
        sbWindowWidth.setOnSeekBarChangeListener(simpleListener { progress ->
            prefs.windowWidthDp = WIDTH_MIN_DP + progress
            updateLabels()
        })
        sbWindowHeight.setOnSeekBarChangeListener(simpleListener { progress ->
            prefs.windowHeightDp = HEIGHT_MIN_DP + progress
            updateLabels()
        })

        rgTextColor.setOnCheckedChangeListener { _, checkedId ->
            if (!binding) {
                textColorOptions.firstOrNull { it.id == checkedId }?.let { prefs.textColor = it.color }
            }
        }
        rgBgColor.setOnCheckedChangeListener { _, checkedId ->
            if (!binding) {
                bgColorOptions.firstOrNull { it.id == checkedId }?.let { prefs.bgColor = it.color }
            }
        }
        rgCloseBehavior.setOnCheckedChangeListener { _, checkedId ->
            if (!binding) {
                prefs.closeBehavior =
                    if (checkedId == R.id.rbCloseWindow) Prefs.CLOSE_WINDOW else Prefs.CLOSE_STOP_SERVICE
            }
        }
        switchShowEnglish.setOnCheckedChangeListener { _, checked ->
            if (!binding) prefs.showEnglish = checked
        }
        switchPartialTranslation.setOnCheckedChangeListener { _, checked ->
            if (!binding) prefs.livePartialTranslation = checked
        }
        switchDarkTheme.setOnCheckedChangeListener { _, checked ->
            if (!binding && prefs.darkTheme != checked) {
                prefs.darkTheme = checked
                FarsiSubApp.applyTheme(requireContext())
                requireActivity().recreate()
            }
        }
        btnReset.setOnClickListener {
            prefs.resetSubtitleSettings()
            bindValues()
            Toast.makeText(requireContext(), "تنظیمات به پیش‌فرض برگشت.", Toast.LENGTH_SHORT).show()
        }

        bindValues()
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) bindValues()
    }

    private fun simpleListener(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !binding) onChange(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
    }

    private fun bindValues() {
        binding = true
        sbTextSize.max = Prefs.MAX_TEXT_SIZE - Prefs.MIN_TEXT_SIZE
        sbTextSize.progress = prefs.textSizeSp - Prefs.MIN_TEXT_SIZE
        sbBgOpacity.max = 100
        sbBgOpacity.progress = prefs.bgAlpha
        sbWindowWidth.max = WIDTH_MAX_DP - WIDTH_MIN_DP
        sbWindowWidth.progress = prefs.windowWidthDp.coerceIn(WIDTH_MIN_DP, WIDTH_MAX_DP) - WIDTH_MIN_DP
        sbWindowHeight.max = HEIGHT_MAX_DP - HEIGHT_MIN_DP
        sbWindowHeight.progress = prefs.windowHeightDp.coerceIn(HEIGHT_MIN_DP, HEIGHT_MAX_DP) - HEIGHT_MIN_DP

        rgTextColor.check(
            textColorOptions.firstOrNull { it.color == prefs.textColor }?.id ?: R.id.rbTextWhite
        )
        rgBgColor.check(
            bgColorOptions.firstOrNull { it.color == prefs.bgColor }?.id ?: R.id.rbBgBlack
        )
        rgCloseBehavior.check(
            if (prefs.closeBehavior == Prefs.CLOSE_WINDOW) R.id.rbCloseWindow else R.id.rbCloseService
        )
        switchShowEnglish.isChecked = prefs.showEnglish
        switchPartialTranslation.isChecked = prefs.livePartialTranslation
        switchDarkTheme.isChecked = prefs.darkTheme
        updateLabels()
        binding = false
    }

    private fun updateLabels() {
        tvTextSizeValue.text = "اندازهٔ نوشته: ${prefs.textSizeSp} sp"
        tvBgOpacityValue.text = "شفافیت پس‌زمینه: ${prefs.bgAlpha}٪"
        tvWindowWidthValue.text = "عرض پنجره: ${prefs.windowWidthDp} dp"
        tvWindowHeightValue.text = "ارتفاع پنجره: ${prefs.windowHeightDp} dp"
    }

    companion object {
        private const val WIDTH_MIN_DP = 200
        private const val WIDTH_MAX_DP = 900
        private const val HEIGHT_MIN_DP = 80
        private const val HEIGHT_MAX_DP = 500
    }
}
