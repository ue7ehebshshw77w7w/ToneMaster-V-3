import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "PATCH") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const body = await request.json();
    const displayName = typeof body.displayName === "string" ? body.displayName.trim() : "";
    const phone = typeof body.phone === "string" ? body.phone.trim() : "";
    if (displayName.length < 2 || displayName.length > 100) return safeError(null, "DISPLAY_NAME_INVALID", 400, "Display name must be between 2 and 100 characters.");
    if (phone && !/^\+?[0-9 ()-]{7,24}$/.test(phone)) return safeError(null, "PHONE_INVALID", 400, "Enter a valid phone number or leave it blank.");
    const { data, error } = await adminDb.from("tm_profiles").update({
      display_name: displayName, phone: phone || null, updated_at: new Date().toISOString()
    }).eq("user_id", user.id).select("display_name,phone,updated_at").single();
    if (error || !data) return safeError(error, "PROFILE_UPDATE_FAILED", 500, "Your profile could not be updated.");
    return respond({ profile: data });
  } catch (error) {
    return safeError(error, "PROFILE_UPDATE_FAILED", 400, "Sign in to update your profile.");
  }
});
