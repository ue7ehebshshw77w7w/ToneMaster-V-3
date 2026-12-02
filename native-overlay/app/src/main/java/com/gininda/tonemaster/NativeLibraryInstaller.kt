package com.gininda.tonemaster

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * First-run library installer. Downloads only packs owned by the signed-in account,
 * verifies the server SHA-256 before extraction, then stores files under filesDir.
 * Tone WAVs are encrypted with the device Keystore key before the install is committed.
 */
object NativeLibraryInstaller {
    data class Progress(val message: String, val percent: Int)
    data class Result(val ok: Boolean, val message: String)

    private const val BASE = "https://xgxkdyaorhgrisrawxhu.supabase.co"
    private const val API_KEY = "sb_publishable_PD4roiPYCa0MPHaLCU3dOQ_YN8E5bo1"
    private const val MAX_ARCHIVE = 3L * 1024L * 1024L * 1024L
    private const val MAX_ENTRY = 128L * 1024L * 1024L
    private const val MAX_ENTRIES = 2500

    fun isInstalled(context: Context): Boolean =
        context.getSharedPreferences("tm_library", Context.MODE_PRIVATE)
            .getBoolean("complete_v1", false) &&
            File(context.filesDir, "library/.complete").isFile

    fun install(context: Context, accessToken: String, deviceId: String, onProgress: (Progress) -> Unit): Result {
        val root = File(context.filesDir, "library")
        val staging = File(context.filesDir, "library_staging")
        return try {
            staging.deleteRecursively()
            staging.mkdirs()
            // Preserve the currently installed beat library while staging updates.
            val stagedBeats = File(staging, "beats")
            val installedBeats = File(context.filesDir, "beats")
            if (installedBeats.isDirectory) installedBeats.copyRecursively(stagedBeats, overwrite = true)
            onProgress(Progress("Checking your purchased sound library…", 3))
            val catalogue = request("$BASE/functions/v1/catalogue", "GET", null, accessToken)
            val packs = catalogue.optJSONArray("packs") ?: return Result(false, "The sound catalogue is unavailable.")
            val owned = (0 until packs.length()).mapNotNull { packs.optJSONObject(it) }
                .filter { it.optBoolean("owned") }
            if (owned.isEmpty()) {
                staging.deleteRecursively()
                return Result(false, "No sound or beat packs are assigned to this account yet. Contact Gininda Music.")
            }
            var done = 0
            val stagedInstrumentIds = mutableListOf<String>()
            owned.forEach { pack ->
                val id = pack.optString("id")
                val kind = pack.optString("kind").lowercase()
                val title = pack.optString("title", "Sound pack")
                if (!id.matches(Regex("^[0-9a-fA-F-]{36}$"))) throw IllegalArgumentException("Invalid pack catalogue entry")
                val existing = File(root, "$id/.installed")
                val expectedHash = pack.optString("sha256")
                if (existing.isFile && existing.readText().trim() == expectedHash && expectedHash.isNotBlank()) {
                    val previousPack = File(root, id)
                    if (previousPack.isDirectory) previousPack.copyRecursively(File(staging, id), overwrite = true)
                    if (kind.contains("tone") || kind.contains("instrument")) {
                        val installedPack = File(context.filesDir, "instruments/$id")
                        if (installedPack.isDirectory) {
                            installedPack.copyRecursively(File(staging, "instrument_staging/$id"), overwrite = true)
                            stagedInstrumentIds += id
                        }
                    }
                    done++
                    return@forEach
                }
                val pct = 8 + (done * 78 / owned.size.coerceAtLeast(1))
                onProgress(Progress("Preparing $title…", pct))
                val signed = request("$BASE/functions/v1/create-pack-download", "POST",
                    JSONObject().put("packId", id).put("deviceId", deviceId).put("appVersion", "3.0.0"), accessToken)
                val url = signed.optString("signedUrl")
                val sha = signed.optString("sha256").lowercase()
                if (url.isBlank() || !sha.matches(Regex("^[a-f0-9]{64}$"))) throw IllegalStateException("Secure download authorisation failed for $title")
                val archive = File(staging, "$id.zip")
                download(url, archive) { received, total ->
                    val fraction = if (total > 0) (received * 100 / total).toInt().coerceIn(0, 100) else 0
                    onProgress(Progress("Downloading $title… $fraction%", pct))
                }
                if (archive.length() > MAX_ARCHIVE || sha256(archive) != sha) throw IllegalStateException("$title failed its integrity check. Please retry.")
                val destination = File(staging, id)
                extract(archive, destination, kind)
                if (kind.contains("tone") || kind.contains("instrument")) {
                    val stagedTone = File(staging, "instrument_staging/$id")
                    stagedTone.parentFile?.mkdirs()
                    if (stagedTone.exists()) stagedTone.deleteRecursively()
                    if (!destination.copyRecursively(stagedTone, overwrite = true)) {
                        throw IllegalStateException("Could not stage instrument pack $title")
                    }
                    stagedInstrumentIds += id
                }
                File(destination, ".installed").writeText(sha)
                archive.delete()
                done++
                onProgress(Progress("Installed $title", 8 + done * 78 / owned.size.coerceAtLeast(1)))
            }
            onProgress(Progress("Finalising secure offline library…", 94))
            if (root.exists()) root.deleteRecursively()
            if (!staging.renameTo(root)) throw IllegalStateException("Could not finish saving the library")
            // Publish staged beats only after the verified pack set has committed.
            val committedBeats = File(root, "beats")
            if (committedBeats.isDirectory) {
                val beatBackup = File(context.filesDir, "beats_previous")
                beatBackup.deleteRecursively()
                if (installedBeats.exists() && !installedBeats.renameTo(beatBackup)) {
                    throw IllegalStateException("Could not safely replace the installed beat library")
                }
                if (!committedBeats.renameTo(installedBeats)) {
                    if (beatBackup.exists()) beatBackup.renameTo(installedBeats)
                    throw IllegalStateException("Could not publish the installed beat library")
                }
                beatBackup.deleteRecursively()
            }
            // Publish verified instrument packs only after the library directory commits.
            val instrumentRoot = File(context.filesDir, "instruments")
            if (stagedInstrumentIds.isNotEmpty() && !instrumentRoot.exists() && !instrumentRoot.mkdirs()) {
                throw IllegalStateException("Could not prepare instrument storage")
            }
            stagedInstrumentIds.forEach { id ->
                val stagedTone = File(root, "instrument_staging/$id")
                val installedTone = File(instrumentRoot, id)
                val backupTone = File(instrumentRoot, ".backup_$id")
                backupTone.deleteRecursively()
                if (installedTone.exists() && !installedTone.renameTo(backupTone)) {
                    throw IllegalStateException("Could not safely replace instrument pack $id")
                }
                if (!stagedTone.renameTo(installedTone)) {
                    if (backupTone.exists()) backupTone.renameTo(installedTone)
                    throw IllegalStateException("Could not publish instrument pack $id")
                }
                backupTone.deleteRecursively()
            }
            File(root, "instrument_staging").deleteRecursively()
            File(root, ".complete").writeText("1")
            context.getSharedPreferences("tm_library", Context.MODE_PRIVATE).edit()
                .putBoolean("complete_v1", true).apply()
            onProgress(Progress("Your library is ready. You can now use ToneMaster offline.", 100))
            Result(true, "Your tones and beats are installed securely on this device.")
        } catch (e: Exception) {
            staging.deleteRecursively()
            Result(false, e.message ?: "Library installation failed. Check your connection and retry.")
        }
    }

