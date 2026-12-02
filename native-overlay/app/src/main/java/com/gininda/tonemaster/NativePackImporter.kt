package com.gininda.tonemaster

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.gininda.tonemaster.audio.NativeEngine
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Offline instrument importer.
 *
 * Preferred ZIP format:
 *   manifest.json
 *   samples/C3.wav
 *   samples/C4.wav
 *
 * manifest.json:
 * {
 *   "formatVersion": 1,
 *   "instrument": { "name": "Example Piano", "slot": 0 },
 *   "samples": [
 *     { "file": "samples/C3.wav", "midiNote": 48 },
 *     { "file": "samples/C4.wav", "midiNote": 60 }
 *   ]
 * }
 *
 * Legacy numbered/Marker #N E500 packs remain supported as a fallback.
 */
object NativePackImporter {
    data class Report(val loaded: Int, val rejected: Int, val message: String)

    private data class SampleMapping(val relativePath: String, val midiNote: Int, val velocityMin: Int = 1, val velocityMax: Int = 127, val layerIndex: Int = 0, val instrumentSlot: Int = 0)

    private val marker = Regex("Marker\\s*#(\\d+)", RegexOption.IGNORE_CASE)
    private val leadingNumber = Regex("^(\\d+)")
    private val safeName = Regex("[^A-Za-z0-9._-]")
    private const val MAX_ENTRIES = 256
    private const val MAX_SAMPLE_BYTES = 64L * 1024L * 1024L
    private const val MAX_PACK_BYTES = 512L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 256 * 1024

    data class InstalledPack(val id: String, val name: String, val sampleCount: Int, val sizeBytes: Long)

    fun installedPacks(context: Context): List<InstalledPack> {
        val root = File(context.filesDir, "instruments")
        if (!root.isDirectory) return emptyList()
        return root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.map { dir ->
            val manifest = try {
                val file = File(dir, "manifest.json")
                if (file.isFile && file.length() <= MAX_MANIFEST_BYTES) JSONObject(file.readText()) else JSONObject()
            } catch (_: Exception) { JSONObject() }
            val name = manifest.optJSONObject("instrument")?.optString("name")
                ?.takeIf { it.isNotBlank() } ?: dir.name
            val samples = dir.walkTopDown().filter { it.isFile && (it.extension.equals("wav", true) || it.extension.equals("tmenc", true)) }.toList()
            InstalledPack(dir.name, name, samples.size, samples.sumOf { it.length() })
        }?.sortedBy { it.name.lowercase() } ?: emptyList()
    }

    fun deletePack(context: Context, packId: String): Boolean {
        if (packId.isBlank() || packId.contains('/') || packId.contains('\\') || packId.startsWith(".")) return false
        val root = File(context.filesDir, "instruments").canonicalFile
        val target = File(root, packId).canonicalFile
        if (target.parentFile != root || !target.isDirectory) return false
        return target.deleteRecursively()
    }

    fun loadInstalled(context: Context): Int {
        val root = File(context.filesDir, "instruments")
        if (!root.isDirectory) return 0
        var loaded = 0
        root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach { packDir ->
            val mappings = readManifestMappings(packDir)
            val selected = if (mappings.isNotEmpty()) {
                mappings
            } else {
                legacyMappings(packDir)
            }
            selected.forEach { mapping ->
                val file = safeChild(packDir, mapping.relativePath) ?: return@forEach
                var loadFile = file
                var temporary: File? = null
                if (file.extension.equals("tmenc", true)) {
                    temporary = NativeSecureStorage.temporaryPlaintext(context, file)
                    if (!NativeSecureStorage.decryptToFile(file, temporary)) { temporary.delete(); return@forEach }
                    loadFile = temporary
                }
                if (loadFile.isFile && isWaveFile(loadFile) &&
                    NativeEngine.loadSampleLayerForSlot(mapping.instrumentSlot, mapping.midiNote, loadFile.absolutePath, mapping.layerIndex, mapping.velocityMin, mapping.velocityMax)) {
                    loaded++
                }
                temporary?.delete()
            }
        }
        return loaded
    }

