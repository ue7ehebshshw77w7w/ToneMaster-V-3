package com.gininda.tonemaster

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

object NativeLicenceManager {
    private const val PREFS = "tm_native_licence"
    private const val DEVICE_KEY = "device_id"
    private const val LICENCE_KEY = "licence_code"
    private const val PUBLIC_KEY = "_1vgYHTvzTMJ0TAD5-djhTU97YJNDoe-TwqsNPXePuY"
    private val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    data class State(val active: Boolean, val message: String, val customer: String = "", val tier: String = "standard")

    fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(DEVICE_KEY, null)?.let { return it }
        val bytes = ByteArray(10).also { SecureRandom().nextBytes(it) }
        var bits = ""
        bytes.forEach { bits += (it.toInt() and 0xff).toString(2).padStart(8, '0') }
        val encoded = buildString {
            var i = 0
            while (i + 5 <= bits.length) {
                append(alphabet[bits.substring(i, i + 5).toInt(2)])
                i += 5
            }
        }
        val id = "TM-" + encoded.chunked(4).joinToString("-")
        prefs.edit().putString(DEVICE_KEY, id).apply()
        return id
    }

    fun current(context: Context): State {
        val code = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(LICENCE_KEY, null)
            ?: return State(false, "Not activated")
        return verify(context, code, persist = false)
    }

    fun activate(context: Context, code: String): State = verify(context, code, persist = true)

    private fun verify(context: Context, raw: String, persist: Boolean): State {
        val code = raw.trim().replace(Regex("\\s+"), "")
        if (code.startsWith("TM2.")) return State(false, "Old TM2 keys are withdrawn. Request a new device-bound TM1 key.")
        val match = Regex("^TM1\\.([A-Za-z0-9_-]+)\\.([A-Za-z0-9_-]+)$").matchEntire(code)
            ?: return State(false, "Invalid licence format. Paste the complete TM1 code.")
        return try {
            val payloadBytes = Base64.decode(match.groupValues[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val signatureBytes = Base64.decode(match.groupValues[2], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val payload = JSONObject(String(payloadBytes, Charsets.UTF_8))
            if (payload.optString("product") != "ToneMaster") return State(false, "This key is for a different product.")
            val device = deviceId(context)
            if (payload.optString("device") != device) return State(false, "This key belongs to another device. Your Device ID is $device")
            if (signatureBytes.size != 64) return State(false, "Invalid licence signature.")
            val rawKey = Base64.decode(PUBLIC_KEY, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val prefix = byteArrayOf(0x30,0x2a,0x30,0x05,0x06,0x03,0x2b,0x65,0x70,0x03,0x21,0x00)
            val encodedKey = prefix + rawKey
            val publicKey = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(encodedKey))
            val verifier = Signature.getInstance("Ed25519")
            verifier.initVerify(publicKey)
            verifier.update(payloadBytes)
            if (!verifier.verify(signatureBytes)) return State(false, "Licence signature is not valid.")
            if (persist) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(LICENCE_KEY, code).apply()
            State(true, "Activated", payload.optString("customer"), payload.optString("tier", "standard"))
        } catch (_: Exception) {
            State(false, "This Android version could not verify the Ed25519 licence. Update Android or contact Gininda Music.")
        }
    }

    fun deactivate(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(LICENCE_KEY).apply()
    }

    fun requestText(context: Context): String =
        "ToneMaster licence request\nProduct: ToneMaster by Gininda Music; Standard R400 / Pro R600\nDevice ID: ${deviceId(context)}"
}
