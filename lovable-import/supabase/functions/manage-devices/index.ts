import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    const user = await requireUser(request);
    if (request.method === "GET") {
      const { data, error } = await adminDb.from("tm_devices")
        .select("id,device_code,platform,app_version,device_label,last_seen_at,revoked_at,created_at")
        .eq("user_id", user.id).order("created_at", { ascending: false });
      if (error) return safeError(error, "DEVICE_LIST_FAILED", 500, "Your devices could not be loaded.");
      return respond({ devices: data ?? [] });
    }
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const body = await request.json();
    const deviceId = typeof body.deviceId === "string" ? body.deviceId : "";
    const reason = typeof body.reason === "string" ? body.reason.trim().slice(0, 250) : "Customer deactivated device";
    if (!/^[0-9a-f-]{36}$/i.test(deviceId)) return safeError(null, "DEVICE_ID_INVALID", 400, "Select a valid device.");
    const { data: device, error: lookupError } = await adminDb.from("tm_devices")
      .select("id,device_code,revoked_at").eq("id", deviceId).eq("user_id", user.id).maybeSingle();
    if (lookupError || !device) return safeError(lookupError, "DEVICE_NOT_FOUND", 404, "That device was not found on your account.");
    if (device.revoked_at) return respond({ revoked: true, alreadyRevoked: true, deviceCode: device.device_code });
    const now = new Date().toISOString();
    const { error: deviceUpdateError } = await adminDb.from("tm_devices")
      .update({ revoked_at: now }).eq("id", device.id).eq("user_id", user.id);
    if (deviceUpdateError) return safeError(deviceUpdateError, "DEVICE_REVOKE_FAILED", 500, "The device could not be deactivated.");
    const { data: licenses, error: licenseError } = await adminDb.from("tm_licenses")
      .update({ status: "revoked", revoked_at: now, updated_at: now })
      .eq("device_id", device.id).eq("user_id", user.id).eq("status", "active")
      .select("id");
    if (licenseError) return safeError(licenseError, "LICENSE_REVOKE_FAILED", 500, "The device was deactivated but its licence status could not be updated.");
    const { error: auditError } = await adminDb.from("tm_admin_audit").insert({
      actor_id: user.id, action: "customer.device_deactivate", target_table: "tm_devices",
      target_id: device.id, details: { reason, device_code: device.device_code, revoked_license_ids: (licenses ?? []).map(x => x.id) }
    });
    if (auditError) return safeError(auditError, "AUDIT_WRITE_FAILED", 500, "The device was deactivated but its audit record could not be saved.");
    return respond({ revoked: true, deviceCode: device.device_code, revokedLicenses: licenses?.length ?? 0 });
  } catch (error) {
    return safeError(error, "DEVICE_MANAGEMENT_FAILED", 400, "Your device request could not be completed.");
  }
});
