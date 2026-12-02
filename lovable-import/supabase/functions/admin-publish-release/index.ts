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
    const versionName = typeof body.versionName === "string" ? body.versionName.trim().slice(0, 32) : "";
    const versionCode = Number(body.versionCode);
    const channel = body.channel === "beta" ? "beta" : "stable";
    const storagePath = typeof body.storagePath === "string" ? body.storagePath : "";
    const sha256 = typeof body.sha256 === "string" ? body.sha256.toLowerCase() : "";
    const sizeBytes = Number(body.sizeBytes);
    const releaseNotes = typeof body.releaseNotes === "string" ? body.releaseNotes.trim().slice(0, 5000) : "";
    const minimumSupportedVersion = Number(body.minimumSupportedVersion ?? 1);
    const mandatory = body.mandatory === true;
    const published = body.published === true;
    if (!versionName || !Number.isInteger(versionCode) || versionCode < 1 ||
      !/^releases\/[A-Za-z0-9._/-]+\.(apk|aab)$/i.test(storagePath) || storagePath.includes("..") ||
      !/^[a-f0-9]{64}$/.test(sha256) || !Number.isSafeInteger(sizeBytes) || sizeBytes < 1 ||
      sizeBytes > 3 * 1024 * 1024 * 1024 || !Number.isInteger(minimumSupportedVersion) ||
      minimumSupportedVersion < 1 || minimumSupportedVersion > versionCode) {
      return safeError(null, "RELEASE_METADATA_INVALID", 400, "Check the version, private APK/AAB path, file size and SHA-256.");
    }

    const folder = storagePath.substring(0, storagePath.lastIndexOf("/"));
    const fileName = storagePath.substring(storagePath.lastIndexOf("/") + 1);
    const { data: objects, error: storageError } = await adminDb.storage.from("tonemaster-private")
      .list(folder, { search: fileName, limit: 20 });
    const object = objects?.find((item) => item.name === fileName);
    const storedSize = Number(object?.metadata?.size ?? object?.metadata?.contentLength ?? 0);
    if (storageError || !object || storedSize !== sizeBytes) {
      return safeError(storageError, "RELEASE_FILE_NOT_VERIFIED", 400, "The private APK/AAB file was not found or its size does not match.");
    }

    const { data: existing, error: lookupError } = await adminDb.from("tm_app_releases")
      .select("id").eq("version_code", versionCode).maybeSingle();
    if (lookupError) return safeError(lookupError, "RELEASE_LOOKUP_FAILED", 500, "Release metadata could not be checked.");
    if (existing) return safeError(null, "VERSION_CODE_ALREADY_USED", 409, "That Android version code has already been published.");
    const { data: release, error: insertError } = await adminDb.from("tm_app_releases").insert({
      version_name: versionName, version_code: versionCode, release_channel: channel,
      storage_path: storagePath, sha256, size_bytes: sizeBytes, release_notes: releaseNotes,
      minimum_supported_version: minimumSupportedVersion, mandatory, published, created_by: user.id
    }).select("id,version_name,version_code,release_channel,published,mandatory").single();
    if (insertError || !release) return safeError(insertError, "RELEASE_PUBLISH_FAILED", 500, "The app release could not be saved.");
    await adminDb.from("tm_admin_audit").insert({
      actor_id: user.id, action: "release.publish", target_table: "tm_app_releases",
      target_id: release.id, details: { versionCode, channel, published, mandatory }
    });
    return respond({ release }, 201);
  } catch (error) {
    return safeError(error, "RELEASE_PUBLISH_FAILED", 400, "The app release could not be published.");
  }
});
