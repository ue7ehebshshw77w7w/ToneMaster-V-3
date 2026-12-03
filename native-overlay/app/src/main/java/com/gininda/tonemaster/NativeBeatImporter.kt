package com.gininda.tonemaster

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.BufferedInputStream
import java.util.zip.ZipInputStream

/** Safely imports user beat WAVs and numbered loop ZIPs into persistent app-private storage. */
object NativeBeatImporter {
    data class Result(val imported: Int, val rejected: Int, val files: List<File>)

    data class BeatFolder(val id: String, val loopCount: Int, val sizeBytes: Long)

    fun installedFolders(context: Context): List<BeatFolder> {
        val root = File(context.filesDir, "beats")
        if (!root.isDirectory) return emptyList()
        return root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.map { dir ->
            val wavs = dir.listFiles()?.filter { it.isFile && (it.name.endsWith(".tmenc", true) || it.extension.equals("wav", true)) }.orEmpty()
            BeatFolder(dir.name, wavs.size, wavs.sumOf { it.length() })
        }?.filter { it.loopCount > 0 }?.sortedBy { it.id.lowercase() } ?: emptyList()
    }

    fun deleteFolder(context: Context, folderId: String): Boolean {
        if (folderId.isBlank() || folderId.contains('/') || folderId.contains('\\') || folderId.startsWith(".")) return false
        val root = File(context.filesDir, "beats").canonicalFile
        val target = File(root, folderId).canonicalFile
        return target.parentFile == root && target.isDirectory && target.deleteRecursively()
    }

    /** Encrypt imported WAVs at rest. The returned file is safe to retain in app-private storage. */
    fun storeEncrypted(context: Context, plaintext: File): File? {
        if (!plaintext.isFile) return null
        if (!isWave(plaintext)) { plaintext.delete(); return null }
        val encrypted = File(plaintext.parentFile, "${plaintext.nameWithoutExtension}.tmenc")
        if (!NativeSecureStorage.encryptFile(plaintext, encrypted)) { plaintext.delete(); return null }
        if (!plaintext.delete()) {
            encrypted.delete()
            return null
        }
        return encrypted
    }

    /** Materialise a short-lived plaintext cache file only for the native engine's file loader. */
    fun decryptForPlayback(context: Context, source: File): File? {
        if (!source.isFile) return null
        if (!source.name.endsWith(".tmenc", true)) return source // legacy migration path
        val temporary = NativeSecureStorage.temporaryPlaintext(context, source)
        return if (NativeSecureStorage.decryptToFile(source, temporary)) temporary else null
    }

    fun import(context: Context, uris: List<Uri>): Result {
        val root = File(context.filesDir, "beats").apply { mkdirs() }
        val output = mutableListOf<File>()
        var rejected = 0
        uris.forEachIndexed { index, uri ->
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "beat_$index"
            try {
                val stream = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("No input")
                stream.use { source ->
                    val input = BufferedInputStream(source)
                    input.mark(8)
                    val signature = ByteArray(4)
                    val sigRead = input.read(signature)
                    input.reset()
                    val isZip = sigRead == 4 && signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte()
                    if (isZip) {
                        ZipInputStream(input).use { zip ->
                            var entryCount = 0
                            var packBytes = 0L
                            while (true) {
                                val entry = zip.nextEntry ?: break
                                entryCount++
                                if (entryCount > 256) throw IllegalArgumentException("Beat pack has too many files")
                                try {
                                    if (!entry.isDirectory && entry.name.endsWith(".wav", true)) {
                                        val base = entry.name.substringAfterLast('/').substringAfterLast('\\')
                                        val loopNo = Regex("^(\\d+)").find(base)?.groupValues?.get(1)?.toIntOrNull()
                                        if (loopNo != null && loopNo in 1..20) {
                                            val folderName = entry.name.substringBeforeLast('/', "Loops").substringAfterLast('/')
                                                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                            val dir = File(root, folderName).apply { mkdirs() }
                                            val dest = File(dir, "loop_${loopNo}.wav")
                                            FileOutputStream(dest).use { out ->
                                                val buf = ByteArray(32 * 1024); var total = 0L
                                                while (true) {
                                                    val n = zip.read(buf); if (n < 0) break
                                                    total += n; packBytes += n
                                                    if (total > 64L * 1024 * 1024 || packBytes > 512L * 1024 * 1024) throw IllegalArgumentException("Beat pack is too large")
                                                    out.write(buf, 0, n)
                                                }
                                            }
                                            if (isWave(dest)) {
                                                val encrypted = storeEncrypted(context, dest)
                                                if (encrypted != null) output += encrypted else rejected++
                                            } else { dest.delete(); rejected++ }
                                        } else rejected++
                                    }
                                } finally { zip.closeEntry() }
                            }
                        }
                    } else if (name.endsWith(".wav", true)) {
                        val dest = File(root, "beat_${System.currentTimeMillis()}_$index.wav")
                        FileOutputStream(dest).use { out ->
                            val buffer = ByteArray(32 * 1024)
                            var total = 0L
                            while (true) {
                                val n = input.read(buffer); if (n < 0) break
                                total += n
                                if (total > 64L * 1024 * 1024) throw IllegalArgumentException("Beat WAV is too large")
                                out.write(buffer, 0, n)
                            }
                        }
                        if (isWave(dest)) {
                            val encrypted = storeEncrypted(context, dest)
                            if (encrypted != null) output += encrypted else rejected++
                        } else { dest.delete(); rejected++ }
                    } else rejected++
                }
            } catch (_: Exception) { rejected++ }
        }
        return Result(output.size, rejected, output)
    }

    private fun isWave(file: File): Boolean = try {
        file.inputStream().use { input ->
            val h = ByteArray(12); input.read(h) == 12 &&
                String(h, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(h, 8, 4, Charsets.US_ASCII) == "WAVE"
        }
    } catch (_: Exception) { false }
}
