import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "GET") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const { data, error } = await adminDb.from("tm_payment_receipts")
      .select("id,payment_id,receipt_number,product_code,product_name,amount_minor,currency,provider,provider_reference,paid_at,created_at")
      .eq("user_id", user.id).order("paid_at", { ascending: false }).limit(100);
    if (error) return safeError(error, "RECEIPTS_UNAVAILABLE", 500, "Your payment receipts could not be loaded.");
    const paymentIds = (data ?? []).map((receipt) => receipt.payment_id);
    const { data: payments, error: paymentError } = paymentIds.length
      ? await adminDb.from("tm_payments").select("id,status").eq("user_id", user.id).in("id", paymentIds)
      : { data: [], error: null };
    if (paymentError) return safeError(paymentError, "RECEIPT_STATUS_FAILED", 500, "Receipt payment status could not be loaded.");
    const statuses = new Map((payments ?? []).map((payment) => [payment.id, payment.status]));
    return respond({ receipts: (data ?? []).map(({ payment_id, ...receipt }) => ({
      ...receipt, paymentStatus: statuses.get(payment_id) ?? "unknown"
    })) });
  } catch (error) {
    return safeError(error, "RECEIPTS_FAILED", 400, "Sign in to view your receipts.");
  }
});
