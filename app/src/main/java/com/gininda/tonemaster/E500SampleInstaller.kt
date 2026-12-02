package com.gininda.tonemaster

import android.content.Context
import android.net.Uri
import com.gininda.tonemaster.audio.NativeEngine
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** Extracts each WAV entry independently and registers it with the native audio engine. */
object E500SampleInstaller {
    private val markerPattern = Regex("Marker\\s*#(\\d+)", RegexOption.IGNORE_CASE)
    private const val MAX_ENTRY_BYTES = 100L * 1024L * 1024L

    fun loadInstalled(context: Context): Int {
        val sampleDir = File(context.filesDir, "instruments/e500_fretless")
        val files = sampleDir.listFiles { file -> file.isFile && file.name.startsWith("note_") && file.name.endsWith(".wav") } ?: return 0
        var loaded = 0
        for (file in files) {
            val midiNote = file.name.removePrefix("note_").removeSuffix(".wav").toIntOrNull() ?: continue
            if (midiNote in 0..127 && NativeEngine.loadSample(midiNote, file.absolutePath)) loaded++
        }
        return loaded
    }

    fun install(context: Context, uri: Uri): Int {
        val sampleDir = File(context.filesDir, "instruments/e500_fretless")
        if (!sampleDir.exists() && !sampleDir.mkdirs()) return 0
        var loaded = 0
        val input = context.contentResolver.openInputStream(uri) ?: return 0
        input.use { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    try {
                        if (!entry.isDirectory && entry.name.endsWith(".wav", ignoreCase = true)) {
                            val marker = markerPattern.find(entry.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
                            if (marker != null && marker in 1..61) {
                                val midiNote = 23 + marker
                                val output = File(sampleDir, "note_$midiNote.wav")
                                var written = 0L
                                FileOutputStream(output).use { fileOut ->
                                    val buffer = ByteArray(16 * 1024)
                                    while (true) {
                                        val count = zip.read(buffer)
                                        if (count < 0) break
                                        written += count
                                        if (written > MAX_ENTRY_BYTES) throw IllegalStateException("Sample entry too large")
                                        fileOut.write(buffer, 0, count)
                                    }
                                }
                                if (written > 44L && NativeEngine.loadSample(midiNote, output.absolutePath)) loaded++
                                else output.delete()
                            }
                        }
                    } finally {
                        zip.closeEntry()
                    }
                }
            }
        }
        return loaded
    }
}
