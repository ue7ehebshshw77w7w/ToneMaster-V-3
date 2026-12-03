package com.gininda.tonemaster

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Installs the three built-in E500 beat collections into pads 1-16.
 * Add the original ZIPs unchanged under app/src/main/assets/beats/.
 * Installation is offline, private to the app, and safe to repeat.
 */
object BundledBeatInstaller {
    private val archives = listOf(
        "16_Beat_E500_46-20261124T044052Z-1-001.zip",
        "16_Beat_E500_50-20261124T044124Z-1-001.zip",
        "16_Pop_E500_45-20261124T044128Z-1-001.zip"
    )
    private const val MAX_ENTRIES = 64
    private const val MAX_WAV_BYTES = 16L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 64L * 1024L * 1024L
    private const val EXPECTED_LOOPS = 16

    fun ensureInstalled(context: Context): Boolean {
        val root = File(context.filesDir, "beats")
        val marker = File(root, ".bundled-e500-beats-v1")
        if (marker.isFile && (1..EXPECTED_LOOPS).all { pad ->
                val f = File(root, "pad_${pad.toString().padStart(2, '0')}.wav")
                f.isFile && f.length() > 44L
            }) return true

        val staging = File(root, ".staging_bundled_beats")
        return try {
            if (!root.exists() && !root.mkdirs()) return false
            staging.deleteRecursively()
            if (!staging.mkdirs()) return false
            var totalBytes = 0L
            archives.forEachIndexed { archiveIndex, archive ->
                context.assets.open("beats/$archive").use { asset ->
                    ZipInputStream(BufferedInputStream(asset)).use { zip ->
                        var entries = 0
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            entries++
                            if (entries > MAX_ENTRIES) error("Beat archive contains too many entries")
                            try {
                                if (!entry.isDirectory && entry.name.endsWith(".wav", true)) {
                                    val base = entry.name.substringAfterLast('/').substringAfterLast('\\\\')
                                    val loopNumber = Regex("loop(\\d+)", RegexOption.IGNORE_CASE)
                                        .find(base)?.groupValues?.get(1)?.toIntOrNull()
                                    if (loopNumber == null || loopNumber !in 1..6) error("Invalid built-in loop filename")
                                    val outFile = File(staging, "source_${archiveIndex}_loop_${loopNumber}.wav")
                                    if (outFile.exists()) error("Duplicate built-in loop number")
                                    var copied = 0L
                                    FileOutputStream(outFile).use { output ->
                                        val buffer = ByteArray(32 * 1024)
                                        while (true) {
                                            val n = zip.read(buffer)
                                            if (n < 0) break
                                            copied += n
                                            totalBytes += n
                                            if (copied > MAX_WAV_BYTES || totalBytes > MAX_TOTAL_BYTES) error("Built-in beat assets exceed size limit")
                                            output.write(buffer, 0, n)
                                        }
                                    }
                                    outFile.inputStream().use { input ->
                                        val header = ByteArray(12)
                                        if (input.read(header) != 12 ||
                                            String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                                            String(header, 8, 4, Charsets.US_ASCII) != "WAVE") error("Invalid built-in WAV")
                                    }
                                }
                            } finally { zip.closeEntry() }
                        }
                    }
                }
            }
            var padNumber = 0
            archives.forEachIndexed { archiveIndex, _ ->
                val loopLimit = if (archiveIndex == 2) 4 else 6
                (1..loopLimit).forEach { loopNumber ->
                    padNumber++
                    val source = File(staging, "source_${archiveIndex}_loop_${loopNumber}.wav")
                    val destination = File(staging, "pad_${padNumber.toString().padStart(2, '0')}.wav")
                    if (!source.isFile || !source.renameTo(destination)) error("Missing built-in loop $loopNumber in archive $archiveIndex")
                }
            }
            if (padNumber != EXPECTED_LOOPS) error("Expected 16 built-in beat loops, found $padNumber")
            File(staging, ".complete").writeText("16 E500 beat loops")
            (1..EXPECTED_LOOPS).forEach { pad ->
                val destination = File(root, "pad_${pad.toString().padStart(2, '0')}.wav")
                if (destination.exists() && !destination.delete()) error("Cannot replace old built-in pad")
                if (!File(staging, destination.name).renameTo(destination)) error("Cannot install built-in beat pad")
            }
            marker.writeText("16")
            staging.deleteRecursively()
            true
        } catch (_: Exception) {
            staging.deleteRecursively()
            false
        }
    }
}
