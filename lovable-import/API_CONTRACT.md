# ToneMaster cloud API contract

Base URL: https://<project-ref>.supabase.co/functions/v1

All customer endpoints require a Supabase Auth access token in Authorization: Bearer <access-token>, except public catalogue and update metadata if the product owner chooses to expose those. Never send the service-role key from the Android client.

## Android-to-backend requests

### POST /activate-license
Request:
{
  "paymentId": "uuid",
  "deviceId": "TM-XXXX-XXXX"
}
Response:
{
  "licenseId": "uuid",
  "status": "active",
  "activationCode": "TM1.<base64url-payload>.<base64url-signature>",
  "deviceId": "TM-XXXX-XXXX"
}
The returned payload must be signed with Ed25519 and match NativeLicenceManager.kt public key. The server must reject unpaid, refunded, already-bound, revoked, or other-user payments.

### GET /catalogue
Response:
{
  "packs": [
    {
      "id": "uuid",
      "kind": "instrument",
      "slug": "e500-fretless",
      "title": "E500 Fretless",
      "version": 1,
      "sizeBytes": 0,
      "sampleOrLoopCount": 60,
      "minAppVersion": "3.0.0",
      "owned": true
    }
  ],
  "announcements": []
}

### POST /create-pack-download
Request:
{
  "packId": "uuid",
  "deviceId": "TM-XXXX-XXXX",
  "appVersion": "3.0.0"
}
Response:
{
  "packId": "uuid",
  "signedUrl": "https://...",
  "expiresAt": "ISO-8601",
  "sha256": "..."
}
The URL must be short-lived. The server verifies user identity and entitlement before creating it.

### POST /check-app-update
Request:
{
  "versionCode": 300,
  "channel": "stable"
}
Response:
{
  "updateAvailable": true,
  "versionName": "3.0.1",
  "versionCode": 301,
  "mandatory": false,
  "minimumSupportedVersion": 300,
  "releaseNotes": "...",
  "downloadUrl": "short-lived signed URL or null",
  "sha256": "..."
}

### GET /catalogue
Can be called without auth for published metadata only. If auth is present, include per-user ownership flags. Never include private storage paths or service credentials.

## Customer website operations
- Supabase Auth handles register/login/logout/verification/password reset.
- create-paypal-order: authenticated POST; body includes productCode only. Server reads price from tm_products.
- paypal-webhook: PayPal server-to-server webhook only; verify signature and idempotency.
- POST /create-support-ticket: authenticated request that creates an open ticket for the caller only; replies are server-side and admin-only.
- Profile update: display_name and phone only.

## Admin website operations
All admin operations must be implemented as server-side functions checking tm_is_admin() and writing tm_admin_audit. Admin role is not inferred from a client-side profile field.
- Upload/publish/unpublish pack metadata and private assets.
- Issue/revoke/rebind licences with a reason and audit event.
- Publish APK/AAB release metadata.
- Reply to support tickets and publish announcements.
- Read sales/payment/device/download analytics.

## Error response
Use a consistent JSON shape:
{
  "error": {
    "code": "PAYMENT_NOT_COMPLETED",
    "message": "Payment must be completed before licence activation."
  }
}
Do not return stack traces, secrets, provider credentials, raw private key material or other users' data.

## Native offline behaviour
Cloud authentication, catalogue, purchases and downloads are optional online capabilities. Audio engine, installed samples, keyboard and locally saved projects must continue working if network requests fail or the user is offline.

## Admin publishing endpoints
- POST /admin-publish-pack: admin-only; publishes a previously uploaded private ZIP after storage-path, file-size, metadata and SHA-256 format checks.
- POST /admin-publish-release: admin-only; publishes a previously uploaded private APK/AAB release after storage-path, file-size, metadata and SHA-256 format checks.
- Browser uploads must use the authenticated admin Supabase session and the private bucket's admin-only storage policy. Calculate SHA-256 before finalization. Android verifies the hash after downloading.

- POST /admin-pack-entitlement: admin-only; grant or revoke a customer's access to a pack with a required reason and audit record.

### POST /sync-device
Request:
{
  "deviceId": "TM-XXXX-XXXX-XXXX-XXXX",
  "appVersion": "3.0.0"
}
Response includes registration state, current server-side licence status, expiry and server check time. A revoked or expired status must be synchronised into the app when online; offline clients cannot know about a new server-side revocation until they reconnect.

## Customer account and device endpoints
- GET /customer-account: authenticated; returns only the caller's profile, devices, licence status metadata, payment history, purchased pack entitlements and recent authorised download history. It never returns signed licence payloads, signatures, hashes or payment-provider payloads.
- PATCH /update-profile: authenticated; update display name and optional phone number with server-side validation.
- GET /manage-devices: authenticated; list only the caller's registered devices.
- POST /manage-devices: authenticated; deactivate one of the caller's devices and revoke active licences assigned to it. Offline devices receive the revocation when they next sync.
- POST /customer-support-reply: authenticated; append a reply only to the caller's own non-closed support ticket. Customer messages are rate limited.

## Payment receipts
- GET /customer-receipts: authenticated; returns the caller's immutable payment receipt history plus the current payment status so refunded receipts can be labelled correctly. Receipts are generated by a database trigger only after a verified PayPal capture marks a payment completed. They are payment receipts, not tax invoices. Existing completed payments are backfilled by migration 007.

## Payment verification
The PayPal webhook validates the capture amount and currency against the server-created order before marking it completed; activation independently checks the paid amount against the current product price.

## Admin dashboard
- GET /admin-dashboard: admin-only; returns aggregate completed/pending/refunded sales, active/revoked licences, device counts, download totals, support ticket counts, published pack/release counts and the latest ten payment summaries. The underlying SQL RPC is executable only by service_role and validates the supplied actor's admin role.
