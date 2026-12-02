import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb } from "../_shared/supabase.ts";

Deno.serve(async (request) => {
  const options = preflight(request);
  if (options) return options;
  try {
    if (request.method !== "POST") return safeError(null, "METHOD_NOT_ALLOWED", 405, "Method not allowed.");
    const body = await request.json();
    const currentVersion = Number.isInteger(body.versionCode) ? Number(body.versionCode) : 0;
    const channel = body.channel === "beta" ? "beta" : "stable";
    if (currentVersion < 0) return safeError(null, "VERSION_INVALID", 400, "The installed app version is invalid.");

    const { data: release, error } = await adminDb.from("tm_app_releases")
      .select("version_name,version_code,release_notes,minimum_supported_version,mandatory,storage_path,sha256,size_bytes")
      .eq("published", true).eq("release_channel", channel).like("storage_path", "%.apk")
      .order("version_code", { ascending: false }).limit(1).maybeSingle();
    if (error) return safeError(error, "UPDATE_LOOKUP_FAILED", 500, "Update information is temporarily unavailable.");
    if (!release) return respond({ updateAvailable: false, channel });

    const updateAvailable = release.version_code > currentVersion;
    const mustUpdate = currentVersion < release.minimum_supported_version;
    if (!updateAvailable && !mustUpdate) return respond({ updateAvailable: false, channel });

    const { data: signed, error: signedError } = await adminDb.storage
      .from("tonemaster-private").createSignedUrl(release.storage_path, 300);
    if (signedError || !signed?.signedUrl) return safeError(signedError, "UPDATE_DOWNLOAD_FAILED", 500, "A secure update link could not be created.");

    return respond({
      updateAvailable: true,
      versionName: release.version_name,
      versionCode: release.version_code,
      mandatory: Boolean(release.mandatory || mustUpdate),
      minimumSupportedVersion: release.minimum_supported_version,
      releaseNotes: release.release_notes,
      downloadUrl: signed.signedUrl,
      expiresAt: new Date(Date.now() + 300000).toISOString(),
      sha256: release.sha256,
      sizeBytes: release.size_bytes,
      channel
    });
  } catch (error) {
    return safeError(error, "UPDATE_CHECK_FAILED", 400, "Update information could not be checked.");
  }
});
