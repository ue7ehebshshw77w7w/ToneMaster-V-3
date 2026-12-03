package com.gininda.tonemaster

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Installs the three original beat collections offline.
 *
 * The source ZIPs remain unchanged in app/src/main/assets/beats/.
 * Each collection is extracted into its own private folder and its loops are
 * also mapped, in archive order, to Beat Station pads 1-20.
 */
object BundledBeatInstaller {
    private val archives = listOf(
        "16_Beat_E500_46-20261124T044052Z-1-001.zip",
        "16_Pop_E500_50-20261124T044148Z-1-001.zip",
        "16_Pop_E500_45-20261124T044128Z-1-001.zip"
    )

    private const val MAX_ENTRIES_PER_ARCHIVE = 64
    private const val MAX_WAV_BYTES = 16L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 64L * 1024L * 1024L
    private const val MAX_BUILT_IN_PADS = 20
    private const val INSTALL_MARKER = ".bundled-beat-collections-v2"

    fun ensureInstalled(context: Context): Boolean {
        val root = File(context.filesDir, "beats")
        val marker = File(root, INSTALL_MARKER)
        if (marker.isFile) {
            val installedPads = marker.readText().trim().toIntOrNull() ?: -1
            if (installedPads in 1..MAX_BUILT_IN_PADS &&
                (1..installedPads).all { pad ->
                    val file = File(root, padName(pad))
                    file.isFile && file.length() > 44L
                }) return true
        }

        val staging = File(root, ".staging_bundled_beats")
        return try {
            if (!root.exists() && !root.mkdirs()) return false
            staging.deleteRecursively()
            if (!staging.mkdirs()) return false

            var totalBytes = 0L
            val collectionFiles = mutableListOf<Pair<String, List<File>>>()

            archives.forEachIndexed { archiveIndex, archiveName ->
                val collectionName = archiveName.removeSuffix(".zip")
                val collectionDir = File(staging, "collections/$collectionName")
                if (!collectionDir.mkdirs()) error("Cannot create beat collection folder")

                val extracted = mutableListOf<Pair<Int, File>>()
                context.assets.open("beats/$archiveName").use { asset ->
                    ZipInputStream(BufferedInputStream(asset)).use { zip ->
                        var entries = 0
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            entries++
                            if (entries > MAX_ENTRIES_PER_ARCHIVE) error("Beat archive contains too many entries")
                            try {
                                if (!entry.isDirectory && entry.name.endsWith(".wav", true)) {
                                    val base = entry.name.substringAfterLast('/')
                                    val loopNumber = Regex("loop([0-9]+)", RegexOption.IGNORE_CASE)
                                        .find(base)?.groupValues?.get(1)?.toIntOrNull()
                                        ?: error("Invalid built-in loop filename: $base")
                                    if (loopNumber !in 1..MAX_BUILT_IN_PADS) error("Built-in loop number out of range")

                                    val outputFile = File(collectionDir, "loop_${loopNumber.toString().padStart(2, '0')}.wav")
                                    if (outputFile.exists()) error("Duplicate loop number in $collectionName")
                                    var copied = 0L
                                    FileOutputStream(outputFile).use { output ->
                                        val buffer = ByteArray(32 * 1024)
                                        while (true) {
                                            val count = zip.read(buffer)
                                            if (count < 0) break
                                            copied += count
                                            totalBytes += count
                                            if (copied > MAX_WAV_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                                error("Built-in beat assets exceed size limit")
                                            }
                                            output.write(buffer, 0, count)
                                        }
                                    }
                                    outputFile.inputStream().use { input ->
                                        val header = ByteArray(12)
                                        if (input.read(header) != 12 ||
                                            String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                                            String(header, 8, 4, Charsets.US_ASCII) != "WAVE") {
                                            error("Invalid built-in WAV: $base")
                                        }
                                    }
                                    extracted.add(loopNumber to outputFile)
                                }
                            } finally {
                                zip.closeEntry()
                            }
                        }
                    }
                }

                val ordered = extracted.sortedBy { it.first }
                if (ordered.isEmpty()) error("No WAV loops found in $archiveName")
                ordered.forEachIndexed { index, item ->
                    if (item.first != index + 1) error("Missing loop ${index + 1} in $archiveName")
                }
                collectionFiles.add(collectionName to ordered.map { it.second })
            }

            val totalPads = collectionFiles.sumOf { it.second.size }
            if (totalPads !in 1..MAX_BUILT_IN_PADS) error("Built-in beat collections contain $totalPads loops; maximum is 20")

            var padNumber = 0
            val manifest = StringBuilder()
            collectionFiles.forEach { (collectionName, files) ->
                manifest.append(collectionName).append('=').append(files.size).append('\n')
                files.forEach { source ->
                    padNumber++
                    val destination = File(staging, padName(padNumber))
                    source.copyTo(destination, overwrite = true)
                }
            }

            File(staging, "collections.txt").writeText(manifest.toString())
            File(staging, ".complete").writeText("$totalPads built-in beat loops")

            val previousCount = marker.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
                ?: if (File(root, ".bundled-e500-beats-v1").isFile) 16 else 0

            val stagedCollections = File(staging, "collections")
            val installedCollections = File(root, "collections")
            if (installedCollections.exists() && !installedCollections.deleteRecursively()) {
                error("Cannot replace installed beat collections")
            }
            stagedCollections.copyRecursively(installedCollections, overwrite = true)

            (1..totalPads).forEach { pad ->
                val destination = File(root, padName(pad))
                if (destination.exists() && !destination.delete()) error("Cannot replace old built-in pad")
                val staged = File(staging, padName(pad))
                if (!staged.isFile || !staged.renameTo(destination)) error("Cannot install built-in beat pad $pad")
            }
            if (previousCount > totalPads) {
                (totalPads + 1..previousCount).forEach { pad ->
                    val stale = File(root, padName(pad))
                    if (stale.exists() && !stale.delete()) error("Cannot remove stale built-in pad $pad")
                }
            }
            File(root, "collections.txt").writeText(manifest.toString())
            marker.writeText(totalPads.toString())
            staging.deleteRecursively()
            true
        } catch (_: Exception) {
            staging.deleteRecursively()
            false
        }
    }

    private fun padName(pad: Int) = "pad_${pad.toString().padStart(2, '0')}.wav"
}
