import { requireEnvironment } from "./supabase.ts";

export function paypalBaseUrl(): string {
  return Deno.env.get("PAYPAL_ENV") === "live"
    ? "https://api-m.paypal.com"
    : "https://api-m.sandbox.paypal.com";
}

export async function paypalAccessToken(): Promise<string> {
  const clientId = requireEnvironment("PAYPAL_CLIENT_ID");
  const secret = requireEnvironment("PAYPAL_CLIENT_SECRET");
  const credentials = btoa(`${clientId}:${secret}`);
  const response = await fetch(`${paypalBaseUrl()}/v1/oauth2/token`, {
    method: "POST",
    headers: {
      Authorization: `Basic ${credentials}`,
      "Content-Type": "application/x-www-form-urlencoded"
    },
    body: "grant_type=client_credentials"
  });
  if (!response.ok) throw new Error("Payment provider authentication failed.");
  const result = await response.json();
  if (typeof result.access_token !== "string") throw new Error("Payment provider did not return an access token.");
  return result.access_token;
}
