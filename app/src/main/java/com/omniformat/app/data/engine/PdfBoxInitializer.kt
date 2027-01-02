package com.omniformat.app.data.engine

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

/**
 * Process-wide idempotent initializer for pdfbox-android resources.
 * Uses `@Volatile` + `synchronized` so initialization runs once on success and retries cleanly if
 * a prior attempt failed (for example, in unit tests without an application context).
 */
internal object PdfBoxInitializer {
    @Volatile
    private var ready: Boolean = false

    fun ensureReady(context: Context): Boolean {
        if (ready) return true
        synchronized(this) {
            if (ready) return true
            val initialized = runCatching {
                val appCtx = context.applicationContext ?: return@runCatching false
                PDFBoxResourceLoader.init(appCtx)
                true
            }.getOrDefault(false)
            if (initialized) {
                ready = true
            }
            return initialized
        }
    }

    internal fun isReadyForTesting(): Boolean = ready

    internal fun resetForTesting() {
        synchronized(this) {
            ready = false
        }
    }
}
