package com.phonepilot.android

import android.app.Application
import com.phonepilot.android.di.AppContainer
import com.phonepilot.android.shell.RootManager
import com.phonepilot.android.shell.ShizukuManager
import com.phonepilot.android.util.RuntimeLog

class PhonePilotApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        RuntimeLog.initialize(this)
        container = AppContainer(this)
        RootManager.init(this)
        ShizukuManager.register(this)
    }
}
