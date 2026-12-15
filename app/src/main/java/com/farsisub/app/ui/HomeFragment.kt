package com.farsisub.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.farsisub.app.PermissionUtils
import com.farsisub.app.Prefs
import com.farsisub.app.R
import com.farsisub.app.ServiceSnapshot
import com.farsisub.app.ServiceState
import com.farsisub.app.SubtitleStatus
import com.farsisub.app.service.SubtitleService
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class HomeFragment : Fragment(R.layout.fragment_home) {

    private lateinit var prefs: Prefs
    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var tvPersianLive: TextView
    private lateinit var tvEnglishLive: TextView
    private lateinit var btnStop: MaterialButton
    private lateinit var btnShowOverlay: MaterialButton
    private lateinit var tvOverlayPerm: TextView
    private lateinit var tvMicPerm: TextView
    private lateinit var tvNotifPerm: TextView
    private lateinit var btnOverlayPerm: MaterialButton
    private lateinit var btnMicPerm: MaterialButton
    private lateinit var btnNotifPerm: MaterialButton
    private lateinit var tvLiveDesc: TextView
    private lateinit var btnStartLive: MaterialButton
    private lateinit var btnStartMic: MaterialButton
    private var lastSnapshot: ServiceSnapshot = ServiceState.current()

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                renderPermissions()
                startMicService()
            } else {
                toast("اجازهٔ دسترسی به میکروفون داده نشد.")
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            renderPermissions()
        }

    private val liveConsentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                try {
                    SubtitleService.startLive(requireContext().applicationContext, result.resultCode, data)
                } catch (t: Throwable) {
                    toast("شروع حالت زنده ممکن نشد: ${t.message ?: "نامشخص"}")
                }
            } else {
                toast("اجازهٔ دریافت صدای داخلی داده نشد.")
            }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        cardStatus = view.findViewById(R.id.cardStatus)
        tvStatusTitle = view.findViewById(R.id.tvStatusTitle)
        tvStatusDetail = view.findViewById(R.id.tvStatusDetail)
        tvPersianLive = view.findViewById(R.id.tvPersianLive)
        tvEnglishLive = view.findViewById(R.id.tvEnglishLive)
        btnStop = view.findViewById(R.id.btnStop)
        btnShowOverlay = view.findViewById(R.id.btnShowOverlay)
        tvOverlayPerm = view.findViewById(R.id.tvOverlayPerm)
        tvMicPerm = view.findViewById(R.id.tvMicPerm)
        tvNotifPerm = view.findViewById(R.id.tvNotifPerm)
        btnOverlayPerm = view.findViewById(R.id.btnOverlayPerm)
        btnMicPerm = view.findViewById(R.id.btnMicPerm)
        btnNotifPerm = view.findViewById(R.id.btnNotifPerm)
        tvLiveDesc = view.findViewById(R.id.tvLiveDesc)
        btnStartLive = view.findViewById(R.id.btnStartLive)
        btnStartMic = view.findViewById(R.id.btnStartMic)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            tvLiveDesc.text =
                "این قابلیت به اندروید ۱۰ یا بالاتر نیاز دارد و در این نسخه در دسترس نیست. از حالت مستقل (میکروفون) استفاده کنید."
        }

        btnOverlayPerm.setOnClickListener { PermissionUtils.openOverlaySettings(requireContext()) }
        btnMicPerm.setOnClickListener {
            if (PermissionUtils.hasMic(requireContext())) {
                toast("مجوز میکروفون قبلاً داده شده است.")
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        btnNotifPerm.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        btnStartLive.setOnClickListener { requestStartLive() }
        btnStartMic.setOnClickListener { requestStartMic() }
        btnStop.setOnClickListener {
            SubtitleService.stop(requireContext().applicationContext)
            toast("در حال توقف سرویس…")
        }
        btnShowOverlay.setOnClickListener {
            try {
                SubtitleService.showOverlay(requireContext().applicationContext)
            } catch (t: Throwable) {
                toast("نمایش پنجره ممکن نشد: ${t.message ?: "نامشخص"}")
            }
        }

        ServiceState.liveData.observe(viewLifecycleOwner) { snapshot ->
            lastSnapshot = snapshot
            render(snapshot)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        renderPermissions()
        render(lastSnapshot)
    }

    private fun requestStartLive() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            toast("حالت زنده به اندروید ۱۰ یا بالاتر نیاز دارد.")
            return
        }
        if (!ensureOverlayPermission()) return
        val manager = requireContext()
            .getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            toast("سرویس MediaProjection روی این دستگاه در دسترس نیست.")
            return
        }
        try {
            liveConsentLauncher.launch(manager.createScreenCaptureIntent())
        } catch (t: Throwable) {
            toast("باز کردن پنجرهٔ اجازهٔ سیستم ممکن نشد: ${t.message ?: "نامشخص"}")
        }
    }

    private fun requestStartMic() {
        if (!ensureOverlayPermission()) return
        if (!PermissionUtils.hasMic(requireContext())) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startMicService()
    }

    private fun startMicService() {
        if (!ensureOverlayPermission()) return
        try {
            SubtitleService.startMic(requireContext().applicationContext)
        } catch (t: Throwable) {
            toast("شروع حالت مستقل ممکن نشد: ${t.message ?: "نامشخص"}")
        }
    }

    private fun ensureOverlayPermission(): Boolean {
        if (PermissionUtils.hasOverlay(requireContext())) return true
        toast("اول اجازهٔ «نمایش روی برنامه‌های دیگر» را فعال کنید.")
        PermissionUtils.openOverlaySettings(requireContext())
        return false
    }

    private fun renderPermissions() {
        val context = context ?: return
        val overlay = PermissionUtils.hasOverlay(context)
        tvOverlayPerm.text = "نمایش روی برنامه‌های دیگر: " + if (overlay) "مجاز" else "غیرمجاز"
        btnOverlayPerm.isEnabled = !overlay
        btnOverlayPerm.text = if (overlay) "مجاز است" else "فعال‌سازی"

        val mic = PermissionUtils.hasMic(context)
        tvMicPerm.text = "میکروفون: " + if (mic) "مجاز" else "غیرمجاز"
        btnMicPerm.isEnabled = !mic
        btnMicPerm.text = if (mic) "مجاز است" else "اعطا"

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            tvNotifPerm.text = "اعلان‌ها: در این نسخه مجوز جدا لازم نیست"
            btnNotifPerm.isEnabled = false
            btnNotifPerm.text = "—"
        } else {
            val notif = PermissionUtils.hasNotifications(context)
            tvNotifPerm.text = "اعلان‌ها: " + if (notif) "مجاز" else "غیرمجاز (اختیاری)"
            btnNotifPerm.isEnabled = !notif
            btnNotifPerm.text = if (notif) "مجاز است" else "اعطا"
        }
    }

    private fun render(snapshot: ServiceSnapshot) {
        val context = context ?: return

        val label: String
        val colorRes: Int
        when (snapshot.status) {
            SubtitleStatus.IDLE -> {
                label = "آماده به کار"
                colorRes = R.color.success
            }
            SubtitleStatus.PREPARING -> {
                label = "در حال آماده‌سازی"
                colorRes = R.color.warning
            }
            SubtitleStatus.RECEIVING -> {
                label = "در حال دریافت صدا"
                colorRes = R.color.primary
            }
            SubtitleStatus.RECOGNIZING -> {
                label = "در حال تشخیص گفتار"
                colorRes = R.color.primary
            }
            SubtitleStatus.TRANSLATING -> {
                label = "در حال ترجمه"
                colorRes = R.color.warning
            }
            SubtitleStatus.SHOWING -> {
                label = "نمایش زیرنویس"
                colorRes = R.color.success
            }
            SubtitleStatus.PERMISSION_ERROR -> {
                label = "خطای مجوز"
                colorRes = R.color.error
            }
            SubtitleStatus.MODEL_ERROR -> {
                label = "خطای مدل"
                colorRes = R.color.error
            }
            SubtitleStatus.INTERNET_ERROR -> {
                label = "خطای اینترنت"
                colorRes = R.color.error
            }
            SubtitleStatus.ERROR -> {
                label = "خطا"
                colorRes = R.color.error
            }
        }

        val isError = snapshot.status == SubtitleStatus.PERMISSION_ERROR ||
            snapshot.status == SubtitleStatus.MODEL_ERROR ||
            snapshot.status == SubtitleStatus.INTERNET_ERROR ||
            snapshot.status == SubtitleStatus.ERROR

        tvStatusTitle.text = label
        tvStatusTitle.setTextColor(ContextCompat.getColor(context, colorRes))
        tvStatusDetail.text = snapshot.detail
        cardStatus.strokeColor = ContextCompat.getColor(context, if (isError) R.color.error else R.color.stroke)

        if (snapshot.persian.isNotBlank()) {
            tvPersianLive.text = snapshot.persian
            tvPersianLive.visibility = View.VISIBLE
        } else {
            tvPersianLive.visibility = View.GONE
        }

        if (snapshot.english.isNotBlank() && prefs.showEnglish) {
            tvEnglishLive.text = snapshot.english
            tvEnglishLive.visibility = View.VISIBLE
        } else {
            tvEnglishLive.visibility = View.GONE
        }

        btnStop.visibility = if (snapshot.running) View.VISIBLE else View.GONE
        btnShowOverlay.visibility =
            if (snapshot.running && !snapshot.overlayVisible) View.VISIBLE else View.GONE

        val canStart = !snapshot.running
        btnStartMic.isEnabled = canStart
        btnStartMic.alpha = if (canStart) 1f else 0.45f

        val liveAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        btnStartLive.isEnabled = canStart && liveAvailable
        btnStartLive.alpha = if (canStart && liveAvailable) 1f else 0.45f
    }

    private fun toast(message: String) {
        val c = context ?: return
        Toast.makeText(c, message, Toast.LENGTH_SHORT).show()
    }
}
