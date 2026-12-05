package com.schoolbustracker.icc.utils

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit

object ThemePrefs {
    private const val KEY = "night_mode"
    fun mode(context: Context): Int =
        context.getSharedPreferences("sbt_ui", Context.MODE_PRIVATE).getInt(KEY, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun set(context: Context, mode: Int) {
        context.getSharedPreferences("sbt_ui", Context.MODE_PRIVATE).edit { putInt(KEY, mode) }
        AppCompatDelegate.setDefaultNightMode(mode)
    }
}
