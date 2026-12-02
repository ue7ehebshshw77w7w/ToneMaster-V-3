import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, isAdmin, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    if (!(await isAdmin(user.id))) return safeError(null, "ADMIN_REQUIRED", 403, "Administrator access is required.");
    const body = await request.json();
    const licenseId = typeof body.licenseId === "string" ? body.licenseId : "";
    const reason = typeof body.reason === "string" ? body.reason.trim().slice(0, 500) : "";
    if (!/^[0-9a-f-]{36}$/i.test(licenseId) || reason.length < 5) {
      return safeError(null, "LICENSE_ACTION_INVALID", 400, "A valid licence ID and reason are required.");
    }
    const { data: license, error: lookupError } = await adminDb.from("tm_licenses")
      .select("id,status,user_id,device_id").eq("id", licenseId).maybeSingle();
    if (lookupError || !license) return safeError(lookupError, "LICENSE_NOT_FOUND", 404, "Licence was not found.");
    if (license.status === "revoked") return respond({ revoked: true, alreadyRevoked: true });
    const now = new Date().toISOString();
    const { error: updateError } = await adminDb.from("tm_licenses").update({
      status: "revoked", revoked_at: now, updated_at: now
    }).eq("id", licenseId);
    if (updateError) return safeError(updateError, "LICENSE_REVOKE_FAILED", 500, "The licence could not be revoked.");
    const { error: auditError } = await adminDb.from("tm_admin_audit").insert({
      actor_id: user.id, action: "license.revoke", target_table: "tm_licenses",
      target_id: licenseId, details: { reason, previous_status: license.status, user_id: license.user_id }
    });
    if (auditError) return safeError(auditError, "AUDIT_WRITE_FAILED", 500, "The licence was revoked but the audit record could not be saved.");
    // Offline devices cannot receive an instant server-side revocation. They must reconnect and sync.
    return respond({ revoked: true, requiresDeviceSync: true, message: "The device must reconnect to receive the revocation." });
  } catch (error) {
    return safeError(error, "LICENSE_ACTION_FAILED", 400, "The licence action could not be completed.");
  }
});
