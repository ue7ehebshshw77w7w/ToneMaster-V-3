import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const body = await request.json();
    const ticketId = typeof body.ticketId === "string" ? body.ticketId : "";
    const message = typeof body.message === "string" ? body.message.trim().slice(0, 5000) : "";
    if (!/^[0-9a-f-]{36}$/i.test(ticketId) || message.length < 2) {
      return safeError(null, "REPLY_INVALID", 400, "Ticket ID and reply message are required.");
    }
    const { data: ticket, error: ticketError } = await adminDb.from("tm_support_tickets")
      .select("id,status").eq("id", ticketId).eq("user_id", user.id).maybeSingle();
    if (ticketError || !ticket) return safeError(ticketError, "TICKET_NOT_FOUND", 404, "Support ticket was not found.");
    if (ticket.status === "closed") return safeError(null, "TICKET_CLOSED", 409, "This ticket is closed. Open a new ticket for further help.");
    const rateWindow = new Date(Date.now() - 60 * 60 * 1000).toISOString();
    const { count, error: rateError } = await adminDb.from("tm_support_messages")
      .select("id", { count: "exact", head: true }).eq("sender_id", user.id).gte("created_at", rateWindow);
    if (rateError) return safeError(rateError, "REPLY_RATE_CHECK_FAILED", 500, "Support replies are temporarily unavailable.");
    if ((count ?? 0) >= 20) return safeError(null, "REPLY_RATE_LIMITED", 429, "You have reached the reply limit. Try again later.");
    const { data: reply, error: insertError } = await adminDb.from("tm_support_messages")
      .insert({ ticket_id: ticketId, sender_id: user.id, sender_is_admin: false, message })
      .select("id,ticket_id,message,created_at").single();
    if (insertError || !reply) return safeError(insertError, "REPLY_SAVE_FAILED", 500, "Your reply could not be saved.");
    const { error: updateError } = await adminDb.from("tm_support_tickets")
      .update({ updated_at: new Date().toISOString(), status: "open" }).eq("id", ticketId).eq("user_id", user.id);
    if (updateError) return safeError(updateError, "TICKET_UPDATE_FAILED", 500, "Your reply was saved but the ticket could not be reopened.");
    return respond({ reply });
  } catch (error) {
    return safeError(error, "CUSTOMER_REPLY_FAILED", 400, "Your support reply could not be completed.");
  }
});
