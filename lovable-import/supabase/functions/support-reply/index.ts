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
    const ticketId = typeof body.ticketId === "string" ? body.ticketId : "";
    const message = typeof body.message === "string" ? body.message.trim().slice(0, 5000) : "";
    const status = ["open", "in_progress", "resolved", "closed"].includes(body.status) ? body.status : "in_progress";
    if (!/^[0-9a-f-]{36}$/i.test(ticketId) || message.length < 2) {
      return safeError(null, "REPLY_INVALID", 400, "Ticket ID and reply message are required.");
    }
    const { data: ticket, error: ticketError } = await adminDb.from("tm_support_tickets")
      .select("id").eq("id", ticketId).maybeSingle();
    if (ticketError || !ticket) return safeError(ticketError, "TICKET_NOT_FOUND", 404, "Support ticket was not found.");
    const { data: reply, error: replyError } = await adminDb.from("tm_support_messages")
      .insert({ ticket_id: ticketId, sender_id: user.id, sender_is_admin: true, message })
      .select("id,ticket_id,message,created_at").single();
    if (replyError || !reply) return safeError(replyError, "REPLY_SAVE_FAILED", 500, "The reply could not be saved.");
    const { error: updateError } = await adminDb.from("tm_support_tickets")
      .update({ status, updated_at: new Date().toISOString() }).eq("id", ticketId);
    if (updateError) return safeError(updateError, "TICKET_UPDATE_FAILED", 500, "The ticket reply was saved but its status could not be updated.");
    await adminDb.from("tm_admin_audit").insert({
      actor_id: user.id, action: "support.reply", target_table: "tm_support_tickets",
      target_id: ticketId, details: { status }
    });
    return respond({ reply, status });
  } catch (error) {
    return safeError(error, "SUPPORT_REPLY_FAILED", 400, "The support reply could not be completed.");
  }
});
