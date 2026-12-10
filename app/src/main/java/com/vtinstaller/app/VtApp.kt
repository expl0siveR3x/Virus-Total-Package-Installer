package com.vtinstaller.app

import android.app.Application
import com.vtinstaller.app.install.ShizukuSupport

class VtApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ShizukuSupport.initialize(this)
    }
}
