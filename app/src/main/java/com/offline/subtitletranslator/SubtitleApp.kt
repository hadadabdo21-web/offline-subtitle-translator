package com.offline.subtitletranslator

import android.app.Application
import com.offline.subtitletranslator.data.SettingsRepository

class SubtitleApp : Application() {
    lateinit var settingsRepository: SettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
    }
}
