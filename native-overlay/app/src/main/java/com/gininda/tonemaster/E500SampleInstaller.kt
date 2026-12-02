package com.gininda.tonemaster

import android.content.Context
import android.net.Uri
import com.gininda.tonemaster.audio.NativeEngine
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** Copies the supplied original WAV files unchanged into private app storage and registers them with Oboe. */
object E500SampleInstaller {
    private val markerPattern = Regex("Marker\\s*#(\\d+)", RegexOption.IGNORE_CASE)

    fun loadInstalled(context: Context): Int {
        val sampleDir = File(context.filesDir, "instruments/e500_fretless")
        val files = sampleDir.listFiles { file -> file.isFile && file.name.startsWith("note_") && file.name.endsWith(".wav") } ?: return 0
        var loaded = 0
        for (file in files) {
            val midiNote = file.name.removePrefix("note_").removeSuffix(".wav").toIntOrNull() ?: continue
            if (NativeEngine.loadSample(midiNote, file.absolutePath)) loaded++
        }
        return loaded
    }

    fun install(context: Context, uri: Uri): Int {
        var loaded = 0
        val sampleDir = File(context.filesDir, "instruments/e500_fretless")
        if (!sampleDir.exists()) sampleDir.mkdirs()
        val input = context.contentResolver.openInputStream(uri) ?: return 0
        input.use { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.endsWith(".wav", ignoreCase = true)) {
                        val marker = markerPattern.find(entry.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        if (marker != null && marker in 1..61) {
                            val midiNote = 23 + marker
                            val output = File(sampleDir, "note_$midiNote.wav")
                            FileOutputStream(output).use { fileOut -> zip.copyTo(fileOut) }
                            if (NativeEngine.loadSample(midiNote, output.absolutePath)) loaded++
                        }
                    }
                    zip.closeEntry()
                }
            }
        }
        return loaded
    }
}
