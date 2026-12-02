import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "GET") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    let userId: string | null = null;
    if (request.headers.has("Authorization")) {
      const user = await requireUser(request);
      userId = user.id;
    }

    const [{ data: packs, error: packError }, { data: announcements, error: announcementError },
      { data: products, error: productError }, { data: releases, error: releaseError }] = await Promise.all([
      adminDb.from("tm_packs").select("id,kind,slug,title,description,version,size_bytes,sample_or_loop_count,min_app_version,sha256")
        .eq("published", true).order("kind").order("title"),
      adminDb.from("tm_announcements").select("id,title,body,severity,starts_at,ends_at")
        .eq("published", true).order("created_at", { ascending: false }).limit(20),
      adminDb.from("tm_products").select("code,name,description,price_minor,currency")
        .eq("active", true).order("name"),
      adminDb.from("tm_app_releases").select("version_name,version_code,release_channel,release_notes,minimum_supported_version,mandatory,sha256,size_bytes")
        .eq("published", true).order("version_code", { ascending: false }).limit(10)
    ]);
    if (packError || announcementError || productError || releaseError) {
      return safeError(null, "CATALOGUE_UNAVAILABLE", 500, "The ToneMaster catalogue is temporarily unavailable.");
    }

    let owned = new Set<string>();
    if (userId) {
      const { data: entitlements, error } = await adminDb.from("tm_pack_entitlements")
        .select("pack_id").eq("user_id", userId);
      if (error) return safeError(error, "ENTITLEMENTS_UNAVAILABLE", 500, "Pack ownership could not be loaded.");
      owned = new Set((entitlements ?? []).map((item) => item.pack_id));
    }

    const now = Date.now();
    const liveAnnouncements = (announcements ?? []).filter((item) =>
      (!item.starts_at || Date.parse(item.starts_at) <= now) &&
      (!item.ends_at || Date.parse(item.ends_at) > now)
    );
    return respond({
      products: products ?? [],
      packs: (packs ?? []).map((pack) => ({
        id: pack.id, kind: pack.kind, slug: pack.slug, title: pack.title,
        description: pack.description, version: pack.version, sizeBytes: pack.size_bytes,
        sampleOrLoopCount: pack.sample_or_loop_count, minAppVersion: pack.min_app_version, sha256: pack.sha256,
        owned: owned.has(pack.id)
      })),
      announcements: liveAnnouncements,
      releases: releases ?? []
    });
  } catch (error) {
    return safeError(error, "CATALOGUE_FAILED", 400, "The ToneMaster catalogue could not be loaded.");
  }
});
