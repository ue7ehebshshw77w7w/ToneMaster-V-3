import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, isAdmin, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "GET") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    if (!(await isAdmin(user.id))) return safeError(null, "ADMIN_REQUIRED", 403, "Administrator access is required.");
    const { data, error } = await adminDb.rpc("tm_admin_dashboard_metrics", { p_actor_id: user.id });
    if (error || !data) return safeError(error, "DASHBOARD_METRICS_FAILED", 500, "Admin dashboard metrics could not be loaded.");
    return respond({ metrics: data });
  } catch (error) {
    return safeError(error, "ADMIN_DASHBOARD_FAILED", 400, "The admin dashboard could not be loaded.");
  }
});
