# TM1 licence signing contract

The native Android verifier is NativeLicenceManager.kt. The backend issuer must match its format exactly.

## Payload
UTF-8 JSON bytes, with fields in this order:
{"product":"ToneMaster","device":"TM-....","customer":"Customer Display Name","tier":"standard|pro"}

- product must be exactly ToneMaster.
- device must exactly match the device ID shown in the Android LICENCE page.
- customer is a display label only. Do not put email, phone, address, or other personal data in the signed payload.
- tier is either `standard` or `pro` and is signed as part of the payload; older payloads without tier default to `standard`.
- Keep the payload compact; do not pretty-print or append a newline before signing.

## Signature and wire format
1. Encode the exact UTF-8 JSON payload bytes using Base64 URL-safe encoding with no padding.
2. Sign those exact payload bytes with Ed25519 using the private key stored only in the server secret TONEMASTER_ED25519_PRIVATE_KEY.
3. Encode the 64-byte Ed25519 signature using Base64 URL-safe encoding with no padding.
4. Return TM1.<payload-base64url>.<signature-base64url>.

The Ed25519 public key embedded in NativeLicenceManager.kt is the verification trust anchor. Before issuing real keys, add a server-side startup/test check proving that the configured private key derives exactly that public key. If it does not match, activation must fail closed.

## Issuance rules
- Only a verified completed PayPal payment may create a paid licence.
- One payment can create at most one licence.
- One device can have at most one active ToneMaster V3 licence under the current one-time licence policy.
- Never trust a browser return URL as proof of payment; verify PayPal webhook signatures.
- Never log or persist the raw TM1 activation code. Persist a SHA-256 hash and safe payload metadata.
- Never ship the private key, service-role key, or PayPal secret in the Android APK, web bundle, Git repository, or logs.
- Revocation is enforced by the cloud service for future online checks. The current offline verifier validates signature and device binding locally, so explain clearly that a fully offline app cannot instantly learn about a later server-side revocation until it reconnects and syncs.