    fun import(context: Context, uri: Uri, displayName: String = "Imported", targetSlot: Int? = null): Report {
        if (targetSlot != null && targetSlot !in 0..3) return Report(0, 1, "Instrument slot must be between 0 and 3")
        val resolvedName = context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: displayName

        val root = File(context.filesDir, "instruments")
        if (!root.exists() && !root.mkdirs()) return Report(0, 1, "Cannot create instrument storage")
        val baseName = resolvedName.substringBeforeLast('.', resolvedName)
            .replace(safeName, "_").trim('_').ifBlank { "Imported" }
        val packId = baseName.take(48) + "_" + UUID.randomUUID().toString().take(8)
        val staging = File(root, ".staging_$packId")
        if (!staging.mkdirs()) return Report(0, 1, "Cannot create temporary pack folder")

        var rejected = 0
        var totalBytes = 0L
        val extracted = linkedMapOf<String, File>()
        var manifestBytes: ByteArray? = null
        var singleWav = false

        try {
            val source = context.contentResolver.openInputStream(uri)
                ?: return fail(staging, 1, "Cannot open selected file")
            source.use { stream ->
                val raw = BufferedInputStream(stream)
                raw.mark(8)
                val signature = ByteArray(4)
                val signatureCount = raw.read(signature)
                raw.reset()
                val isZip = signatureCount == 4 &&
                    signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte()

                if (isZip) {
                    ZipInputStream(raw).use { zip ->
                        var entryCount = 0
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            entryCount++
                            if (entryCount > MAX_ENTRIES) throw IllegalArgumentException("Pack contains too many files")
                            try {
                                if (entry.isDirectory) continue
                                val relative = normalizeEntryPath(entry.name)
                                if (relative == null) {
                                    rejected++
                                    continue
                                }
                                if (relative.equals("manifest.json", true)) {
                                    val bytes = readEntryBounded(zip, MAX_MANIFEST_BYTES.toLong())
                                    manifestBytes = bytes
                                } else if (relative.endsWith(".wav", true)) {
                                    if (extracted.containsKey(relative)) {
                                        rejected++
                                        continue
                                    }
                                    val target = safeChild(staging, relative)
                                        ?: throw IllegalArgumentException("Unsafe sample path")
                                    target.parentFile?.mkdirs()
                                    val copied = copyEntryBounded(zip, target, MAX_SAMPLE_BYTES)
                                    totalBytes += copied
                                    if (totalBytes > MAX_PACK_BYTES) throw IllegalArgumentException("Instrument pack is too large")
                                    if (isWaveFile(target)) extracted[relative] = target
                                    else { target.delete(); rejected++ }
                                }
                            } finally {
                                zip.closeEntry()
                            }
                        }
                    }
                } else if (resolvedName.endsWith(".wav", true) ||
                    (signatureCount == 4 && String(signature, Charsets.US_ASCII) == "RIFF")) {
                    singleWav = true
                    val target = File(staging, "sample.wav")
                    FileOutputStream(target).use { out ->
                        val buffer = ByteArray(32 * 1024)
                        var count = 0L
                        while (true) {
                            val n = raw.read(buffer)
                            if (n < 0) break
                            count += n
                            if (count > MAX_SAMPLE_BYTES) throw IllegalArgumentException("WAV file is too large")
                            out.write(buffer, 0, n)
                        }
                        totalBytes = count
                    }
                    if (isWaveFile(target)) extracted["sample.wav"] = target
                    else { target.delete(); rejected++ }
                } else {
                    rejected++
                }
            }

            if (extracted.isEmpty()) return fail(staging, rejected + 1, "No valid WAV samples found")
            val mappings = if (manifestBytes != null) {
                parseManifest(manifestBytes!!, extracted.keys)
            } else if (singleWav) {
                val note = noteFromLegacyName(resolvedName)
                if (note == null) emptyList() else listOf(SampleMapping("sample.wav", note))
            } else {
                legacyMappingsFromFiles(extracted.keys)
            }

            if (mappings.isEmpty()) {
                return fail(staging, rejected + extracted.size, "No valid sample mapping found. Add manifest.json with file and midiNote entries.")
            }
            val groupedMappings = mappings.groupBy { it.midiNote }
            if (groupedMappings.values.any { group ->
                    group.size > 3 || group.sortedBy { it.velocityMin }.zipWithNext().any { (a, b) ->
                        b.velocityMin <= a.velocityMax
                    }
                }) {
                return fail(staging, rejected + 1, "Each MIDI note supports up to three non-overlapping velocity layers")
            }
            val layeredMappings = groupedMappings.values.flatMap { group ->
                group.sortedBy { it.velocityMin }.mapIndexed { index, mapping ->
                    mapping.copy(layerIndex = index)
                }
            }

            val mappingsToInstall = if (targetSlot == null) layeredMappings
                else layeredMappings.map { it.copy(instrumentSlot = targetSlot) }
            // Persist the resolved target slot, not the original manifest slot.
            // Otherwise a pack imported into Bass/Lead would silently return to slot 0
            // the next time the app starts.
            val manifestFile = File(staging, "manifest.json")
            val sourceInstrumentName = try {
                manifestBytes?.let { JSONObject(String(it, Charsets.UTF_8)).optJSONObject("instrument")?.optString("name") }
            } catch (_: Exception) { null }
            val generated = JSONObject()
                .put("formatVersion", 1)
                .put("instrument", JSONObject()
                    .put("name", sourceInstrumentName?.takeIf { it.isNotBlank() } ?: baseName)
                    .put("slot", mappingsToInstall.firstOrNull()?.instrumentSlot ?: 0))
            val sampleArray = org.json.JSONArray()
            mappingsToInstall.forEach { mapping ->
                sampleArray.put(JSONObject()
                    .put("file", mapping.relativePath)
                    .put("midiNote", mapping.midiNote)
                    .put("velocityMin", mapping.velocityMin)
                    .put("velocityMax", mapping.velocityMax))
            }
            generated.put("samples", sampleArray)
            manifestFile.writeText(generated.toString(2))

            val finalDir = File(root, packId)
            if (!staging.renameTo(finalDir)) {
                return fail(staging, rejected + 1, "Could not finalize imported instrument pack")
            }

            var loaded = 0
            var failedLoads = 0
            val storedMappings = mappingsToInstall.map { mapping ->
                val file = safeChild(finalDir, mapping.relativePath)
                if (file != null && file.isFile && NativeEngine.loadSampleLayerForSlot(mapping.instrumentSlot, mapping.midiNote, file.absolutePath, mapping.layerIndex, mapping.velocityMin, mapping.velocityMax)) {
                    loaded++
                    val encrypted = File(file.parentFile, file.name + ".tmenc")
                    if (NativeSecureStorage.encryptFile(file, encrypted) && file.delete()) mapping.copy(relativePath = mapping.relativePath + ".tmenc") else mapping
                } else {
                    failedLoads++
                    mapping
                }
            }
            val finalSamples = org.json.JSONArray()
            storedMappings.forEach { mapping ->
                finalSamples.put(JSONObject().put("file", mapping.relativePath).put("midiNote", mapping.midiNote)
                    .put("velocityMin", mapping.velocityMin).put("velocityMax", mapping.velocityMax))
            }
            generated.put("samples", finalSamples)
            manifestFile.writeText(generated.toString(2))
            val totalRejected = rejected + failedLoads
            return Report(
                loaded,
                totalRejected,
                if (loaded > 0) "$loaded samples installed offline" else "Pack saved but no samples could be loaded"
            )
        } catch (error: Exception) {
            return fail(staging, rejected + 1, error.message ?: "Instrument import failed")
        }
    }

    private fun parseManifest(bytes: ByteArray, availableFiles: Set<String>): List<SampleMapping> {
        if (bytes.isEmpty() || bytes.size > MAX_MANIFEST_BYTES) return emptyList()
        val root = JSONObject(String(bytes, Charsets.UTF_8))
        val version = root.optInt("formatVersion", 1)
        if (version != 1) return emptyList()
        val samples = root.optJSONArray("samples") ?: return emptyList()
        if (samples.length() == 0 || samples.length() > 128) return emptyList()
        val instrument = root.optJSONObject("instrument") ?: JSONObject()
        val instrumentSlot = instrument.optInt("slot", 0)
        if (instrumentSlot !in 0..3) return emptyList()
        val result = mutableListOf<SampleMapping>()
        val usedPaths = mutableSetOf<String>()
        for (i in 0 until samples.length()) {
            val item = samples.optJSONObject(i) ?: return emptyList()
            val rawPath = item.optString("file", "")
            val path = normalizeEntryPath(rawPath) ?: return emptyList()
            val note = if (item.has("midiNote")) item.optInt("midiNote", -1)
                else item.optInt("rootNote", -1)
            val velocityMin = item.optInt("velocityMin", 1)
            val velocityMax = item.optInt("velocityMax", 127)
            if (!(path.endsWith(".wav", true) || path.endsWith(".tmenc", true)) || path !in availableFiles ||
                note !in 0..127 || velocityMin !in 1..127 ||
                velocityMax !in velocityMin..127 || !usedPaths.add(path)) return emptyList()
            result += SampleMapping(path, note, velocityMin, velocityMax, instrumentSlot = instrumentSlot)
        }
        val groups = result.groupBy { it.instrumentSlot to it.midiNote }
        if (groups.values.any { group ->
                group.size > 3 || group.sortedBy { it.velocityMin }.zipWithNext().any { (a, b) ->
                    b.velocityMin <= a.velocityMax
                }
            }) return emptyList()
        return groups.values.flatMap { group ->
            group.sortedBy { it.velocityMin }.mapIndexed { index, mapping ->
                mapping.copy(layerIndex = index)
            }
        }
    }

    private fun readManifestMappings(packDir: File): List<SampleMapping> {
        return try {
            val file = File(packDir, "manifest.json")
            if (!file.isFile || file.length() > MAX_MANIFEST_BYTES) return emptyList()
            parseManifest(file.readBytes(), packDir.walkTopDown()
                .filter { it.isFile && (it.extension.equals("wav", true) || it.extension.equals("tmenc", true)) }
                .map { it.relativeTo(packDir).invariantSeparatorsPath }
                .toSet())
        } catch (_: Exception) { emptyList() }
    }

    private fun legacyMappings(packDir: File): List<SampleMapping> =
        legacyMappingsFromFiles(packDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("wav", true) }
            .map { it.relativeTo(packDir).invariantSeparatorsPath }
            .toList())

    private fun legacyMappingsFromFiles(paths: Collection<String>): List<SampleMapping> {
        val result = mutableListOf<SampleMapping>()
        val usedNotes = mutableSetOf<Int>()
        paths.forEach { path ->
            val note = noteFromLegacyName(path.substringAfterLast('/')) ?: return@forEach
            if (usedNotes.add(note)) result += SampleMapping(path, note)
        }
        return result
    }

    private fun noteFromLegacyName(name: String): Int? {
        marker.find(name)?.groupValues?.get(1)?.toIntOrNull()?.let { number ->
            return if (number in 1..61) number + 23 else number.takeIf { it in 0..127 }
        }
        val number = leadingNumber.find(name)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("(?:note[_ -]?)(\\d{1,3})", RegexOption.IGNORE_CASE)
                .find(name)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        return if (number in 1..61) number + 23 else number.takeIf { it in 0..127 }
    }

    private fun normalizeEntryPath(raw: String): String? {
        val normalized = raw.replace('\\', '/')
        if (normalized.isBlank() || normalized.startsWith('/') ||
            normalized.contains(':') || normalized.split('/').any { it == ".." || it.isBlank() }) return null
        val parts = normalized.split('/').filter { it != "." }
        if (parts.isEmpty() || parts.any { it.startsWith(".") && it != ".samples" }) return null
        return parts.joinToString("/")
    }

    private fun safeChild(parent: File, relative: String): File? {
        val child = File(parent, relative).canonicalFile
        val base = parent.canonicalFile
        return if (child.path.startsWith(base.path + File.separator)) child else null
    }

    private fun copyEntryBounded(zip: ZipInputStream, target: File, maxBytes: Long): Long {
        var total = 0L
        FileOutputStream(target).use { out ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = zip.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw IllegalArgumentException("WAV entry is too large")
                out.write(buffer, 0, count)
            }
        }
        return total
    }

    private fun readEntryBounded(zip: ZipInputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val count = zip.read(buffer)
            if (count < 0) break
            total += count
            if (total > maxBytes) throw IllegalArgumentException("manifest.json is too large")
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun isWaveFile(file: File): Boolean = try {
        file.inputStream().use { input ->
            val header = ByteArray(12)
            input.read(header) == 12 &&
                String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE"
        }
    } catch (_: Exception) { false }

    private fun fail(staging: File, rejected: Int, message: String): Report {
        staging.deleteRecursively()
        return Report(0, rejected, message)
    }
}
