package com.farsisub.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.farsisub.app.ui.EngineSettingsFragment
import com.farsisub.app.ui.GuideFragment
import com.farsisub.app.ui.HomeFragment
import com.farsisub.app.ui.ModelsFragment
import com.farsisub.app.ui.SubtitleSettingsFragment
import com.farsisub.app.ui.VideoFragment
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {

    private lateinit var bottomNav: BottomNavigationView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bottomNav = findViewById(R.id.bottomNav)
        bottomNav.selectedItemId = R.id.nav_home
        bottomNav.setOnItemSelectedListener { item ->
            val fragment = when (item.itemId) {
                R.id.nav_subtitle -> SubtitleSettingsFragment()
                R.id.nav_video -> VideoFragment()
                R.id.nav_engine -> EngineSettingsFragment()
                R.id.nav_models -> ModelsFragment()
                R.id.nav_guide -> GuideFragment()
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
            bottomNav.selectedItemId = itemId
        }
    }
}
