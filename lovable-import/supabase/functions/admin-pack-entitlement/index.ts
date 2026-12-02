import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, isAdmin, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const actor = await requireUser(request);
    if (!(await isAdmin(actor.id))) return safeError(null, "ADMIN_REQUIRED", 403, "Administrator access is required.");
    const body = await request.json();
    const userId = typeof body.userId === "string" ? body.userId : "";
    const packId = typeof body.packId === "string" ? body.packId : "";
    const action = body.action === "revoke" ? "revoke" : body.action === "grant" ? "grant" : "";
    const reason = typeof body.reason === "string" ? body.reason.trim().slice(0, 500) : "";
    if (!/^[0-9a-f-]{36}$/i.test(userId) || !/^[0-9a-f-]{36}$/i.test(packId) || !action || reason.length < 5) {
      return safeError(null, "ENTITLEMENT_REQUEST_INVALID", 400, "Customer, pack, action and reason are required.");
    }
    const { data: pack, error: packError } = await adminDb.from("tm_packs").select("id,slug")
      .eq("id", packId).maybeSingle();
    if (packError || !pack) return safeError(packError, "PACK_NOT_FOUND", 404, "Pack was not found.");
    const { data: customer, error: customerError } = await adminDb.from("tm_profiles")
      .select("user_id").eq("user_id", userId).maybeSingle();
    if (customerError || !customer) return safeError(customerError, "CUSTOMER_NOT_FOUND", 404, "Customer account was not found.");

    if (action === "grant") {
      const { error } = await adminDb.from("tm_pack_entitlements")
        .upsert({ user_id: userId, pack_id: packId }, { onConflict: "user_id,pack_id", ignoreDuplicates: true });
      if (error) return safeError(error, "ENTITLEMENT_GRANT_FAILED", 500, "Pack access could not be granted.");
    } else {
      const { error } = await adminDb.from("tm_pack_entitlements").delete()
        .eq("user_id", userId).eq("pack_id", packId);
      if (error) return safeError(error, "ENTITLEMENT_REVOKE_FAILED", 500, "Pack access could not be revoked.");
    }

    const { error: auditError } = await adminDb.from("tm_admin_audit").insert({
      actor_id: actor.id, action: `pack_entitlement.${action}`, target_table: "tm_pack_entitlements",
      details: { user_id: userId, pack_id: packId, pack_slug: pack.slug, reason }
    });
    if (auditError) return safeError(auditError, "AUDIT_WRITE_FAILED", 500, "The access change was made but its audit record could not be saved.");
    return respond({ success: true, action, userId, packId });
  } catch (error) {
    return safeError(error, "ENTITLEMENT_ACTION_FAILED", 400, "Pack access could not be changed.");
  }
});
