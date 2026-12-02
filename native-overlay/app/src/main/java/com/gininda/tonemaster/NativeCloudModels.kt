package com.gininda.tonemaster

/**
 * Typed contract for the future Lovable/Supabase connection.
 * This file deliberately contains no credentials, HTTP client, or fake responses.
 * Configure only the project URL and public anon key after the backend is deployed.
 */
data class NativeCloudConfig(
    val projectUrl: String,
    val anonKey: String
) {
    fun isConfigured(): Boolean =
        projectUrl.startsWith("https://") &&
            projectUrl.removeSuffix("/").contains(".supabase.co") &&
            anonKey.isNotBlank()

    /** Builds only public-client headers; a service-role key is never accepted here. */
    fun publicHeaders(accessToken: String? = null): Map<String, String> {
        require(isConfigured()) { "Cloud project is not configured." }
        return buildMap {
            put("apikey", anonKey)
            put("Content-Type", "application/json")
            if (!accessToken.isNullOrBlank()) put("Authorization", "Bearer $accessToken")
        }
    }
}

object NativeCloudRoutes {
    const val CREATE_PAYPAL_ORDER = "functions/v1/create-paypal-order"
    const val ACTIVATE_LICENSE = "functions/v1/activate-license"
    const val SYNC_DEVICE = "functions/v1/sync-device"
    const val CATALOGUE = "functions/v1/catalogue"
    const val CREATE_PACK_DOWNLOAD = "functions/v1/create-pack-download"
    const val CHECK_APP_UPDATE = "functions/v1/check-app-update"
    const val CREATE_SUPPORT_TICKET = "functions/v1/create-support-ticket"
}

data class NativeCloudAuthUser(
    val id: String,
    val email: String,
    val emailVerified: Boolean
)

data class NativeCloudProfile(
    val userId: String,
    val displayName: String,
    val phone: String?,
    val role: String = "customer"
)

data class NativeCloudPayment(
    val id: String,
    val providerOrderId: String?,
    val amountMinor: Int,
    val currency: String,
    val status: String,
    val createdAt: String,
    val completedAt: String?
)

data class NativeCloudRegisteredDevice(
    val id: String,
    val deviceCode: String,
    val platform: String,
    val appVersion: String?,
    val lastSeenAt: String,
    val revoked: Boolean
)

data class NativeCloudApiError(
    val code: String,
    val message: String
)

data class NativeCloudDeviceRequest(
    val deviceId: String,
    val platform: String = "android",
    val appVersion: String
)

data class NativeCloudDeviceSyncResponse(
    val registered: Boolean,
    val licenseStatus: String,
    val licenseId: String?,
    val expiresAt: String?,
    val serverCheckedAt: String
)

data class NativeCloudLicense(
    val status: String,
    val customer: String = "",
    val deviceId: String = "",
    val activationCode: String? = null,
    val expiresAt: String? = null
)

data class NativeCloudProduct(
    val code: String,
    val name: String,
    val priceMinor: Int,
    val currency: String
)

data class NativeCloudPack(
    val id: String,
    val kind: String,
    val slug: String,
    val title: String,
    val description: String,
    val version: Int,
    val sizeBytes: Long,
    val sampleOrLoopCount: Int,
    val minAppVersion: String,
    val owned: Boolean
)

data class NativeCloudDownload(
    val packId: String,
    val signedUrl: String,
    val expiresAt: String,
    val sha256: String
)

data class NativeCloudRelease(
    val versionName: String,
    val versionCode: Int,
    val releaseNotes: String,
    val minimumSupportedVersion: Int,
    val mandatory: Boolean,
    val downloadUrl: String?,
    val sha256: String
)

data class NativeCloudAnnouncement(
    val id: String,
    val title: String,
    val body: String,
    val severity: String,
    val startsAt: String?,
    val endsAt: String?
)

data class NativeCloudSupportTicket(
    val id: String,
    val subject: String,
    val status: String,
    val createdAt: String,
    val updatedAt: String
)
