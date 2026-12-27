package com.readr.app

import android.app.Application
import com.readr.app.di.AppContainer
import com.readr.app.util.CrashLogger
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class ReadrApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // pdfbox-android needs its context-backed resources (font cache,
        // logging) initialized before any PDF text extraction runs.
        PDFBoxResourceLoader.init(this)
        container = AppContainer(this)
        CrashLogger.install(container.logsDir)
    }
}
