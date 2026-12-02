export const corsHeaders = {
  "Access-Control-Allow-Origin": Deno.env.get("APP_ORIGIN") ?? "https://ginindamusicandtechnologies.site",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, paypal-transmission-id, paypal-transmission-time, paypal-cert-url, paypal-auth-algo, paypal-transmission-sig",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Vary": "Origin"
};

export function respond(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json; charset=utf-8" }
  });
}

export function preflight(request: Request): Response | null {
  return request.method === "OPTIONS" ? new Response("ok", { headers: corsHeaders }) : null;
}

export function safeError(_error: unknown, code = "REQUEST_FAILED", status = 400, message = "The request could not be completed."): Response {
  // Never reflect exception text: provider and SDK errors can contain sensitive details.
  return respond({ error: { code, message } }, status);
}

export function requireMethod(request: Request, method: string): void {
  if (request.method !== method) throw new Error("Method not allowed.");
}
