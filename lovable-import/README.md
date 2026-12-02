# Lovable import package

This folder prepares the database-backed ToneMaster V3 services for the Lovable integration session.

## Files
- supabase/migrations/202612020001_tonemaster_core.sql: profiles, devices, product, PayPal payment records, signed licences, instrument/beat pack catalogue, entitlements, download events, announcements, support tickets, audit log and RLS.
- supabase/migrations/202612020002_storage_and_releases.sql: private storage bucket and APK/AAB release metadata.
- supabase/migrations/202612020003_api_grants.sql: explicit PostgREST grants for the public/authenticated client roles.
- supabase/migrations/202612020004_integrity_constraints.sql: enforce one active licence per device, one licence per payment, and open-only customer ticket creation.
- supabase/migrations/202612020005_activation_rate_limit.sql: private activation-attempt ledger for rate limiting.
- supabase/migrations/202612020006_customer_account_support.sql: account/support indexes and message constraints.
- supabase/migrations/202612020007_payment_receipts.sql: immutable receipt snapshots generated after verified payment completion.
- supabase/migrations/202612020008_support_thread_seed.sql: preserve initial ticket messages in the support conversation thread.
- supabase/migrations/202612020009_admin_dashboard_metrics.sql: admin-only aggregate sales and operations metrics.
- LOVABLE_BUILD_PROMPT.md: full implementation brief for Lovable's customer portal, owner/admin portal, Supabase Edge Functions and Android integration contract.
- API_CONTRACT.md and LICENSE_FORMAT.md: native API payloads and exact TM1 signing format.
- supabase/functions/: starter Edge Functions for PayPal order creation/webhooks, device-bound licence activation, catalogue, private downloads, app updates, support tickets, admin support replies, announcements, licence revocation, pack publishing, APK/AAB release publishing, pack entitlement management, device/licence status synchronisation, customer account dashboard, profile editing, device management, customer support replies, payment receipt history and owner dashboard analytics.
- supabase/config.toml: JWT verification settings for those functions.

## Important production boundaries
- Main ToneMaster licence price is R400 ZAR (40000 minor units).
- The database stores licence hashes and signed payload metadata; never store or log a raw activation key.
- The Ed25519 private signing key, PayPal secrets and Supabase service-role key must exist only as server-side secrets.
- The Android app contains only the matching Ed25519 public key. The backend signing key must be verified against that exact public key before issuing licences.
- Pack and APK/AAB files are private. The app receives short-lived signed download URLs only after server-side entitlement checks.
- Customers cannot write payment states, licence status, product catalogue, admin roles, pack metadata or audit records directly.
- Admin role assignment is a manual owner-controlled operation. There is no public admin signup.
- PayPal order creation and capture confirmation are server-side. A browser redirect is never proof of payment.
- The current native Android build does not yet connect to this backend. Do not add fake login, checkout or download success states while credentials/endpoints are absent.

## Tomorrow's integration sequence
1. Create the Lovable project and Supabase environment.
2. Apply all nine SQL migrations in numeric order from 001 through 009.
3. Register the owner account and manually assign admin role using the SQL statement in LOVABLE_BUILD_PROMPT.md.
4. Build the customer portal and separate admin portal.
5. Implement Edge Functions and add server secrets.
6. Test PayPal Sandbox, webhook signature verification, licence signing, RLS and private downloads.
7. Only then configure Android with the project URL and anon key, add the INTERNET permission, and implement authenticated cloud sync. Keep local keyboard/audio usable offline.

## Required secrets (server only)
- PAYPAL_CLIENT_ID
- PAYPAL_CLIENT_SECRET
- PAYPAL_WEBHOOK_ID
- PAYPAL_ENV (sandbox until verified live launch)
- APP_ORIGIN
- SUPABASE_ANON_KEY (public key, used by server-side user-token validation)
- TONEMASTER_ED25519_PRIVATE_KEY (must match the public key in NativeLicenceManager.kt)
- SUPABASE_URL
- SUPABASE_SERVICE_ROLE_KEY

Supabase URL and anon key may be used by a client after configuration. Service-role and payment/signing secrets must never enter Android or browser bundles.

## Release warning
The current Android workflow signs the release variant with the Android debug signing key. That is suitable only for controlled sideload testing, not a public production release or Play Store publishing. The workflow now supports owner-controlled production signing through GitHub Actions secrets. Follow the root RELEASE_SIGNING.md guide, preserve the same keystore securely for all future updates, and test upgrade installation from the previous signed build.
