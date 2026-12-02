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
    const kind = body.kind === "beat" ? "beat" : body.kind === "instrument" ? "instrument" : null;
    const slug = typeof body.slug === "string" ? body.slug.trim().toLowerCase() : "";
    const title = typeof body.title === "string" ? body.title.trim().slice(0, 120) : "";
    const description = typeof body.description === "string" ? body.description.trim().slice(0, 2000) : "";
    const storagePath = typeof body.storagePath === "string" ? body.storagePath : "";
    const sha256 = typeof body.sha256 === "string" ? body.sha256.toLowerCase() : "";
    const version = Number(body.version);
    const sizeBytes = Number(body.sizeBytes);
    const count = Number(body.sampleOrLoopCount);
    const minAppVersion = typeof body.minAppVersion === "string" ? body.minAppVersion.slice(0, 32) : "3.0.0";
    const published = body.published === true;
    if (!kind || !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(slug) || title.length < 2 ||
      !/^packs\/[A-Za-z0-9._/-]+\.zip$/i.test(storagePath) || storagePath.includes("..") ||
      !/^[a-f0-9]{64}$/.test(sha256) || !Number.isInteger(version) || version < 1 ||
      !Number.isSafeInteger(sizeBytes) || sizeBytes < 1 || sizeBytes > 3 * 1024 * 1024 * 1024 ||
      !Number.isInteger(count) || count < 0 || count > 10000) {
      return safeError(null, "PACK_METADATA_INVALID", 400, "Check the pack type, metadata, version, file size and SHA-256.");
    }

    const folder = storagePath.substring(0, storagePath.lastIndexOf("/"));
    const fileName = storagePath.substring(storagePath.lastIndexOf("/") + 1);
    const { data: objects, error: storageError } = await adminDb.storage.from("tonemaster-private")
      .list(folder, { search: fileName, limit: 20 });
    const object = objects?.find((item) => item.name === fileName);
    const storedSize = Number(object?.metadata?.size ?? object?.metadata?.contentLength ?? 0);
    if (storageError || !object || storedSize !== sizeBytes) {
      return safeError(storageError, "PACK_FILE_NOT_VERIFIED", 400, "The uploaded private ZIP file was not found or its size does not match.");
    }

    const { data: existing, error: lookupError } = await adminDb.from("tm_packs")
      .select("id,version").eq("slug", slug).maybeSingle();
    if (lookupError) return safeError(lookupError, "PACK_LOOKUP_FAILED", 500, "Existing pack metadata could not be checked.");
    if (existing && version <= existing.version) return safeError(null, "PACK_VERSION_NOT_NEWER", 409, "A new pack version must be greater than the currently published version.");

    const values = {
      kind, slug, title, description, version, storage_path: storagePath,
      sha256, size_bytes: sizeBytes, sample_or_loop_count: count,
      min_app_version: minAppVersion, published, created_by: user.id, updated_at: new Date().toISOString()
    };
    const result = existing
      ? await adminDb.from("tm_packs").update(values).eq("id", existing.id).select("id,kind,slug,title,version,published").single()
      : await adminDb.from("tm_packs").insert(values).select("id,kind,slug,title,version,published").single();
    if (result.error || !result.data) return safeError(result.error, "PACK_PUBLISH_FAILED", 500, "Pack metadata could not be published.");
    await adminDb.from("tm_admin_audit").insert({
      actor_id: user.id, action: existing ? "pack.version_publish" : "pack.create",
      target_table: "tm_packs", target_id: result.data.id,
      details: { kind, slug, version, published, sizeBytes }
    });
    return respond({ pack: result.data }, existing ? 200 : 201);
  } catch (error) {
    return safeError(error, "PACK_PUBLISH_FAILED", 400, "The pack could not be published.");
  }
});
