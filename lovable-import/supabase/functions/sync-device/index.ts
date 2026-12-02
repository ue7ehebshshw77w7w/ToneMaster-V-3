import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const body = await request.json();
    const deviceCode = typeof body.deviceId === "string" ? body.deviceId.trim().toUpperCase() : "";
    const appVersion = typeof body.appVersion === "string" ? body.appVersion.slice(0, 32) : null;
    if (!/^TM(?:-[A-Z0-9]{4}){4}$/.test(deviceCode)) return safeError(null, "DEVICE_ID_INVALID", 400, "The ToneMaster Device ID is invalid.");

    const { data: device, error: deviceError } = await adminDb.from("tm_devices")
      .select("id,device_code,platform,app_version,last_seen_at,revoked_at")
      .eq("device_code", deviceCode).eq("user_id", user.id).maybeSingle();
    if (deviceError) return safeError(deviceError, "DEVICE_LOOKUP_FAILED", 500, "Device status could not be checked.");
    if (!device) return respond({ registered: false, licenseStatus: "not_registered" });

    const now = new Date().toISOString();
    const { error: updateError } = await adminDb.from("tm_devices")
      .update({ app_version: appVersion, last_seen_at: now }).eq("id", device.id);
    if (updateError) return safeError(updateError, "DEVICE_SYNC_FAILED", 500, "Device information could not be synchronised.");

    const { data: license, error: licenseError } = await adminDb.from("tm_licenses")
      .select("id,status,expires_at,revoked_at").eq("device_id", device.id)
      .order("created_at", { ascending: false }).limit(1).maybeSingle();
    if (licenseError) return safeError(licenseError, "LICENSE_SYNC_FAILED", 500, "Licence status could not be synchronised.");
    const expired = license?.expires_at && Date.parse(license.expires_at) <= Date.now();
    const licenseStatus = device.revoked_at ? "device_revoked" : expired ? "expired" : license?.status ?? "none";
    return respond({
      registered: true,
      device: { deviceId: device.device_code, platform: device.platform, appVersion, lastSeenAt: now },
      licenseStatus,
      licenseId: license?.id ?? null,
      expiresAt: license?.expires_at ?? null,
      serverCheckedAt: now
    });
  } catch (error) {
    return safeError(error, "DEVICE_SYNC_FAILED", 400, "Device status could not be synchronised.");
  }
});
