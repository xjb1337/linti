package com.xjb.linti

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.images.ImageBitmaps

class LintiApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
        container = AppContainer(this)
        container.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ImageBitmaps.trimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ImageBitmaps.clear()
    }
}
