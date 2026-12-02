import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "GET") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const user = await requireUser(request);
    const [profileResult, deviceResult, licenseResult, paymentResult, entitlementResult, downloadResult] = await Promise.all([
      adminDb.from("tm_profiles").select("display_name,phone,created_at,updated_at").eq("user_id", user.id).maybeSingle(),
      adminDb.from("tm_devices").select("id,device_code,platform,app_version,device_label,last_seen_at,revoked_at,created_at").eq("user_id", user.id).order("created_at", { ascending: false }),
      adminDb.from("tm_licenses").select("id,product_id,device_id,payment_id,status,issued_at,expires_at,revoked_at,created_at").eq("user_id", user.id).order("created_at", { ascending: false }),
      adminDb.from("tm_payments").select("id,product_id,amount_minor,currency,status,created_at,completed_at").eq("user_id", user.id).order("created_at", { ascending: false }).limit(50),
      adminDb.from("tm_pack_entitlements").select("pack_id,granted_at").eq("user_id", user.id).order("granted_at", { ascending: false }),
      adminDb.from("tm_download_events").select("id,pack_id,device_id,downloaded_at,app_version").eq("user_id", user.id).order("downloaded_at", { ascending: false }).limit(50)
    ]);
    const failure = [profileResult, deviceResult, licenseResult, paymentResult, entitlementResult, downloadResult].find(x => x.error);
    if (failure) return safeError(failure.error, "ACCOUNT_DATA_FAILED", 500, "Your account information could not be loaded.");
    const productIds = [...new Set([...(paymentResult.data ?? []).map(x => x.product_id), ...(licenseResult.data ?? []).map(x => x.product_id)])];
    const packIds = [...new Set([...(entitlementResult.data ?? []).map(x => x.pack_id), ...(downloadResult.data ?? []).map(x => x.pack_id)])];
    const [productsResult, packsResult] = await Promise.all([
      productIds.length ? adminDb.from("tm_products").select("id,code,name,price_minor,currency").in("id", productIds) : Promise.resolve({ data: [], error: null }),
      packIds.length ? adminDb.from("tm_packs").select("id,slug,title,kind,version,size_bytes").in("id", packIds) : Promise.resolve({ data: [], error: null })
    ]);
    if (productsResult.error || packsResult.error) return safeError(null, "ACCOUNT_CATALOGUE_FAILED", 500, "Your purchase details could not be loaded.");
    const products = new Map((productsResult.data ?? []).map(x => [x.id, x]));
    const packs = new Map((packsResult.data ?? []).map(x => [x.id, x]));
    return respond({
      profile: profileResult.data,
      devices: deviceResult.data ?? [],
      licenses: (licenseResult.data ?? []).map(x => ({ ...x, product: products.get(x.product_id) ?? null })),
      payments: (paymentResult.data ?? []).map(x => ({ ...x, product: products.get(x.product_id) ?? null })),
      packEntitlements: (entitlementResult.data ?? []).map(x => ({ ...x, pack: packs.get(x.pack_id) ?? null })),
      downloads: (downloadResult.data ?? []).map(x => ({ ...x, pack: packs.get(x.pack_id) ?? null }))
    });
  } catch (error) {
    return safeError(error, "ACCOUNT_DATA_FAILED", 400, "Sign in to view your ToneMaster account.");
  }
});
