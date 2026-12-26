import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";

const STAFF_EMAIL_DOMAIN = "staff.alynpos.local";
const USERNAME_RE = /^[a-z0-9._-]{3,32}$/;
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

type Role = "admin" | "cashier";

interface ProfileRow {
  id: string;
  role: Role;
  display_name: string;
  username: string | null;
  created_at: string;
}

interface AuthUserLite {
  id: string;
  email?: string | null;
  banned_until?: string | null;
  last_sign_in_at?: string | null;
  created_at?: string | null;
}

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...CORS_HEADERS,
      "Content-Type": "application/json",
    },
  });
}

function isUserBanned(bannedUntil: string | null | undefined): boolean {
  if (!bannedUntil) return false;
  const ts = Date.parse(bannedUntil);
  return Number.isFinite(ts) && ts > Date.now();
}

function isUsernameEmail(email: string | null | undefined): boolean {
  return Boolean(email && email.toLowerCase().endsWith(`@${STAFF_EMAIL_DOMAIN}`));
}

function usernameFromEmail(email: string | null | undefined): string | null {
  if (!isUsernameEmail(email)) return null;
  return (email ?? "").slice(0, -(`@${STAFF_EMAIL_DOMAIN}`.length)).toLowerCase() || null;
}

function toStaffDto(user: AuthUserLite, profile: ProfileRow | undefined, callerId: string) {
  const email = user.email ?? null;
  const username = profile?.username ?? usernameFromEmail(email);
  return {
    id: user.id,
    email,
    username,
    display_name: profile?.display_name ?? username ?? email ?? "Staff",
    role: (profile?.role === "admin" ? "admin" : "cashier") as Role,
    is_username_account: isUsernameEmail(email),
    is_disabled: isUserBanned(user.banned_until),
    banned_until: isUserBanned(user.banned_until) ? user.banned_until ?? null : null,
    last_sign_in_at: user.last_sign_in_at ?? null,
    created_at: user.created_at ?? profile?.created_at ?? null,
    is_self: user.id === callerId,
  };
}

function normalizeUsername(raw: unknown): string {
  return typeof raw === "string" ? raw.trim().toLowerCase() : "";
}

