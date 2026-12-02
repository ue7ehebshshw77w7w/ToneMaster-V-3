import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireEnvironment, requireUser } from "../_shared/supabase.ts";

const NATIVE_PUBLIC_KEY = "_1vgYHTvzTMJ0TAD5-djhTU97YJNDoe-TwqsNPXePuY";
const ED25519_SPKI_PREFIX = new Uint8Array([0x30,0x2a,0x30,0x05,0x06,0x03,0x2b,0x65,0x70,0x03,0x21,0x00]);

function decodeBase64(value: string): Uint8Array {
  const clean = value.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "")
    .replace(/-/g, "+").replace(/_/g, "/");
  const padded = clean + "=".repeat((4 - clean.length % 4) % 4);
  const binary = atob(padded);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

function base64Url(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function hex(bytes: Uint8Array): string {
  return Array.from(bytes).map((byte) => byte.toString(16).padStart(2, "0")).join("");
}

async function signNativePayload(payloadBytes: Uint8Array): Promise<Uint8Array> {
  const privateBytes = decodeBase64(requireEnvironment("TONEMASTER_ED25519_PRIVATE_KEY"));
  const privateBuffer = privateBytes.slice().buffer as ArrayBuffer;
  const payloadBuffer = payloadBytes.slice().buffer as ArrayBuffer;
  const privateKey = await crypto.subtle.importKey("pkcs8", privateBuffer, { name: "Ed25519" }, false, ["sign"]);
  const signature = new Uint8Array(await crypto.subtle.sign("Ed25519", privateKey, payloadBuffer));
  const publicRaw = decodeBase64(NATIVE_PUBLIC_KEY);
  const publicBuffer = new Uint8Array([...ED25519_SPKI_PREFIX, ...publicRaw]).buffer as ArrayBuffer;
  const publicKey = await crypto.subtle.importKey("spki", publicBuffer, { name: "Ed25519" }, false, ["verify"]);
  const signatureBuffer = signature.slice().buffer as ArrayBuffer;
  const matchesNativeApp = await crypto.subtle.verify("Ed25519", publicKey, signatureBuffer, payloadBuffer);
  if (!matchesNativeApp) throw new Error("Configured signing key does not match native verifier.");
  return signature;
}

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const body = await request.json();
    const paymentId = typeof body.paymentId === "string" ? body.paymentId : "";
    const deviceId = typeof body.deviceId === "string" ? body.deviceId.trim().toUpperCase() : "";
    const appVersion = typeof body.appVersion === "string" ? body.appVersion.slice(0, 32) : null;
    if (!/^[0-9a-f-]{36}$/i.test(paymentId)) return safeError(null, "PAYMENT_ID_INVALID", 400, "Choose a valid completed payment.");
    if (!/^TM(?:-[A-Z0-9]{4}){4}$/.test(deviceId)) return safeError(null, "DEVICE_ID_INVALID", 400, "Enter the Device ID shown in the ToneMaster app.");

    const { error: attemptInsertError } = await adminDb.from("tm_activation_attempts").insert({
      user_id: user.id, payment_id: paymentId, device_code: deviceId
    });
    if (attemptInsertError) return safeError(attemptInsertError, "ACTIVATION_RATE_CHECK_FAILED", 500, "Activation is temporarily unavailable.");
    const rateWindow = new Date(Date.now() - 15 * 60 * 1000).toISOString();
    const { count: recentAttempts, error: rateError } = await adminDb.from("tm_activation_attempts")
      .select("id", { count: "exact", head: true }).eq("user_id", user.id).gte("created_at", rateWindow);
    if (rateError) return safeError(rateError, "ACTIVATION_RATE_CHECK_FAILED", 500, "Activation is temporarily unavailable.");
    if ((recentAttempts ?? 0) > 8) return safeError(null, "ACTIVATION_RATE_LIMITED", 429, "Too many activation attempts. Wait a few minutes and try again.");

    const { data: payment, error: paymentError } = await adminDb.from("tm_payments")
      .select("id,user_id,product_id,status,amount_minor,currency").eq("id", paymentId).maybeSingle();
    if (paymentError || !payment || payment.user_id !== user.id || payment.status !== "completed") {
      return safeError(paymentError, "PAYMENT_NOT_COMPLETED", 403, "A verified completed ToneMaster payment is required.");
    }
    const { data: product, error: productError } = await adminDb.from("tm_products")
      .select("code,price_minor,currency").eq("id", payment.product_id).maybeSingle();
    if (productError || product?.code !== "TONEMASTER_V3") {
      return safeError(productError, "PRODUCT_INVALID", 403, "This payment cannot activate ToneMaster V3.");
    }
    if (payment.amount_minor !== product.price_minor || payment.currency.trim() !== product.currency.trim()) {
      return safeError(null, "PAYMENT_AMOUNT_INVALID", 403, "The completed payment amount does not match the ToneMaster licence price.");
    }

    const { data: existingLicense, error: licenseLookupError } = await adminDb.from("tm_licenses")
      .select("id,status,device_id").eq("payment_id", paymentId).maybeSingle();
    if (licenseLookupError) return safeError(licenseLookupError, "LICENSE_LOOKUP_FAILED", 500, "Licence status could not be checked.");
    if (existingLicense?.status === "revoked" || existingLicense?.status === "expired") {
      return safeError(null, "LICENSE_NOT_REACTIVATABLE", 403, "This licence is no longer active. Contact support.");
    }
    if (existingLicense?.status === "active" && existingLicense.device_id) {
      const { data: boundDevice } = await adminDb.from("tm_devices")
        .select("device_code").eq("id", existingLicense.device_id).maybeSingle();
      if (boundDevice?.device_code !== deviceId) {
        return safeError(null, "PAYMENT_ALREADY_ACTIVATED", 409, "This purchase has already been activated on another device.");
      }
    }

    let { data: device, error: deviceError } = await adminDb.from("tm_devices")
      .select("id,user_id,revoked_at").eq("device_code", deviceId).maybeSingle();
    if (deviceError) return safeError(deviceError, "DEVICE_LOOKUP_FAILED", 500, "Device registration could not be checked.");
    if (device && device.user_id !== user.id) return safeError(null, "DEVICE_OWNED_BY_ANOTHER_ACCOUNT", 409, "This device is already registered to another account.");
    if (device?.revoked_at) return safeError(null, "DEVICE_REVOKED", 403, "This device has been revoked. Contact support.");
    if (!device) {
      const { data: createdDevice, error: createDeviceError } = await adminDb.from("tm_devices")
        .insert({ user_id: user.id, device_code: deviceId, platform: "android", app_version: appVersion })
        .select("id,user_id,revoked_at").single();
      if (createDeviceError || !createdDevice) return safeError(createDeviceError, "DEVICE_REGISTER_FAILED", 500, "Device registration failed. Please try again.");
      device = createdDevice;
    } else {
      const { error: deviceUpdateError } = await adminDb.from("tm_devices")
        .update({ app_version: appVersion, last_seen_at: new Date().toISOString() }).eq("id", device.id);
      if (deviceUpdateError) return safeError(deviceUpdateError, "DEVICE_UPDATE_FAILED", 500, "Device information could not be updated.");
    }

    const { data: activeOnDevice, error: activeError } = await adminDb.from("tm_licenses")
      .select("id").eq("device_id", device.id).eq("status", "active").maybeSingle();
    if (activeError) return safeError(activeError, "DEVICE_LICENSE_LOOKUP_FAILED", 500, "Device licence status could not be checked.");
    if (activeOnDevice && activeOnDevice.id !== existingLicense?.id) {
      return safeError(null, "DEVICE_ALREADY_LICENSED", 409, "This device already has an active ToneMaster licence.");
    }

    const { data: profile } = await adminDb.from("tm_profiles")
      .select("display_name").eq("user_id", user.id).maybeSingle();
    const customer = typeof profile?.display_name === "string" && profile.display_name.trim()
      ? profile.display_name.trim().slice(0, 100)
      : "ToneMaster customer";
    const payloadBytes = new TextEncoder().encode(JSON.stringify({
      product: "ToneMaster",
      device: deviceId,
      customer
    }));
    const signature = await signNativePayload(payloadBytes);
    const payloadPart = base64Url(payloadBytes);
    const signaturePart = base64Url(signature);
    const activationCode = `TM1.${payloadPart}.${signaturePart}`;
    const keyHash = hex(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(activationCode))));
    const signedPayload = { product: "ToneMaster", device: deviceId, customer };

    if (existingLicense) {
      const { error: updateError } = await adminDb.from("tm_licenses").update({
        user_id: user.id, device_id: device.id, status: "active", key_hash: keyHash,
        signed_payload: signedPayload, signature_b64: signaturePart,
        issued_at: new Date().toISOString(), updated_at: new Date().toISOString(), revoked_at: null
      }).eq("id", existingLicense.id);
      if (updateError) return safeError(updateError, "LICENSE_SAVE_FAILED", 500, "The licence could not be issued. Please contact support.");
    } else {
      const { error: insertError } = await adminDb.from("tm_licenses").insert({
        user_id: user.id, device_id: device.id, product_id: payment.product_id, payment_id: payment.id,
        status: "active", key_hash: keyHash, signed_payload: signedPayload,
        signature_b64: signaturePart, issued_at: new Date().toISOString()
      });
      if (insertError) return safeError(insertError, "LICENSE_SAVE_FAILED", 500, "The licence could not be issued. Please contact support.");
    }

    // The raw code is returned only in this authenticated response and is never persisted or logged.
    return respond({ status: "active", activationCode, deviceId, customer });
  } catch (error) {
    return safeError(error, "LICENSE_ACTIVATION_FAILED", 400, "Licence activation could not be completed. Check the payment and device ID.");
  }
});
