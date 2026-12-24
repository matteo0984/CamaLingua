package com.geminiscreentranslator

import android.app.Application
import com.geminiscreentranslator.data.SettingsStore

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsStore.init(this)
    }
}
