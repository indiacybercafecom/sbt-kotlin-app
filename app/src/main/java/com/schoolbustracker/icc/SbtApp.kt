package com.schoolbustracker.icc

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.notifications.NotificationChannels
import com.schoolbustracker.icc.utils.ThemePrefs

class SbtApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(ThemePrefs.mode(this))
        container = AppContainer(this)
        NotificationChannels.create(this)
        // Start session resolution immediately so the splash screen waits on real data.
        container.session
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { container.session.onForeground() }
        })
    }
}
