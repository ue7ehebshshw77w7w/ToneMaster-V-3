package com.gininda.tonemaster

import android.content.Context
import android.net.Uri

/**
 * Backwards-compatible installer facade. All imports now go through the general
 * native offline pack importer instead of the old E500-only ZIP extraction code.
 */
object E500SampleInstaller {
    fun loadInstalled(context: Context): Int = NativePackImporter.loadInstalled(context)

    fun install(context: Context, uri: Uri): Int {
        val displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Imported.zip"
        return NativePackImporter.import(context, uri, displayName).loaded
    }
}
