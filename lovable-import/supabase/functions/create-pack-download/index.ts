import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const body = await request.json();
    const packId = typeof body.packId === "string" ? body.packId : "";
    const deviceCode = typeof body.deviceId === "string" ? body.deviceId.trim().toUpperCase() : "";
    const appVersion = typeof body.appVersion === "string" ? body.appVersion.slice(0, 32) : null;
    if (!/^[0-9a-f-]{36}$/i.test(packId) || !/^TM(?:-[A-Z0-9]{4}){4}$/.test(deviceCode)) {
      return safeError(null, "DOWNLOAD_REQUEST_INVALID", 400, "Pack or device information is invalid.");
    }

    const [{ data: pack, error: packError }, { data: device, error: deviceError }] = await Promise.all([
      adminDb.from("tm_packs").select("id,storage_path,sha256,published")
        .eq("id", packId).eq("published", true).maybeSingle(),
      adminDb.from("tm_devices").select("id,revoked_at")
        .eq("device_code", deviceCode).eq("user_id", user.id).maybeSingle()
    ]);
    if (packError || !pack) return safeError(packError, "PACK_NOT_AVAILABLE", 404, "This pack is not currently available.");
    if (deviceError || !device || device.revoked_at) return safeError(deviceError, "DEVICE_NOT_REGISTERED", 403, "Register this device before downloading packs.");

    const { data: entitlement, error: entitlementError } = await adminDb.from("tm_pack_entitlements")
      .select("id").eq("user_id", user.id).eq("pack_id", packId).maybeSingle();
    if (entitlementError || !entitlement) return safeError(entitlementError, "PACK_NOT_OWNED", 403, "Your account does not have access to this pack.");

    const expiresIn = 300;
    const { data: signed, error: signedError } = await adminDb.storage
      .from("tonemaster-private").createSignedUrl(pack.storage_path, expiresIn);
    if (signedError || !signed?.signedUrl) return safeError(signedError, "DOWNLOAD_URL_FAILED", 500, "A secure download link could not be created.");

    const { error: eventError } = await adminDb.from("tm_download_events").insert({
      user_id: user.id, pack_id: packId, device_id: device.id, app_version: appVersion
    });
    if (eventError) return safeError(eventError, "DOWNLOAD_LOG_FAILED", 500, "The download could not be authorised.");

    return respond({
      packId,
      signedUrl: signed.signedUrl,
      expiresAt: new Date(Date.now() + expiresIn * 1000).toISOString(),
      sha256: pack.sha256
    });
  } catch (error) {
    return safeError(error, "PACK_DOWNLOAD_FAILED", 400, "The pack download could not be started.");
  }
});
