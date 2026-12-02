package io.github.iakariak.mct

import android.app.Application
import mct.gui.platform.initAndroidPlatform

class MctApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        initAndroidPlatform(this)
    }
}
