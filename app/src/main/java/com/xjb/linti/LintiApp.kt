package com.xjb.linti

import android.app.Application
import android.content.ComponentCallbacks2
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.images.ImageBitmaps
import com.xjb.linti.data.import.PdfPageRenderer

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
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            PdfPageRenderer.clearCache()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ImageBitmaps.clear()
        PdfPageRenderer.clearCache()
    }
}
