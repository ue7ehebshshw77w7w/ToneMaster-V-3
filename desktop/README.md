# ToneMaster V3 desktop client integration

## Account entitlement model
A ToneMaster purchase belongs to the signed-in account, not to a single installation. The current account plan allows three active devices. Typical setup: Android phone + Android tablet + one PC. The limit is configurable through `tm_products.max_devices`.

## Device registration contract
Use the authenticated Supabase session and call:

`POST /functions/v1/sync-device`

JSON:
```json
{
  "deviceId": "TM-WIN-<12-TO-16-UPPERCASE-HEX>",
  "platform": "windows",
  "deviceLabel": "Studio PC",
  "appVersion": "3.0.0"
}
```

Supported platform values: `android`, `windows`, `macos`, `linux`, `web`.
The device ID must be stable for the app installation and generated locally using a cryptographically secure random value. Do not use a hardware serial number, MAC address, Windows product ID, or other invasive hardware fingerprint. Store the generated ID in OS-protected app data.

The server serializes registrations per account and rejects a fourth active device. Each device receives its own Ed25519-signed activation token bound to that device ID. The desktop client must verify the token signature against the public key embedded in the native client before enabling audio.

## Device management
`GET /functions/v1/manage-devices` lists the signed-in account's devices.
`POST /functions/v1/manage-devices` with `{ "deviceId": "<tm_devices.id>", "reason": "..." }` deactivates a device and revokes its device licence. Customers can then register a replacement device.

## Library download contract
After successful device sync, call `GET /functions/v1/catalogue`, filter packs where `owned === true`, then call `POST /functions/v1/create-pack-download` for each pack with its pack ID and this device ID. Verify SHA-256 before extraction. Desktop pack files must be stored in the platform's private application-data directory, encrypted at rest with DPAPI (Windows), Keychain (macOS), or libsecret/Secret Service (Linux). Never place sample archives in Downloads, Documents, or a public shared folder.

## Offline behavior
After first successful online activation and complete pack verification, audio playback can work offline. Periodic account/device revalidation may happen when the network returns; do not require internet for every keyboard note or every app launch. A revoked device must stop receiving new signed activations and pack downloads.

## Security
Never embed Supabase service-role credentials, PayPal secrets, or the Ed25519 private signing key in desktop binaries. Only the public Supabase publishable key and Ed25519 public verification key may ship in the client.
