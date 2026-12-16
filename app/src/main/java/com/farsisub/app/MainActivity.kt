package com.farsisub.app

import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.farsisub.app.ui.EngineSettingsFragment
import com.farsisub.app.ui.GuideFragment
import com.farsisub.app.ui.HomeFragment
import com.farsisub.app.ui.ModelsFragment
import com.farsisub.app.ui.SubtitleSettingsFragment
import com.farsisub.app.ui.VideoFragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private lateinit var bottomNav: BottomNavigationView
    private lateinit var guideContainer: View
    private lateinit var btnOpenGuide: MaterialButton
    private var guideOpen = false

    private val guideBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeGuide()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bottomNav = findViewById(R.id.bottomNav)
        guideContainer = findViewById(R.id.guideContainer)
        btnOpenGuide = findViewById(R.id.btnOpenGuide)
        onBackPressedDispatcher.addCallback(this, guideBackCallback)

        btnOpenGuide.setOnClickListener {
            if (guideOpen) closeGuide() else openGuide()
        }

        bottomNav.selectedItemId = R.id.nav_home
        bottomNav.setOnItemSelectedListener { item ->
            closeGuide()
            val fragment = when (item.itemId) {
                R.id.nav_subtitle -> SubtitleSettingsFragment()
                R.id.nav_video -> VideoFragment()
                R.id.nav_engine -> EngineSettingsFragment()
                R.id.nav_models -> ModelsFragment()
                else -> HomeFragment()
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, fragment)
                .commit()
            true
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, HomeFragment())
                .commit()
        }
    }

    /** Lets a fragment (for example the video screen) open another bottom-navigation tab. */
    fun openTab(itemId: Int) {
        if (::bottomNav.isInitialized) {
            closeGuide()
            bottomNav.selectedItemId = itemId
        }
    }

    /** Shows the guide above the current tab; the top bar and bottom navigation stay usable. */
    private fun openGuide() {
        if (guideOpen) return
        guideOpen = true
        guideContainer.visibility = View.VISIBLE
        btnOpenGuide.text = "بستن راهنما"
        guideBackCallback.isEnabled = true
        supportFragmentManager.beginTransaction()
            .replace(R.id.guideContainer, GuideFragment())
            .commit()
    }

    /** Closes the guide overlay and returns to the current tab. */
    fun closeGuide() {
        if (!guideOpen) return
        guideOpen = false
        guideBackCallback.isEnabled = false
        guideContainer.visibility = View.GONE
        btnOpenGuide.text = "راهنما"
        supportFragmentManager.findFragmentById(R.id.guideContainer)?.let { fragment ->
            supportFragmentManager.beginTransaction().remove(fragment).commit()
        }
    }
}
