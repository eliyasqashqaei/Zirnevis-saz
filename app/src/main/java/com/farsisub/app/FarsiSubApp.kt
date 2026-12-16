package com.farsisub.app

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

class FarsiSubApp : Application() {

    override fun onCreate() {
        super.onCreate()
        applyTheme(this)
    }

    companion object {
        /** Applies the user's in-app dark/light skin to every activity. */
        fun applyTheme(context: Context) {
            val dark = Prefs(context).darkTheme
            AppCompatDelegate.setDefaultNightMode(
                if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
        }
    }
}