    private fun request(url: String, method: String, body: JSONObject?, token: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("apikey", API_KEY)
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/json")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException(try { JSONObject(text).optString("message").ifBlank { "Server request failed ($code)" } } catch (_: Exception) { "Server request failed ($code)" })
            return JSONObject(text)
        } finally { c.disconnect() }
    }

    private fun download(url: String, target: File, progress: (Long, Long) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20000
            c.readTimeout = 60000
            c.instanceFollowRedirects = true
            val total = c.contentLengthLong
            var copied = 0L
            c.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_ARCHIVE) throw IllegalStateException("Pack exceeds the 3 GB download limit")
                        output.write(buffer, 0, n)
                        if (copied % (1024L * 1024L) < buffer.size) progress(copied, total)
                    }
                }
            }
            progress(copied, total)
        } finally { c.disconnect() }
    }

    private fun extract(archive: File, destination: File, kind: String) {
        destination.mkdirs()
        var count = 0
        var total = 0L
        ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                count++
                if (count > MAX_ENTRIES) throw IllegalArgumentException("Pack contains too many files")
                val name = entry.name.replace('\\', '/')
                if (name.startsWith('/') || name.contains(':') || name.split('/').any { it == ".." }) {
                    throw IllegalArgumentException("Pack contains an unsafe file path")
                }
                val output = File(destination, name).canonicalFile
                if (!output.path.startsWith(destination.canonicalPath + File.separator)) throw IllegalArgumentException("Unsafe pack path")
                if (entry.isDirectory) output.mkdirs() else {
                    output.parentFile?.mkdirs()
                    val temp = File(output.parentFile, output.name + ".download")
                    var entryBytes = 0L
                    FileOutputStream(temp).use { out ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            entryBytes += n
                            total += n
                            if (entryBytes > MAX_ENTRY || total > MAX_ARCHIVE) throw IllegalArgumentException("Pack extraction limit exceeded")
                            out.write(buffer, 0, n)
                        }
                    }
                    if (output.extension.equals("wav", true) && (kind.contains("tone") || kind.contains("instrument"))) {
                        val encrypted = File(output.parentFile, output.name + ".tmenc")
                        if (!NativeSecureStorage.encryptFile(temp, encrypted)) throw IllegalStateException("Could not protect an instrument sample")
                        temp.delete()
                        // Keep manifest references consistent with encrypted sample filenames.
                    } else {
                        if (!temp.renameTo(output)) throw IllegalStateException("Could not save a pack file")
                    }
                }
                zip.closeEntry()
            }
        }
        if ((kind.contains("tone") || kind.contains("instrument"))) {
            val manifest = File(destination, "manifest.json")
            if (manifest.isFile && manifest.length() <= 256 * 1024) {
                val json = JSONObject(manifest.readText())
                val samples = json.optJSONArray("samples")
                if (samples != null) for (i in 0 until samples.length()) {
                    val sample = samples.optJSONObject(i) ?: continue
                    val path = sample.optString("file")
                    if (path.endsWith(".wav", true)) sample.put("file", "$path.tmenc")
                }
                manifest.writeText(json.toString())
            }
        }
        if (kind.contains("beat")) {
            val beatRoot = File(destination.parentFile, "beats").apply { mkdirs() }
            val bankDirectoriesReplaced = mutableSetOf<String>()
            val percussionFiles = destination.walkTopDown()
                .filter { it.isFile && it.extension.equals("wav", true) &&
                    it.relativeTo(destination).invariantSeparatorsPath.startsWith("percussion_fx/") }
                .sortedBy { it.name.lowercase() }
                .toList()

            if (percussionFiles.isNotEmpty()) {
                (1..20).forEach { pad -> File(beatRoot, "pad_" + pad.toString().padStart(2, '0') + ".wav").delete() }
                val padCatalog = org.json.JSONArray()
                percussionFiles.take(20).forEachIndexed { index, source ->
                    val padNumber = index + 1
                    val target = File(beatRoot, "pad_" + padNumber.toString().padStart(2, '0') + ".wav")
                    source.copyTo(target, overwrite = true)
                    padCatalog.put(JSONObject().put("pad", padNumber).put("name", source.nameWithoutExtension))
                }
                File(beatRoot, "pad_catalog.json").writeText(padCatalog.toString(2))
            }

            destination.walkTopDown().filter { it.isFile && it.extension.equals("wav", true) }.forEach { file ->
                val relative = file.relativeTo(destination).invariantSeparatorsPath
                if (relative.startsWith("percussion_fx/") || relative.startsWith("reference_samples/")) return@forEach
                var parts = relative.split('/').filter { it.isNotBlank() }
                if (parts.firstOrNull() == "beats") parts = parts.drop(1)
                if (parts.isEmpty()) return@forEach
                val baseName = parts.last()
                val loopNumber = Regex("^(?:loop[_ -]?)?(\\d{1,2})\\.wav$", RegexOption.IGNORE_CASE)
                    .find(baseName)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..15 }
                if (loopNumber != null && parts.size >= 2) {
                    val bankRelative = parts.dropLast(1).joinToString("/")
                    if (bankRelative.isBlank()) return@forEach
                    if (bankDirectoriesReplaced.add(bankRelative)) File(beatRoot, bankRelative).deleteRecursively()
                    val bankDirectory = File(beatRoot, bankRelative).apply { mkdirs() }
                    file.copyTo(File(bankDirectory, "loop_" + loopNumber + ".wav"), overwrite = true)
                } else if (parts.size == 1) {
                    val lower = baseName.lowercase()
                    val pad = Regex("^pad[_ -]?(\\d{1,2})\\.wav$", RegexOption.IGNORE_CASE)
                        .find(baseName)?.groupValues?.get(1)?.toIntOrNull()
                    val target = when {
                        lower == "main_loop.wav" || lower == "loop.wav" -> File(beatRoot, "main_loop.wav")
                        pad != null && pad in 1..20 -> File(beatRoot, "pad_" + pad.toString().padStart(2, '0') + ".wav")
                        else -> null
                    }
                    target?.let { file.copyTo(it, overwrite = true) }
                }
            }
            val indexFile = File(destination, "beats/index.csv")
            if (indexFile.isFile) indexFile.copyTo(File(beatRoot, "bank_index.csv"), overwrite = true)
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
