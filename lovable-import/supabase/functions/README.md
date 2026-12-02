# Supabase Edge Function handoff

These functions are starter implementation files for the Lovable/Supabase project. They are committed source, not deployed services. Lovable must apply the migrations, configure secrets, deploy functions and test them in the actual project before the Android app connects.

## Included functions
- create-paypal-order
- paypal-webhook
- activate-license
- sync-device
- catalogue
- create-pack-download
- check-app-update
- create-support-ticket
- customer-support-reply
- support-reply
- customer-account
- customer-receipts
- update-profile
- manage-devices
- publish-announcement
- admin-licence-action
- admin-pack-entitlement
- admin-publish-pack
- admin-publish-release
- admin-dashboard

Shared helpers are in _shared/. Supabase JWT verification is configured in config.toml. The PayPal webhook has verify_jwt=false only because PayPal cannot send a Supabase user token; the function verifies PayPal's webhook signature itself.

## Required server environment
- SUPABASE_URL
- SUPABASE_ANON_KEY
- SUPABASE_SERVICE_ROLE_KEY
- APP_ORIGIN
- PAYPAL_ENV (sandbox initially; live only after acceptance tests)
- PAYPAL_CLIENT_ID
- PAYPAL_CLIENT_SECRET
- PAYPAL_WEBHOOK_ID
- TONEMASTER_ED25519_PRIVATE_KEY (Base64-encoded PKCS#8 Ed25519 private key matching the native app public key)

Never place service-role, PayPal client secret, or Ed25519 private key in the web bundle or Android app.

## PayPal webhook
Configure the PayPal webhook URL:
https://<project-ref>.supabase.co/functions/v1/paypal-webhook

Subscribe to:
- PAYMENT.CAPTURE.COMPLETED
- PAYMENT.CAPTURE.REFUNDED
- PAYMENT.CAPTURE.REVERSED

The handler verifies the transmission signature with PayPal and checks capture amount, currency and capture ID against the server-created order before changing payment or licence records. The PayPal webhook validates the capture amount and currency against the server-created order before marking it completed; activation independently checks the paid amount against the current product price. Test duplicate webhook delivery and refund/reversal events in Sandbox.

## Pack and release upload flow
1. An authenticated admin uploads the ZIP/APK/AAB directly to the private tonemaster-private bucket. Storage RLS permits only admins.
2. The admin UI calculates SHA-256 and obtains the exact file size.
3. The admin UI calls admin-publish-pack or admin-publish-release with the private storage path and metadata.
4. The function confirms the object exists and the stored size matches before publishing metadata.
5. The Android app verifies the returned SHA-256 after download.

The publish functions validate the supplied SHA-256 format but do not stream and recompute a multi-gigabyte file hash on the server. The uploader is an owner/admin, and the Android client must verify the digest after download. Do not treat the supplied digest as independently server-verified.

## Licence key setup
The activation function signs the exact payload bytes and verifies each signature against the public key embedded in NativeLicenceManager.kt before saving/returning a TM1 code. Configure a PKCS#8 Ed25519 private key that matches that public key. If it does not match, activation fails closed.

A server-side revoke cannot instantly invalidate a key on a fully offline phone. The app must call sync-device when online and apply the returned revoked/expired status. Do not claim instant offline revocation.

## Deploy and test
After Lovable connects the Supabase project:
1. Apply migrations 001 through 009 in order.
2. Configure all server environment values.
3. Deploy each function listed above.
4. Verify auth and RLS with separate customer accounts and the owner account.
5. Run PayPal Sandbox checkout, verified capture webhook, duplicate webhook and refund tests.
6. Verify TM1 signature with the native Android public key and test wrong-device rejection.
7. Verify non-owner pack download rejection, short URL expiry and SHA-256 verification.
8. Verify admin functions reject a normal customer account.
9. Only switch PAYPAL_ENV to live after all checks pass and business/payment-provider setup is complete.

CI type-checks the TypeScript functions. CI type-checking does not prove that the connected Supabase policies, PayPal credentials, storage objects or live webhooks are configured correctly.

## Customer account features
The customer-account function returns only non-secret account metadata for the authenticated caller. update-profile validates display name and optional phone number. manage-devices supports customer device inventory and deactivation; deactivation also revokes any active licence on that device. customer-support-reply permits replies only to the caller's own non-closed ticket. Device revocations cannot take effect on an offline handset until its next server sync.

## Payment receipts
Migration 007 creates immutable receipt snapshots after a payment transitions to completed. The trigger runs from the verified PayPal webhook's payment update. Existing completed payment rows are backfilled. The customer-receipts endpoint returns only the authenticated user's receipts. These are payment receipts and must not be represented as tax invoices.

## Support conversation history
Migration 008 creates the first conversation message from each ticket's original message and backfills existing tickets. The customer and admin portal should read tm_support_messages in chronological order; do not display the ticket.message separately as a second copy.

## Admin dashboard metrics
Migration 009 adds a security-definer aggregate function that is executable only by service_role and independently verifies the actor's admin role. The admin-dashboard Edge Function also checks the authenticated user before calling it. The browser must call the Edge Function, never the SQL RPC directly.
