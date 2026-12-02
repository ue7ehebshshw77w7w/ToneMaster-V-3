# Lovable build brief: ToneMaster V3 production backend + customer/admin portal

Build the database-backed web control centre for the existing native Android app ToneMaster V3 by Gininda Music. This is an integration project, not a redesign or replacement of the native Kotlin/Oboe Android application. Keep the current Android app as the performance client. Build a secure web portal and backend that the Android app can connect to after endpoint configuration.

## Brand and commercial rules
- Product: ToneMaster V3 by Gininda Music.
- Currency: ZAR.
- Current main app licence price: R400 one-time.
- Public business email: ginindamusicandtechnologies@gmail.com.
- WhatsApp: 066 498 8333.
- Visual direction: dark navy/black interface, electric blue controls, restrained warm orange accents, compact responsive layouts.
- The main Android app must never expose admin upload, admin dashboard, or owner-only controls.
- Keep customer and admin experiences separate by role and route protection.

## First setup
1. Create/connect the Lovable-managed Supabase project.
2. Apply all five SQL migrations in lovable-import/supabase/migrations/ in filename order.
3. Confirm RLS is enabled on every customer/business table and private storage bucket tonemaster-private exists.
4. Configure Supabase Auth with email/password registration and login, email verification, password reset, and optional Google OAuth only after credentials are configured.
5. Do not commit secrets. Configure PAYPAL_CLIENT_ID, PAYPAL_CLIENT_SECRET, PAYPAL_WEBHOOK_ID, PAYPAL_ENV, APP_ORIGIN, SUPABASE_URL, SUPABASE_ANON_KEY, SUPABASE_SERVICE_ROLE_KEY, and TONEMASTER_ED25519_PRIVATE_KEY as Edge Function environment values/secrets. The service-role key, PayPal secret and Ed25519 private key must remain server-side only.
6. Do not create a public admin registration route. Promote the first verified owner manually in Supabase SQL editor: update public.tm_profiles set role = 'admin' where user_id = '<verified-owner-auth-uuid>';

## Customer portal
- Register, sign in, sign out, verify email, reset password.
- Customer profile with display name and phone.
- Dashboard showing licence status, bound device, payment history, owned packs, latest announcements, and app version.
- Device page showing registered device IDs and status. Customers may see device IDs but cannot rebind or revoke them themselves.
- Purchase ToneMaster V3 licence for exactly R400 ZAR using PayPal checkout.
- After verified payment, customer enters or confirms Android app Device ID. Server binds one licence to one device and returns signed TM1 activation code.
- Show licence code once after activation, provide copy action, and retain secure status/history server-side. Do not store raw licence keys in logs or analytics.
- Pack catalogue for instrument and beat packs, with description, version, file size, sample/loop count, compatibility, and ownership/download status.
- Downloads must be private and time-limited. Only issue short-lived signed storage URL after checking authenticated user's entitlement.
- Support ticket creation and customer-visible replies.
- Announcements and maintenance notices.

## Owner/admin portal
- Separate /admin routes. Every route and server action must enforce tm_profiles.role = admin server-side. Hiding a button is not authorization.
- Dashboard cards: gross sales, completed payments, pending payments, active licences, revoked licences, registered devices, published packs, download activity, open support tickets.
- Payments table with provider order/capture IDs, amount, currency, customer, status and timestamps. Never let browser mark a PayPal payment completed.
- Licence manager: search by customer/device, issue after verified payment, revoke, inspect status, and audit every privileged action. Do not expose private signing key or service-role key.
- Pack manager: upload instrument ZIPs and beat ZIPs to private storage, validate extension/size/hash/manifest, edit metadata, publish/unpublish, version packs, and view download counts.
- Release manager: upload signed APK/AAB release files to private storage, set version code/name, release notes, minimum supported version, stable/beta channel and mandatory update flag.
- Support inbox: reply, change status, search.
- Announcements manager.
- Admin audit log.
- No client-side admin role editing.

