package com.gininda.tonemaster

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Downloads a remote tone ZIP to a temporary file, then installs it into filesDir/instruments.
 * The downloaded ZIP is deleted after installation; installed WAVs are never stored in cache.
 */
object NativePackDownloadManager {
    private const val MAX_DOWNLOAD_BYTES = 512L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 60_000

    data class Result(
        val installed: Int,
        val rejected: Int,
        val message: String
    )

    /**
     * Progress is 0..1. The method performs network and extraction work on Dispatchers.IO.
     * Only HTTPS URLs are accepted so pack downloads are not sent over plaintext HTTP.
     */
    suspend fun downloadAndInstall(
        context: Context,
        packId: String,
        displayName: String,
        downloadUrl: String,
        onProgress: (Float) -> Unit = {}
    ): Result = withContext(Dispatchers.IO) {
        val parsed = runCatching { URL(downloadUrl) }.getOrElse {
            return@withContext Result(0, 1, "Invalid download URL")
        }
        if (!parsed.protocol.equals("https", ignoreCase = true)) {
            return@withContext Result(0, 1, "Tone pack downloads require HTTPS")
        }

        val downloadDir = File(context.cacheDir, "pack_downloads")
        if (!downloadDir.exists() && !downloadDir.mkdirs()) {
            return@withContext Result(0, 1, "Cannot create temporary download folder")
        }
        val temporary = File(downloadDir, "${safeFileName(packId)}_${UUID.randomUUID()}.part")
        var connection: HttpURLConnection? = null
        try {
            connection = (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("Accept", "application/zip, application/octet-stream")
                connect()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                return@withContext Result(0, 1, "Download failed: HTTP $status")
            }
            val length = connection.contentLengthLong
            if (length > MAX_DOWNLOAD_BYTES) {
                return@withContext Result(0, 1, "Tone pack download exceeds the 512 MB limit")
            }
            val input = connection.inputStream
            input.use { source ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > MAX_DOWNLOAD_BYTES) {
                            throw IllegalStateException("Tone pack download exceeds the 512 MB limit")
                        }
                        output.write(buffer, 0, count)
                        if (length > 0L) onProgress((copied.toFloat() / length.toFloat()).coerceIn(0f, 0.8f))
                    }
                    output.fd.sync()
                }
            }
            if (temporary.length() == 0L) {
                return@withContext Result(0, 1, "The server returned an empty tone pack")
            }

            onProgress(0.85f)
            val report = NativePackImporter.importDownloadedFile(context, temporary, displayName)
            onProgress(1f)
            Result(report.loaded, report.rejected, report.message)
        } catch (error: Exception) {
            Result(0, 1, "Download or installation failed: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            connection?.disconnect()
            temporary.delete()
        }
    }

    private fun safeFileName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48).ifBlank { "tonepack" }
}
