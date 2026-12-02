package com.gininda.tonemaster

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.gininda.tonemaster.audio.NativeEngine
import java.io.File
import java.io.FileOutputStream
import java.io.BufferedInputStream
import java.util.zip.ZipInputStream

/**
 * Offline instrument pack importer.
 * ZIP entries are copied one entry at a time (never copy the ZipInputStream to EOF).
 * Marker #1..#61 maps to MIDI 24..84, matching the current E500 sample map.
 */
object NativePackImporter {
    data class Report(val loaded: Int, val rejected: Int, val message: String)

    private val marker = Regex("Marker\\s*#(\\d+)", RegexOption.IGNORE_CASE)
    private val safeName = Regex("[^A-Za-z0-9._-]")

    fun loadInstalled(context: Context): Int {
        val root = File(context.filesDir, "instruments")
        var loaded = 0
        root.walkTopDown().filter { it.isFile && it.extension.equals("wav", true) }.forEach { file ->
            val note = Regex("note_(\\d+)\\.wav", RegexOption.IGNORE_CASE).find(file.name)?.groupValues?.get(1)?.toIntOrNull()
                ?: marker.find(file.name)?.groupValues?.get(1)?.toIntOrNull()?.plus(23)
                ?: return@forEach
            if (note in 0..127 && NativeEngine.loadSample(note, file.absolutePath)) loaded++
        }
        return loaded
    }

    fun import(context: Context, uri: Uri, displayName: String = "Imported"): Report {
        val resolvedName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: displayName
        val root = File(context.filesDir, "instruments").apply { mkdirs() }
        val packName = resolvedName.substringBeforeLast('.', resolvedName).replace(safeName, "_").ifBlank { "Imported" }
        val packDir = File(root, packName).apply { mkdirs() }
        var loaded = 0
        var rejected = 0
        val input = context.contentResolver.openInputStream(uri) ?: return Report(0, 1, "Cannot open selected file")
        input.use { source ->
            val raw = BufferedInputStream(source)
            raw.mark(8)
            val signature = ByteArray(4)
            val signatureBytes = raw.read(signature)
            raw.reset()
            val isZip = signatureBytes == 4 && signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte()
            if (isZip) {
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        try {
                            if (!entry.isDirectory && entry.name.endsWith(".wav", true)) {
                                val base = entry.name.substringAfterLast('/').substringAfterLast('\\')
                                val markerNo = marker.find(base)?.groupValues?.get(1)?.toIntOrNull()
                                    ?: Regex("^(\\d+)").find(base)?.groupValues?.get(1)?.toIntOrNull()
                                if (markerNo == null || markerNo !in 1..128) {
                                    rejected++
                                } else {
                                    val note = if (markerNo <= 61) markerNo + 23 else markerNo.coerceIn(0, 127)
                                    val target = File(packDir, "note_${note}.wav")
                                    val ok = copyCurrentEntry(zip, target)
                                    if (ok && NativeEngine.loadSample(note, target.absolutePath)) loaded++ else { target.delete(); rejected++ }
                                }
                            }
                        } finally {
                            zip.closeEntry()
                        }
                    }
                }
            } else if (displayName.endsWith(".wav", true) || (signatureBytes == 4 && String(signature, Charsets.US_ASCII) == "RIFF")) {
                val markerNo = marker.find(resolvedName)?.groupValues?.get(1)?.toIntOrNull()
                    ?: Regex("(?:note[_ -]?)?(\\d{1,3})", RegexOption.IGNORE_CASE).find(resolvedName)?.groupValues?.get(1)?.toIntOrNull()
                val note = markerNo?.let { if (it in 1..61) it + 23 else it }
                if (note == null || note !in 0..127) rejected++ else {
                    val target = File(packDir, "note_${note}.wav")
                    val ok = FileOutputStream(target).use { out -> raw.copyTo(out); true }
                    if (ok && NativeEngine.loadSample(note, target.absolutePath)) loaded++ else { target.delete(); rejected++ }
                }
            } else rejected++
        }
        return Report(loaded, rejected, if (loaded > 0) "$loaded samples loaded offline" else "No supported numbered WAV samples found")
    }

    private fun copyCurrentEntry(zip: ZipInputStream, target: File): Boolean {
        return try {
            FileOutputStream(target).use { out ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > 128L * 1024 * 1024) throw IllegalArgumentException("WAV entry too large")
                    out.write(buffer, 0, n)
                }
            }
            isPcm16Wav(target)
        } catch (_: Exception) {
            target.delete()
            false
        }
    }

    /** Current Oboe loader accepts PCM16 mono/stereo RIFF WAV only; reject other formats clearly. */
    private fun isPcm16Wav(file: File): Boolean {
        return try {
            file.inputStream().use { input ->
                val h = ByteArray(44)
                if (input.read(h) < 44) return false
                fun u16(i: Int) = (h[i].toInt() and 255) or ((h[i + 1].toInt() and 255) shl 8)
                String(h, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                    String(h, 8, 4, Charsets.US_ASCII) == "WAVE" &&
                    u16(20) == 1 && (u16(22) == 1 || u16(22) == 2) && u16(34) == 16
            }
        } catch (_: Exception) { false }
    }
}
