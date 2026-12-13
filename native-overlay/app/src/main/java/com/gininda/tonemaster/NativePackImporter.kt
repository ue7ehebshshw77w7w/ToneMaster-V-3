package com.gininda.tonemaster

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.gininda.tonemaster.audio.NativeEngine
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Installs numbered PCM16 WAV samples into app-private permanent storage.
 * A pack is staged and validated before it replaces an older installed version.
 */
object NativePackImporter {
    data class Report(val loaded: Int, val rejected: Int, val message: String)

    private val marker = Regex("Marker\\s*#(\\d+)", RegexOption.IGNORE_CASE)
    private val safeName = Regex("[^A-Za-z0-9._-]")
    private const val MAX_ENTRY_BYTES = 128L * 1024L * 1024L
    private const val MAX_PACK_BYTES = 1024L * 1024L * 1024L
    private const val MAX_WAV_ENTRIES = 5000

    /** Reloads installed samples from filesDir; no network or temporary cache is needed. */
    fun loadInstalled(context: Context): Int {
        val root = File(context.filesDir, "instruments")
        if (!root.exists()) return 0
        var loaded = 0
        root.walkTopDown()
            .filter { it.isFile && it.extension.equals("wav", true) }
            .sortedBy { it.absolutePath }
            .forEach { file ->
                val note = Regex("note_(\\d+)\\.wav", RegexOption.IGNORE_CASE)
                    .find(file.name)?.groupValues?.get(1)?.toIntOrNull()
                    ?: marker.find(file.name)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it in 1..61) it + 23 else it }
                    ?: return@forEach
                if (note in 0..127 && NativeEngine.loadSample(note, file.absolutePath)) loaded++
            }
        return loaded
    }

    fun import(context: Context, uri: Uri, displayName: String = "Imported"): Report {
        val resolvedName = context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: displayName
        val input = context.contentResolver.openInputStream(uri)
            ?: return Report(0, 1, "Cannot open selected file")
        return input.use { importStream(context, it, resolvedName, displayName) }
    }

    /** Entry point used by the downloader after a complete ZIP has landed in cache. */
    fun importDownloadedFile(context: Context, archive: File, displayName: String): Report {
        if (!archive.isFile || archive.length() <= 0L) return Report(0, 1, "Downloaded pack is empty")
        return FileInputStream(archive).use { importStream(context, it, displayName, displayName) }
    }

    private fun importStream(context: Context, source: InputStream, resolvedName: String, displayName: String): Report {
        val root = File(context.filesDir, "instruments")
        if (!root.exists() && !root.mkdirs()) return Report(0, 1, "Cannot create permanent tone storage")
        val rawPackName = resolvedName.substringBeforeLast('.', resolvedName)
        val packName = rawPackName.replace(safeName, "_").trim('.', '_').take(64).ifBlank { "Imported" }
        val stage = File(root, ".$packName.stage_${UUID.randomUUID().toString().take(8)}")
        val destination = File(root, packName)
        val backup = File(root, ".$packName.backup_${UUID.randomUUID().toString().take(8)}")
        if (!stage.mkdirs()) return Report(0, 1, "Cannot create staging folder")

        var loaded = 0
        var rejected = 0
        var unpackedBytes = 0L
        var wavEntries = 0
        val installedNotes = HashSet<Int>()

        try {
            BufferedInputStream(source).use { buffered ->
                buffered.mark(8)
                val signature = ByteArray(4)
                val signatureBytes = buffered.read(signature)
                buffered.reset()
                val isZip = signatureBytes == 4 && signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte()

                if (isZip) {
                    ZipInputStream(buffered).use { zip ->
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            try {
                                if (!entry.isDirectory && entry.name.endsWith(".wav", true)) {
                                    wavEntries++
                                    if (wavEntries > MAX_WAV_ENTRIES) throw IllegalArgumentException("Pack contains too many WAV files")
                                    val base = entry.name.substringAfterLast('/').substringAfterLast(92.toChar())
                                    val markerNo = marker.find(base)?.groupValues?.get(1)?.toIntOrNull()
                                        ?: Regex("^(\\d+)").find(base)?.groupValues?.get(1)?.toIntOrNull()
                                    val note = markerNo?.let { if (it in 1..61) it + 23 else it }
                                    if (note == null || note !in 0..127 || !installedNotes.add(note)) {
                                        rejected++
                                    } else {
                                        val target = File(stage, "note_$note.wav")
                                        val copied = copyCurrentEntry(zip, target, MAX_ENTRY_BYTES)
                                        unpackedBytes += copied
                                        if (unpackedBytes > MAX_PACK_BYTES) throw IllegalArgumentException("Unpacked pack exceeds 1 GB")
                                        if (copied > 0L && isPcm16Wav(target)) loaded++ else {
                                            target.delete()
                                            installedNotes.remove(note)
                                            rejected++
                                        }
                                    }
                                }
                            } finally {
                                zip.closeEntry()
                            }
                        }
                    }
                } else if (resolvedName.endsWith(".wav", true) ||
                    (signatureBytes == 4 && String(signature, Charsets.US_ASCII) == "RIFF")) {
                    val markerNo = marker.find(resolvedName)?.groupValues?.get(1)?.toIntOrNull()
                        ?: Regex("(?:note[_ -]?)?(\\d{1,3})", RegexOption.IGNORE_CASE)
                            .find(resolvedName)?.groupValues?.get(1)?.toIntOrNull()
                    val note = markerNo?.let { if (it in 1..61) it + 23 else it }
                    if (note == null || note !in 0..127) rejected++
                    else {
                        val target = File(stage, "note_$note.wav")
                        val copied = FileOutputStream(target).buffered().use { output -> buffered.copyTo(output) }
                        if (copied in 45..MAX_ENTRY_BYTES && isPcm16Wav(target)) {
                            loaded++
                            installedNotes.add(note)
                        } else {
                            target.delete()
                            rejected++
                        }
                    }
                } else {
                    rejected++
                }
            }

            if (loaded == 0) {
                stage.deleteRecursively()
                return Report(0, rejected, "No supported numbered PCM16 WAV samples found. Existing installed pack was kept.")
            }

            // Swap only after the new pack is complete; a failed rename restores the old pack.
            var oldMoved = false
            if (destination.exists()) {
                if (!destination.renameTo(backup)) throw IllegalStateException("Could not preserve the previous installed pack")
                oldMoved = true
            }
            if (!stage.renameTo(destination)) {
                if (oldMoved) backup.renameTo(destination)
                throw IllegalStateException("Could not move validated pack into permanent storage")
            }
            if (oldMoved) backup.deleteRecursively()

            var engineLoaded = 0
            destination.listFiles()?.filter { it.isFile && it.name.startsWith("note_") && it.extension.equals("wav", true) }
                ?.forEach { file ->
                    val note = file.name.removePrefix("note_").removeSuffix(".wav").toIntOrNull()
                    if (note != null && NativeEngine.loadSample(note, file.absolutePath)) engineLoaded++
                }
            return Report(engineLoaded, rejected, "$engineLoaded samples installed in permanent offline storage")
        } catch (error: Exception) {
            stage.deleteRecursively()
            if (backup.exists() && !destination.exists()) backup.renameTo(destination)
            return Report(0, rejected + 1, "Pack installation failed: ${error.message ?: error.javaClass.simpleName}. Previous pack was preserved.")
        } finally {
            if (stage.exists()) stage.deleteRecursively()
        }
    }

    private fun copyCurrentEntry(zip: ZipInputStream, target: File, maxBytes: Long): Long {
        var total = 0L
        FileOutputStream(target).buffered().use { out ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = zip.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw IllegalArgumentException("WAV entry exceeds 128 MB")
                out.write(buffer, 0, count)
            }
        }
        return total
    }

    /** Oboe's current decoder accepts PCM16 mono/stereo RIFF WAV. */
    private fun isPcm16Wav(file: File): Boolean = try {
        file.inputStream().use { input ->
            val header = ByteArray(44)
            if (input.read(header) < 44) return false
            fun u16(offset: Int) =
                (header[offset].toInt() and 255) or ((header[offset + 1].toInt() and 255) shl 8)
            String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE" &&
                u16(20) == 1 && (u16(22) == 1 || u16(22) == 2) && u16(34) == 16
        }
    } catch (_: Exception) {
        false
    }
}
