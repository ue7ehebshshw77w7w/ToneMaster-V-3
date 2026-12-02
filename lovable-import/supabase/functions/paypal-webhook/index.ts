import { preflight, respond, safeError } from "../_shared/http.ts";
import { paypalAccessToken, paypalBaseUrl } from "../_shared/paypal.ts";
import { adminDb, requireEnvironment } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const event = await request.json();
    const token = await paypalAccessToken();
    const webhookId = requireEnvironment("PAYPAL_WEBHOOK_ID");
    const headers = request.headers;
    const verification = {
      auth_algo: headers.get("paypal-auth-algo"),
      cert_url: headers.get("paypal-cert-url"),
      transmission_id: headers.get("paypal-transmission-id"),
      transmission_sig: headers.get("paypal-transmission-sig"),
      transmission_time: headers.get("paypal-transmission-time"),
      webhook_id: webhookId,
      webhook_event: event
    };
    if (Object.values(verification).some((value) => !value)) {
      return safeError(null, "WEBHOOK_HEADERS_MISSING", 400, "PayPal verification headers are incomplete.");
    }
    const verifyResponse = await fetch(`${paypalBaseUrl()}/v1/notifications/verify-webhook-signature`, {
      method: "POST",
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      body: JSON.stringify(verification)
    });
    if (!verifyResponse.ok) return safeError(null, "WEBHOOK_VERIFY_UNAVAILABLE", 502, "PayPal webhook verification is temporarily unavailable.");
    const verified = await verifyResponse.json();
    if (verified.verification_status !== "SUCCESS") {
      return safeError(null, "WEBHOOK_SIGNATURE_INVALID", 400, "PayPal webhook signature could not be verified.");
    }

    const eventType = typeof event.event_type === "string" ? event.event_type : "";
    const resource = event.resource ?? {};
    if (eventType === "PAYMENT.CAPTURE.COMPLETED") {
      const captureId = typeof resource.id === "string" ? resource.id : "";
      const orderId = resource.supplementary_data?.related_ids?.order_id;
      if (!captureId || typeof orderId !== "string") {
        return safeError(null, "WEBHOOK_EVENT_INVALID", 400, "The verified PayPal event is missing payment references.");
      }
      const { data: payment, error: lookupError } = await adminDb.from("tm_payments")
        .select("id,status,provider_capture_id").eq("provider", "paypal")
        .eq("provider_order_id", orderId).maybeSingle();
      if (lookupError || !payment) return safeError(lookupError, "PAYMENT_NOT_FOUND", 404, "The matching checkout record was not found.");
      if (payment.status === "completed" && payment.provider_capture_id === captureId) {
        return respond({ received: true, duplicate: true });
      }
      if (payment.status === "refunded" || payment.status === "cancelled") {
        return respond({ received: true, ignored: true });
      }
      const { error: updateError } = await adminDb.from("tm_payments").update({
        status: "completed",
        provider_capture_id: captureId,
        completed_at: new Date().toISOString(),
        updated_at: new Date().toISOString(),
        provider_payload: { verified_event: eventType }
      }).eq("id", payment.id);
      if (updateError) return safeError(updateError, "PAYMENT_UPDATE_FAILED", 500, "The verified payment could not be recorded.");
      return respond({ received: true, completed: true });
    }

    if (eventType === "PAYMENT.CAPTURE.REFUNDED") {
      const captureId = typeof resource.id === "string" ? resource.id : "";
      if (captureId) {
        const { error } = await adminDb.from("tm_payments").update({
          status: "refunded", updated_at: new Date().toISOString(),
          provider_payload: { verified_event: eventType }
        }).eq("provider", "paypal").eq("provider_capture_id", captureId);
        if (error) return safeError(error, "REFUND_UPDATE_FAILED", 500, "The verified refund could not be recorded.");
      }
      return respond({ received: true, refunded: true });
    }

    // Other verified event types are acknowledged but do not grant entitlements.
    return respond({ received: true, ignored: true });
  } catch (error) {
    return safeError(error, "WEBHOOK_PROCESSING_FAILED", 400, "The PayPal notification could not be processed.");
  }
});
