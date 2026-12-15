package com.farsisub.app.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.farsisub.app.PermissionUtils
import com.farsisub.app.R
import com.google.android.material.button.MaterialButton

class GuideFragment : Fragment(R.layout.fragment_guide) {

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvMicStatus: TextView
    private lateinit var tvNotifStatus: TextView
    private lateinit var btnOverlay: MaterialButton
    private lateinit var btnMic: MaterialButton
    private lateinit var btnNotif: MaterialButton
    private lateinit var btnAppSettings: MaterialButton

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshPermissions()
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshPermissions()
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        tvOverlayStatus = view.findViewById(R.id.tvGuideOverlayStatus)
        tvMicStatus = view.findViewById(R.id.tvGuideMicStatus)
        tvNotifStatus = view.findViewById(R.id.tvGuideNotifStatus)
        btnOverlay = view.findViewById(R.id.btnGuideOverlay)
        btnMic = view.findViewById(R.id.btnGuideMic)
        btnNotif = view.findViewById(R.id.btnGuideNotif)
        btnAppSettings = view.findViewById(R.id.btnAppSettings)

        btnOverlay.setOnClickListener { PermissionUtils.openOverlaySettings(requireContext()) }
        btnMic.setOnClickListener {
            if (!PermissionUtils.hasMic(requireContext())) {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        btnNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !PermissionUtils.hasNotifications(requireContext())
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        btnAppSettings.setOnClickListener { PermissionUtils.openAppDetails(requireContext()) }

        refreshPermissions()
    }

    override fun onResume() {
        super.onResume()
        if (::tvOverlayStatus.isInitialized) refreshPermissions()
    }

    private fun refreshPermissions() {
        val context = context ?: return
        val overlay = PermissionUtils.hasOverlay(context)
        tvOverlayStatus.text = "نمایش روی برنامه‌های دیگر: " + if (overlay) "مجاز" else "غیرمجاز"
        btnOverlay.isEnabled = !overlay
        btnOverlay.text = if (overlay) "مجاز است" else "تنظیم"

        val mic = PermissionUtils.hasMic(context)
        tvMicStatus.text = "میکروفون: " + if (mic) "مجاز" else "غیرمجاز"
        btnMic.isEnabled = !mic
        btnMic.text = if (mic) "مجاز است" else "اعطا"

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            tvNotifStatus.text = "اعلان‌ها: در این نسخه مجوز جدا لازم نیست"
            btnNotif.isEnabled = false
            btnNotif.text = "—"
        } else {
            val notif = PermissionUtils.hasNotifications(context)
            tvNotifStatus.text = "اعلان‌ها: " + if (notif) "مجاز" else "غیرمجاز (اختیاری)"
            btnNotif.isEnabled = !notif
            btnNotif.text = if (notif) "مجاز است" else "اعطا"
        }
    }
}
