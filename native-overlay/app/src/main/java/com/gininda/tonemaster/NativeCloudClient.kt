package com.gininda.tonemaster

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

data class NativeCloudResult(val ok: Boolean, val statusCode: Int, val data: JSONObject?, val message: String)

object NativeCloudClient {
    private const val PROJECT_URL = BuildConfig.TM_SUPABASE_URL
    private const val PUBLIC_KEY = BuildConfig.TM_SUPABASE_PUBLISHABLE_KEY
    private const val APP_VERSION = "3.0.0"

    fun isConfigured(): Boolean = NativeCloudConfig(PROJECT_URL, PUBLIC_KEY).isConfigured()

    fun restoreSession(context: Context): NativeCloudSession? {
        val stored = NativeCloudSessionStore.load(context) ?: return null
        if (stored.expiresAtEpochSeconds > System.currentTimeMillis() / 1000L + 60L) return stored
        if (stored.refreshToken.isBlank()) {
            NativeCloudSessionStore.clear(context)
            return null
        }
        val result = request("auth/v1/token?grant_type=refresh_token", "POST",
            JSONObject().put("refresh_token", stored.refreshToken))
        val session = result.data?.let { parseSession(it) }
        if (!result.ok || session == null) {
            NativeCloudSessionStore.clear(context)
            return null
        }
        NativeCloudSessionStore.save(context, session)
        return session
    }

    fun signIn(context: Context, email: String, password: String): NativeCloudResult {
        val result = request("auth/v1/token?grant_type=password", "POST",
            JSONObject().put("email", email.trim()).put("password", password))
        if (result.ok) {
            val session = result.data?.let { parseSession(it) }
            if (session != null) NativeCloudSessionStore.save(context, session)
            else return NativeCloudResult(false, result.statusCode, result.data, "The server did not return a valid session.")
        }
        return result
    }

    fun signUp(context: Context, email: String, password: String): NativeCloudResult {
        val result = request("auth/v1/signup", "POST",
            JSONObject().put("email", email.trim()).put("password", password)
                .put("data", JSONObject().put("display_name", "")))
        if (result.ok) {
            val data = result.data
            if (data != null && data.has("access_token")) {
                val session = parseSession(data)
                if (session != null) NativeCloudSessionStore.save(context, session)
            }
        }
        return result
    }

    fun signOut(context: Context) {
        val session = NativeCloudSessionStore.load(context)
        if (session != null) request("auth/v1/logout", "POST", null, session.accessToken)
        NativeCloudSessionStore.clear(context)
    }

    fun customerAccount(context: Context): NativeCloudResult {
        val session = restoreSession(context)
            ?: return NativeCloudResult(false, 401, null, "Sign in to view your account.")
        return request("functions/v1/customer-account", "GET", null, session.accessToken)
    }

    fun syncDevice(context: Context): NativeCloudResult {
        val session = restoreSession(context)
            ?: return NativeCloudResult(false, 401, null, "Sign in before syncing this device.")
        return request("functions/v1/sync-device", "POST",
            JSONObject().put("deviceId", NativeLicenceManager.deviceId(context)).put("appVersion", APP_VERSION),
            session.accessToken)
    }

    fun catalogue(context: Context): NativeCloudResult {
        val session = restoreSession(context)
        return request("functions/v1/catalogue", "GET", null, session?.accessToken)
    }

    private fun parseSession(json: JSONObject): NativeCloudSession? {
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        if (access.isBlank() || refresh.isBlank()) return null
        val user = json.optJSONObject("user") ?: JSONObject()
        val expiresAt = json.optLong("expires_at",
            System.currentTimeMillis() / 1000L + json.optLong("expires_in", 3600L))
        return NativeCloudSession(access, refresh, expiresAt, user.optString("id"), user.optString("email"))
    }

    private fun request(path: String, method: String, body: JSONObject?, accessToken: String? = null): NativeCloudResult {
        if (!isConfigured()) return NativeCloudResult(false, 0, null, "Cloud account is not configured in this build.")
        var connection: HttpURLConnection? = null
        return try {
            val separator = if (path.startsWith("/")) "" else "/"
            connection = URL(PROJECT_URL.trimEnd('/') + separator + path).openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.connectTimeout = 12000
            connection.readTimeout = 15000
            connection.setRequestProperty("apikey", PUBLIC_KEY)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer " + (accessToken?.takeIf { it.isNotBlank() } ?: PUBLIC_KEY))
            if (body != null && method != "GET") {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input -> BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { it.readText() } }.orEmpty()
            val json = try { if (text.isBlank()) JSONObject() else JSONObject(text) } catch (_: Exception) { JSONObject() }
            if (status in 200..299) NativeCloudResult(true, status, json, "OK")
            else {
                val message = json.optString("msg").ifBlank {
                    json.optString("message").ifBlank {
                        json.optString("error_description").ifBlank {
                            json.optString("error").ifBlank { "Request failed ($status)." }
                        }
                    }
                }
                NativeCloudResult(false, status, json, message)
            }
        } catch (e: Exception) {
            NativeCloudResult(false, 0, null, e.message ?: "Could not reach the ToneMaster server.")
        } finally {
            connection?.disconnect()
        }
    }
}