function validatePassword(raw: unknown): string | null {
  if (typeof raw !== "string") return "Password is required.";
  if (raw.length < 8) return "Password must be at least 8 characters.";
  if (raw.length > 128) return "Password must be 128 characters or fewer.";
  return null;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: CORS_HEADERS });
  }
  if (req.method !== "POST") {
    return json(405, { error: "Method not allowed.", code: "method_not_allowed" });
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!supabaseUrl || !serviceRoleKey) {
    console.error("Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY");
    return json(500, { error: "Server auth configuration is missing.", code: "config_missing" });
  }

  const authHeader = req.headers.get("Authorization") ?? "";
  const match = authHeader.match(/^Bearer\s+(.+)$/i);
  const token = match?.[1]?.trim();
  if (!token) {
    return json(401, { error: "Authentication required.", code: "unauthorized" });
  }

  const supabaseAdmin = createClient(supabaseUrl, serviceRoleKey, {
    auth: {
      persistSession: false,
      autoRefreshToken: false,
    },
  });

  // Always verify the caller's token against Auth server, then verify admin role in DB.
  const { data: callerData, error: callerErr } = await supabaseAdmin.auth.getUser(token);
  if (callerErr || !callerData?.user) {
    return json(401, { error: "Invalid or expired session. Sign in again.", code: "unauthorized" });
  }
  const callerId = callerData.user.id;

  const { data: callerProfile, error: profileErr } = await supabaseAdmin
    .from("profiles")
    .select("id, role")
    .eq("id", callerId)
    .maybeSingle();

  if (profileErr || !callerProfile || callerProfile.role !== "admin") {
    return json(403, { error: "Owner/admin access is required.", code: "not_authorized" });
  }

  let body: Record<string, unknown>;
  try {
    const parsed = await req.json();
    body = parsed && typeof parsed === "object" ? (parsed as Record<string, unknown>) : {};
  } catch {
    return json(400, { error: "Invalid JSON request body.", code: "invalid_json" });
  }

  const action = typeof body.action === "string" ? body.action : "";

  try {
    if (action === "list") {
      const allUsers: AuthUserLite[] = [];
      for (let page = 1; page <= 20; page++) {
        const { data, error } = await supabaseAdmin.auth.admin.listUsers({ page, perPage: 200 });
        if (error) throw error;
        const batch = (data?.users ?? []) as AuthUserLite[];
        allUsers.push(...batch);
        if (batch.length < 200) break;
      }

      const { data: profiles, error: profilesErr } = await supabaseAdmin
        .from("profiles")
        .select("id, role, display_name, username, created_at");
      if (profilesErr) throw profilesErr;

      const byId = new Map<string, ProfileRow>();
      for (const p of (profiles ?? []) as ProfileRow[]) {
        byId.set(p.id, p);
      }

      const staff = allUsers
        .map((u) => toStaffDto(u, byId.get(u.id), callerId))
        .sort((a, b) => {
          if (a.is_disabled !== b.is_disabled) return a.is_disabled ? 1 : -1;
          if (a.role !== b.role) return a.role === "admin" ? -1 : 1;
          return a.display_name.localeCompare(b.display_name, undefined, { sensitivity: "base" });
        });

      return json(200, { staff });
    }

    if (action === "create") {
      const username = normalizeUsername(body.username);
      const displayName = typeof body.displayName === "string" ? body.displayName.trim() : "";
      const role: Role = body.role === "admin" ? "admin" : body.role === "cashier" ? "cashier" : ("" as Role);
      const passwordErr = validatePassword(body.password);

      if (!USERNAME_RE.test(username)) {
        return json(400, {
          error: "Username must be 3–32 characters using only letters, numbers, dots, underscores, or hyphens.",
          code: "invalid_username",
        });
      }
      if (!displayName || displayName.length > 60) {
        return json(400, {
          error: "Display name is required (max 60 characters).",
          code: "invalid_display_name",
        });
      }
      if (role !== "admin" && role !== "cashier") {
        return json(400, { error: "Choose Cashier or Admin role.", code: "invalid_role" });
      }
      if (passwordErr) {
        return json(400, { error: passwordErr, code: "invalid_password" });
      }

      // Check username uniqueness before creating the Auth user.
      const { data: existingUsername } = await supabaseAdmin
        .from("profiles")
        .select("id")
        .ilike("username", username)
        .maybeSingle();

      if (existingUsername) {
        return json(409, {
          error: `Username "${username}" is already taken.`,
          code: "username_taken",
        });
      }

      const syntheticEmail = `${username}@${STAFF_EMAIL_DOMAIN}`;
      const { data: created, error: createErr } = await supabaseAdmin.auth.admin.createUser({
        email: syntheticEmail,
        password: body.password as string,
        email_confirm: true,
        user_metadata: {
          display_name: displayName,
          username,
        },
      });

      if (createErr || !created?.user) {
        const msg = createErr?.message ?? "Could not create account.";
        if (/already.*registered|exists/i.test(msg)) {
          return json(409, {
            error: `Username "${username}" is already taken.`,
            code: "username_taken",
          });
        }
        return json(400, { error: msg, code: "create_failed" });
      }

      const userId = created.user.id;
      const { data: upsertedProfile, error: upsertErr } = await supabaseAdmin
        .from("profiles")
        .upsert(
          {
            id: userId,
            role,
            display_name: displayName,
            username,
          },
          { onConflict: "id" },
        )
        .select("id, role, display_name, username, created_at")
        .single();

      if (upsertErr) {
        // Roll back the orphaned auth user if profile setup fails.
        await supabaseAdmin.auth.admin.deleteUser(userId);
        return json(500, {
          error: "Could not save staff profile. Please try again.",
          code: "profile_write_failed",
        });
      }

      return json(201, {
        member: toStaffDto(created.user as AuthUserLite, upsertedProfile as ProfileRow, callerId),
      });
    }

    if (action === "update") {
      const userId = typeof body.userId === "string" ? body.userId.trim() : "";
      if (!UUID_RE.test(userId)) {
        return json(400, { error: "Valid user ID is required.", code: "invalid_user_id" });
      }

      const displayName = typeof body.displayName === "string" ? body.displayName.trim() : "";
      const role = body.role === "admin" || body.role === "cashier" ? (body.role as Role) : null;

      if (!displayName || displayName.length > 60) {
        return json(400, {
          error: "Display name is required (max 60 characters).",
          code: "invalid_display_name",
        });
      }
      if (!role) {
        return json(400, { error: "Choose Cashier or Admin role.", code: "invalid_role" });
      }
      if (userId === callerId && role !== "admin") {
        return json(400, {
          error: "You cannot remove Admin access from your own account.",
          code: "cannot_demote_self",
        });
      }

      const { data: before } = await supabaseAdmin
        .from("profiles")
        .select("id, role, display_name, username, created_at")
        .eq("id", userId)
        .maybeSingle();

      if (!before) {
        return json(404, { error: "Staff account not found.", code: "user_not_found" });
      }

      const { data: updatedProfile, error: updateErr } = await supabaseAdmin
        .from("profiles")
        .update({ display_name: displayName, role })
        .eq("id", userId)
        .select("id, role, display_name, username, created_at")
        .single();

      if (updateErr) throw updateErr;

      // If an admin was demoted to cashier, revoke existing sessions immediately.
      if (before.role === "admin" && role === "cashier") {
        await supabaseAdmin.rpc("revoke_user_sessions", { p_user_id: userId });
      }

      const { data: authData } = await supabaseAdmin.auth.admin.getUserById(userId);
      const authUser = (authData?.user ?? { id: userId }) as AuthUserLite;

      return json(200, {
        member: toStaffDto(authUser, updatedProfile as ProfileRow, callerId),
      });
    }

    if (action === "reset_password") {
      const userId = typeof body.userId === "string" ? body.userId.trim() : "";
      if (!UUID_RE.test(userId)) {
        return json(400, { error: "Valid user ID is required.", code: "invalid_user_id" });
      }
      const passwordErr = validatePassword(body.password);
      if (passwordErr) {
        return json(400, { error: passwordErr, code: "invalid_password" });
      }

      const { error: resetErr } = await supabaseAdmin.auth.admin.updateUserById(userId, {
        password: body.password as string,
      });
      if (resetErr) {
        return json(400, { error: resetErr.message, code: "reset_failed" });
      }

      // Force other staff members to sign in again with the new password.
      if (userId !== callerId) {
        await supabaseAdmin.rpc("revoke_user_sessions", { p_user_id: userId });
      }

      return json(200, { ok: true, revoked_sessions: userId !== callerId });
    }

    if (action === "set_disabled") {
      const userId = typeof body.userId === "string" ? body.userId.trim() : "";
      if (!UUID_RE.test(userId)) {
        return json(400, { error: "Valid user ID is required.", code: "invalid_user_id" });
      }
      if (typeof body.disabled !== "boolean") {
        return json(400, { error: "Missing disabled flag.", code: "invalid_request" });
      }
      if (userId === callerId && body.disabled) {
        return json(400, {
          error: "You cannot disable your own account.",
          code: "cannot_disable_self",
        });
      }

      const { data: authData, error: banErr } = await supabaseAdmin.auth.admin.updateUserById(
        userId,
        { ban_duration: body.disabled ? "876000h" : "none" },
      );
      if (banErr) {
        return json(400, { error: banErr.message, code: "update_failed" });
      }

      if (body.disabled) {
        await supabaseAdmin.rpc("revoke_user_sessions", { p_user_id: userId });
      }

      const { data: profile } = await supabaseAdmin
        .from("profiles")
        .select("id, role, display_name, username, created_at")
        .eq("id", userId)
        .maybeSingle();

      return json(200, {
        member: toStaffDto(
          (authData?.user ?? { id: userId }) as AuthUserLite,
          (profile ?? undefined) as ProfileRow | undefined,
          callerId,
        ),
      });
    }

    if (action === "delete") {
      const userId = typeof body.userId === "string" ? body.userId.trim() : "";
      if (!UUID_RE.test(userId)) {
        return json(400, { error: "Valid user ID is required.", code: "invalid_user_id" });
      }
      if (userId === callerId) {
        return json(400, {
          error: "You cannot delete your own account.",
          code: "cannot_delete_self",
        });
      }

      await supabaseAdmin.rpc("revoke_user_sessions", { p_user_id: userId });
      const { error: deleteErr } = await supabaseAdmin.auth.admin.deleteUser(userId);
      if (deleteErr) {
        return json(400, { error: deleteErr.message, code: "delete_failed" });
      }

      return json(200, { ok: true });
    }

    return json(400, { error: `Unknown action: ${action || "(none)"}`, code: "unknown_action" });
  } catch (err) {
    console.error("manage-staff error:", err);
    const message = err instanceof Error ? err.message : "Unexpected server error.";
    return json(500, { error: message, code: "server_error" });
  }
});
