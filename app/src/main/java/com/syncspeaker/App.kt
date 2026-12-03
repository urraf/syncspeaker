package com.syncspeaker

import android.app.Application
import com.syncspeaker.host.YouTube

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Thread { YouTube.init() }.start()
    }
}
