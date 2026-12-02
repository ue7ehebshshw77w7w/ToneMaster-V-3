import { preflight, requireMethod, respond, safeError } from "../_shared/http.ts";
import { paypalAccessToken, paypalBaseUrl } from "../_shared/paypal.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    requireMethod(request, "POST");
    const user = await requireUser(request);
    const body = await request.json();
    const productCode = typeof body.productCode === "string" ? body.productCode : "TONEMASTER_V3";
    if (productCode !== "TONEMASTER_V3") {
      return safeError(null, "PRODUCT_NOT_AVAILABLE", 400, "This product is not available for checkout.");
    }

    const { data: product, error: productError } = await adminDb.from("tm_products")
      .select("id,code,name,price_minor,currency,active")
      .eq("code", productCode).eq("active", true).maybeSingle();
    if (productError || !product) {
      return safeError(productError, "PRODUCT_UNAVAILABLE", 404, "ToneMaster checkout is not currently available.");
    }

    const rateWindow = new Date(Date.now() - 5 * 60 * 1000).toISOString();
    const { count: recentOrders, error: rateError } = await adminDb.from("tm_payments")
      .select("id", { count: "exact", head: true }).eq("user_id", user.id)
      .eq("status", "created").gte("created_at", rateWindow);
    if (rateError) return safeError(rateError, "CHECKOUT_RATE_CHECK_FAILED", 500, "Checkout is temporarily unavailable.");
    if ((recentOrders ?? 0) >= 5) return safeError(null, "CHECKOUT_RATE_LIMITED", 429, "Too many checkout attempts. Wait a few minutes and try again.");

    const token = await paypalAccessToken();
    const origin = (Deno.env.get("APP_ORIGIN") ?? "https://ginindamusicandtechnologies.site").replace(/\/$/, "");
    const amount = (Number(product.price_minor) / 100).toFixed(2);
    const providerResponse = await fetch(`${paypalBaseUrl()}/v2/checkout/orders`, {
      method: "POST",
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        intent: "CAPTURE",
        purchase_units: [{
          reference_id: product.code,
          custom_id: user.id,
          description: product.name,
          amount: { currency_code: product.currency, value: amount }
        }],
        application_context: {
          brand_name: "Gininda Music",
          user_action: "PAY_NOW",
          return_url: `${origin}/checkout/success`,
          cancel_url: `${origin}/checkout/cancel`
        }
      })
    });
    if (!providerResponse.ok) {
      return safeError(null, "PAYMENT_PROVIDER_UNAVAILABLE", 502, "PayPal could not create the checkout session. Please try again.");
    }
    const order = await providerResponse.json();
    const approvalUrl = Array.isArray(order.links)
      ? order.links.find((link: { rel?: string; href?: string }) => link.rel === "approve")?.href
      : null;
    if (typeof order.id !== "string" || typeof approvalUrl !== "string") {
      return safeError(null, "PAYMENT_PROVIDER_RESPONSE_INVALID", 502, "PayPal returned an incomplete checkout response.");
    }

    const { error: insertError } = await adminDb.from("tm_payments").insert({
      user_id: user.id,
      product_id: product.id,
      provider: "paypal",
      provider_order_id: order.id,
      amount_minor: product.price_minor,
      currency: product.currency,
      status: "created",
      provider_payload: { product_code: product.code, intent: "CAPTURE" }
    });
    if (insertError) {
      return safeError(insertError, "PAYMENT_RECORD_FAILED", 500, "The checkout could not be recorded. Contact support before retrying.");
    }
    return respond({ orderId: order.id, approvalUrl, amountMinor: product.price_minor, currency: product.currency });
  } catch (error) {
    return safeError(error, "CHECKOUT_FAILED", 400, "Checkout could not be started. Check your sign-in and try again.");
  }
});
