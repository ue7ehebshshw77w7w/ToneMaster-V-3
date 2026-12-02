import { createClient, type User } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const url = Deno.env.get("SUPABASE_URL") ?? "";
const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

if (!url || !anonKey || !serviceKey) {
  console.warn("Supabase server environment is not fully configured.");
}

export const adminDb = createClient(url, serviceKey, {
  auth: { persistSession: false, autoRefreshToken: false }
});

export async function requireUser(request: Request): Promise<User> {
  const header = request.headers.get("Authorization") ?? "";
  const token = header.replace(/^Bearer\s+/i, "").trim();
  if (!token) throw new Error("Sign in is required.");
  const userClient = createClient(url, anonKey, {
    global: { headers: { Authorization: `Bearer ${token}` } },
    auth: { persistSession: false, autoRefreshToken: false }
  });
  const { data, error } = await userClient.auth.getUser(token);
  if (error || !data.user) throw new Error("Your session is invalid or has expired.");
  return data.user;
}

export async function isAdmin(userId: string): Promise<boolean> {
  const { data, error } = await adminDb.from("tm_profiles")
    .select("role").eq("user_id", userId).maybeSingle();
  if (error) throw new Error("Could not verify administrator access.");
  return data?.role === "admin";
}

export function requireEnvironment(name: string): string {
  const value = Deno.env.get(name);
  if (!value) throw new Error(`Server configuration is missing: ${name}`);
  return value;
}
