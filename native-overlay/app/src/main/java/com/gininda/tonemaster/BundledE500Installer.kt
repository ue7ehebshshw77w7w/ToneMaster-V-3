package com.gininda.tonemaster

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Installs the bundled E500 WAV pack into private app storage on first launch.
 * The archive is packaged at app/src/main/assets/instruments/e500-fretless-pack.zip.
 */
object BundledE500Installer {
    private const val ASSET_PATH = "instruments/e500-fretless-pack.zip"
    private const val DESTINATION_NAME = "E500_Fretless_Bass_No_Modulation"
    private const val MAX_ENTRIES = 128
    private const val MAX_SAMPLE_BYTES = 64L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 512L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 256L * 1024L
    private const val EXPECTED_WAV_COUNT = 60

    fun ensureInstalled(context: Context): Boolean {
        val instrumentsRoot = File(context.filesDir, "instruments")
        val destination = File(instrumentsRoot, DESTINATION_NAME)
        if (isComplete(destination)) return true

        val staging = File(instrumentsRoot, ".staging_e500")
        return try {
            if (!instrumentsRoot.exists() && !instrumentsRoot.mkdirs()) return false
            staging.deleteRecursively()
            if (!staging.mkdirs()) return false

            var entryCount = 0
            var wavCount = 0
            var totalBytes = 0L
            var manifestFound = false

            context.assets.open(ASSET_PATH).use { asset ->
                ZipInputStream(BufferedInputStream(asset)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        entryCount++
                        if (entryCount > MAX_ENTRIES) throw IllegalArgumentException("Bundled E500 pack has too many entries")
                        try {
                            val relative = normalizePath(entry.name)
                                ?: throw IllegalArgumentException("Unsafe path in bundled E500 pack")
                            if (entry.isDirectory) {
                                val directory = safeChild(staging, relative)
                                    ?: throw IllegalArgumentException("Unsafe directory in bundled E500 pack")
                                if (!directory.exists() && !directory.mkdirs()) {
                                    throw IllegalStateException("Cannot create E500 sample directory")
                                }
                            } else if (relative.equals("manifest.json", ignoreCase = true) ||
                                relative.endsWith(".wav", ignoreCase = true)) {
                                val target = safeChild(staging, relative)
                                    ?: throw IllegalArgumentException("Unsafe file in bundled E500 pack")
                                target.parentFile?.let { if (!it.exists() && !it.mkdirs()) {
                                    throw IllegalStateException("Cannot create E500 sample folder")
                                } }
                                val limit = if (relative.equals("manifest.json", ignoreCase = true))
                                    MAX_MANIFEST_BYTES else MAX_SAMPLE_BYTES
                                var copied = 0L
                                FileOutputStream(target).use { output ->
                                    val buffer = ByteArray(32 * 1024)
                                    while (true) {
                                        val count = zip.read(buffer)
                                        if (count < 0) break
                                        copied += count
                                        totalBytes += count
                                        if (copied > limit || totalBytes > MAX_TOTAL_BYTES) {
                                            throw IllegalArgumentException("Bundled E500 pack exceeds its size limit")
                                        }
                                        output.write(buffer, 0, count)
                                    }
                                }
                                if (relative.equals("manifest.json", ignoreCase = true)) {
                                    manifestFound = true
                                } else {
                                    wavCount++
                                }
                            }
                        } finally {
                            zip.closeEntry()
                        }
                    }
                }
            }

            if (!manifestFound || wavCount != EXPECTED_WAV_COUNT) {
                throw IllegalStateException("Bundled E500 pack is incomplete: found $wavCount WAV files")
            }
            File(staging, ".bundled-e500").writeText("E500 Fretless Bass (No Modulation)")
            if (destination.exists()) destination.deleteRecursively()
            if (!staging.renameTo(destination)) {
                throw IllegalStateException("Cannot finish installing E500 sample pack")
            }
            isComplete(destination)
        } catch (_: Exception) {
            staging.deleteRecursively()
            false
        }
    }

    private fun isComplete(directory: File): Boolean =
        directory.isDirectory &&
            File(directory, "manifest.json").isFile &&
            File(directory, ".bundled-e500").isFile

    private fun normalizePath(raw: String): String? {
        val normalized = raw.replace('\\', '/').trimEnd('/')
        if (normalized.isBlank() || normalized.startsWith('/') ||
            normalized.contains(':') ||
            normalized.split('/').any { it == ".." || it.isBlank() }) return null
        val parts = normalized.split('/').filter { it != "." }
        if (parts.isEmpty() || parts.any { it.startsWith(".") && it != ".samples" }) return null
        return parts.joinToString("/")
    }

    private fun safeChild(parent: File, relative: String): File? {
        val child = File(parent, relative).canonicalFile
        val base = parent.canonicalFile
        return if (child.path.startsWith(base.path + File.separator)) child else null
    }
}