## Backend functions to implement
Implement Supabase Edge Functions (or equivalent Lovable server functions), with shared validation and structured error responses:
1. create-paypal-order: require authenticated user; read active TONEMASTER_V3 product price from DB; create PayPal order using server secrets; persist a created payment row; return provider order ID and approval URL. Ignore client-supplied amount.
2. paypal-webhook: verify PayPal webhook signature using PayPal verification API and configured webhook ID; handle duplicate delivery idempotently; only transition to completed after a verified capture event; store provider IDs and minimal safe metadata; never trust browser success callbacks.
3. activate-license: require authenticated user and completed payment; validate device ID format; bind purchased licence to customer's device; generate TM1 code payload compatible with NativeLicenceManager.kt (product: ToneMaster, device: exact device ID, customer: customer display name); sign exact UTF-8 payload bytes with Ed25519; return TM1.<base64url-no-padding-payload>.<base64url-no-padding-signature>. Private signing key must be a server secret and its public key MUST match the public key embedded in NativeLicenceManager.kt. Never log the full returned key.
4. catalogue: return only published pack metadata and compatible app release metadata.
5. create-pack-download: require auth and active entitlement (or explicit free-pack rule); create download event and return short-lived signed URL from private bucket.
6. check-app-update: return latest published release for requested channel and current version code; never expose permanent storage URL.
7. admin-publish-pack / admin-publish-release: verify admin role server-side, confirm the file exists in private storage and its size matches, validate metadata/hash fields, publish/version the catalogue record, and write audit logs.
10. admin-pack-entitlement: verify admin role and grant/revoke pack access for a customer with a required reason and audit entry. The admin web UI may upload directly to the private bucket using the admin-only storage RLS policy. The admin must calculate SHA-256 before finalization; Android verifies the hash after download.
8. admin-licence-action: verify admin role; issue/revoke/rebind only with audit entries and clear business rules.
9. create-support-ticket: authenticated customer function that creates an open ticket for the caller only. support-reply and publish-announcement remain admin-only.

## Database/security requirements
- Use provided migration schema as source of truth. If adding columns/tables, add a new migration under supabase/migrations/ and document it.
- RLS is mandatory. Customers can read only their own profile, devices, payments, licences, entitlements, downloads and support tickets.
- Customers cannot insert/update payment status, licence status/signatures, admin roles, pack metadata, app releases, audit logs, or storage objects.
- Public/anonymous users can read only active product info, published pack metadata, published announcements and published release metadata. All pack/APK files stay private.
- The service_role key must never appear in browser bundles or Android code.
- Use server-side validation, rate limiting on activation/support/auth-sensitive functions, idempotent webhooks, audit logging, and generic errors that do not leak secrets.
- Do not build fake checkout, fake licence activation, fake sales figures, or placeholder success states. If PayPal secrets are missing, clearly show checkout as not configured.
- Never create a fake payment for testing in production.
- Add tests for RLS boundaries, webhook replay, incorrect signatures, cross-user access, device binding and entitlement download checks.

## Android integration contract
The native app will later be configured with Lovable/Supabase project URL and anon/public key only. Do not put secrets in Android. The app needs endpoints/contracts for account sign-in and registration via Supabase Auth; sync current device ID and app version through the sync-device function, returning current licence/device status; get customer licence state; request/activate a licence for current device; list published instrument/beat packs; obtain short-lived authorised download URLs; check app update metadata; list announcements and support status. Keep offline keyboard/audio working if internet is unavailable. Backend features must fail gracefully and must not block local sound playback.

## Delivery checklist
- Working database schema and migrations applied.
- RLS policies verified with two separate customer accounts and an admin account.
- All Edge Functions deployed and secrets documented.
- PayPal sandbox tested end-to-end before enabling live credentials.
- Admin portal locked down and first owner role assigned manually.
- Storage private and signed downloads tested.
- Android integration API contract documented, but do not claim the Android app is connected until actual URL/key configuration and device testing are completed.
- Include setup guide, environment-variable list, and clear list of anything still waiting on credentials or external verification.
## Customer account screens to build
- Account dashboard: profile summary, current licence state, recent payments, owned packs and registered devices. Load data from GET customer-account; never expose private fields from database rows.
- Edit profile: PATCH update-profile. Show validation errors and success only after the server confirms the update.
- Device management: GET/POST manage-devices. Clearly explain that deactivating a device revokes its active device-bound licence; the old device must reconnect to learn about revocation. Require a confirmation dialog before deactivation.
- Support conversation: show ticket messages in chronological order and allow a customer reply using customer-support-reply. Closed tickets are read-only; create a new ticket for a new issue.

## Payment receipt screen
- Add a customer receipt history screen backed by GET customer-receipts. Show receipt number, product, amount/currency, payment date and provider reference where present. Label these as payment receipts, not tax invoices. Do not fabricate a receipt for pending, failed or refunded payments.

## Payment integrity requirement
The PayPal webhook validates the capture amount and currency against the server-created order before marking it completed; activation independently checks the paid amount against the current product price. Never allow a browser-supplied price to determine the charge or licence issuance. The price comes from the active database product record and PayPal capture is checked server-side.

## Support conversation display
Render the original ticket message and all later customer/admin replies from tm_support_messages ordered by created_at ascending. Migration 008 seeds the original ticket message into the conversation table; do not duplicate it from the ticket row.

## Owner dashboard
Build an admin-only dashboard using GET admin-dashboard. Show payment totals in ZAR using amount_minor divided by 100, active licences, registered/revoked devices, download activity, open support tickets, published packs/releases and recent payment rows. Never use fake demo sales numbers. If the database is empty, show honest zero states. Do not expose the underlying service-role RPC to the browser.
