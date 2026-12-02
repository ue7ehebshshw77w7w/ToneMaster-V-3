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
    const title = typeof body.title === "string" ? body.title.trim().slice(0, 140) : "";
    const message = typeof body.body === "string" ? body.body.trim().slice(0, 5000) : "";
    const severity = ["info", "notice", "urgent"].includes(body.severity) ? body.severity : "info";
    const startsAt = body.startsAt ? new Date(body.startsAt).toISOString() : null;
    const endsAt = body.endsAt ? new Date(body.endsAt).toISOString() : null;
    if (title.length < 3 || message.length < 5) return safeError(null, "ANNOUNCEMENT_INVALID", 400, "Enter a title and announcement message.");
    if (startsAt && endsAt && Date.parse(endsAt) <= Date.parse(startsAt)) {
      return safeError(null, "ANNOUNCEMENT_DATES_INVALID", 400, "The end time must be after the start time.");
    }
    const { data, error } = await adminDb.from("tm_announcements").insert({
      title, body: message, severity, published: body.published === true,
      starts_at: startsAt, ends_at: endsAt, created_by: user.id
    }).select("id,title,body,severity,published,starts_at,ends_at,created_at").single();
    if (error || !data) return safeError(error, "ANNOUNCEMENT_SAVE_FAILED", 500, "The announcement could not be saved.");
    await adminDb.from("tm_admin_audit").insert({
      actor_id: user.id, action: "announcement.create", target_table: "tm_announcements",
      target_id: data.id, details: { severity, published: data.published }
    });
    return respond({ announcement: data }, 201);
  } catch (error) {
    return safeError(error, "ANNOUNCEMENT_CREATE_FAILED", 400, "The announcement could not be created.");
  }
});
