import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const body = await request.json();
    const subject = typeof body.subject === "string" ? body.subject.trim().slice(0, 120) : "";
    const message = typeof body.message === "string" ? body.message.trim().slice(0, 5000) : "";
    if (subject.length < 3 || message.length < 10) {
      return safeError(null, "TICKET_CONTENT_INVALID", 400, "Enter a subject and a message with at least 10 characters.");
    }

    const rateWindow = new Date(Date.now() - 60 * 60 * 1000).toISOString();
    const { count: recentTickets, error: rateError } = await adminDb.from("tm_support_tickets")
      .select("id", { count: "exact", head: true }).eq("user_id", user.id).gte("created_at", rateWindow);
    if (rateError) return safeError(rateError, "TICKET_RATE_CHECK_FAILED", 500, "Support requests are temporarily unavailable.");
    if ((recentTickets ?? 0) >= 5) return safeError(null, "TICKET_RATE_LIMITED", 429, "You have reached the support request limit. Try again later.");
    const { data, error } = await adminDb.from("tm_support_tickets")
      .insert({ user_id: user.id, subject, message, status: "open" })
      .select("id,subject,status,created_at,updated_at").single();
    if (error || !data) return safeError(error, "TICKET_CREATE_FAILED", 500, "Your support request could not be saved.");
    return respond({ ticket: data }, 201);
  } catch (error) {
    return safeError(error, "TICKET_CREATE_FAILED", 400, "Sign in before sending a support request.");
  }
});
