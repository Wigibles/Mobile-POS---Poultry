import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const MAX_IMAGE_BYTES = 5 * 1024 * 1024; // 5 MB (matches product-images bucket limit)
const FETCH_TIMEOUT_MS = 12_000;
const ALLOWED_IMAGE_TYPES = new Set([
  "image/jpeg",
  "image/jpg",
  "image/png",
  "image/webp",
]);

interface ImageCandidate {
  title: string;
  imageUrl: string;
  thumbnailUrl: string;
  source: string;
}

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS_HEADERS, "Content-Type": "application/json" },
  });
}

/** Reject private/internal hostnames and IPs to prevent SSRF attacks. */
function isBlockedHost(hostname: string): boolean {
  const host = hostname.trim().toLowerCase().replace(/^\[|\]$/g, "");
  if (!host) return true;
  if (
    host === "localhost" ||
    host.endsWith(".localhost") ||
    host.endsWith(".local") ||
    host.endsWith(".internal")
  ) {
    return true;
  }
  // IPv6 loopback / private
  if (host === "::1" || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80")) {
    return true;
  }
  // IPv4 private / loopback / link-local / metadata
  const ipv4 = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(host);
  if (ipv4) {
    const a = Number(ipv4[1]);
    const b = Number(ipv4[2]);
    if (
      a === 0 ||
      a === 10 ||
      a === 127 ||
      (a === 169 && b === 254) ||
      (a === 172 && b >= 16 && b <= 31) ||
      (a === 192 && b === 168) ||
      a >= 224
    ) {
      return true;
    }
  }
  return false;
}

function parseSafeImageUrl(raw: string): URL | null {
  try {
    const parsed = new URL(raw.trim());
    if (parsed.protocol !== "https:" && parsed.protocol !== "http:") return null;
    if (isBlockedHost(parsed.hostname)) return null;
    return parsed;
  } catch {
    return null;
  }
}

function getSearchProvider(): "serper" | "brave" | "google_cse" | "none" {
  if ((Deno.env.get("SERPER_API_KEY") ?? "").trim()) return "serper";
  if ((Deno.env.get("BRAVE_SEARCH_API_KEY") ?? "").trim()) return "brave";
  if (
    (Deno.env.get("GOOGLE_SEARCH_API_KEY") ?? "").trim() &&
    (Deno.env.get("GOOGLE_SEARCH_CX") ?? "").trim()
  ) {
    return "google_cse";
  }
  return "none";
}

async function searchWithSerper(query: string, apiKey: string): Promise<ImageCandidate[]> {
  const res = await fetch("https://google.serper.dev/images", {
    method: "POST",
    headers: {
      "X-API-KEY": apiKey,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ q: query, gl: "ph", num: 12 }),
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error(`Serper search failed (HTTP ${res.status})`);
  const data = (await res.json()) as {
    images?: Array<{ title?: string; imageUrl?: string; thumbnailUrl?: string; source?: string; domain?: string }>;
  };
  return (data.images ?? [])
    .filter((img) => Boolean(img.imageUrl && parseSafeImageUrl(img.imageUrl)))
    .map((img) => ({
      title: String(img.title ?? "Product image"),
      imageUrl: String(img.imageUrl),
      thumbnailUrl: String(img.thumbnailUrl ?? img.imageUrl),
      source: String(img.domain ?? img.source ?? ""),
    }));
}

async function searchWithBrave(query: string, apiKey: string): Promise<ImageCandidate[]> {
  const url = new URL("https://api.search.brave.com/res/v1/images/search");
  url.searchParams.set("q", query);
  url.searchParams.set("count", "12");
  url.searchParams.set("safesearch", "strict");
  const res = await fetch(url.toString(), {
    headers: {
      Accept: "application/json",
      "X-Subscription-Token": apiKey,
    },
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error(`Brave search failed (HTTP ${res.status})`);
  const data = (await res.json()) as {
    results?: Array<{
      title?: string;
      source?: string;
      properties?: { url?: string };
      thumbnail?: { src?: string };
    }>;
  };
  return (data.results ?? [])
    .map((r) => ({
      title: String(r.title ?? "Product image"),
      imageUrl: String(r.properties?.url ?? ""),
      thumbnailUrl: String(r.thumbnail?.src ?? r.properties?.url ?? ""),
      source: String(r.source ?? ""),
    }))
    .filter((img) => Boolean(img.imageUrl && parseSafeImageUrl(img.imageUrl)));
}

async function searchWithGoogleCse(
  query: string,
  apiKey: string,
  cx: string,
): Promise<ImageCandidate[]> {
  const url = new URL("https://www.googleapis.com/customsearch/v1");
  url.searchParams.set("key", apiKey);
  url.searchParams.set("cx", cx);
  url.searchParams.set("q", query);
  url.searchParams.set("searchType", "image");
  url.searchParams.set("num", "10");
  url.searchParams.set("safe", "active");
  url.searchParams.set("gl", "ph");
  const res = await fetch(url.toString(), {
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error(`Google image search failed (HTTP ${res.status})`);
  const data = (await res.json()) as {
    items?: Array<{
      title?: string;
      link?: string;
      displayLink?: string;
      image?: { thumbnailLink?: string };
    }>;
  };
  return (data.items ?? [])
    .map((item) => ({
      title: String(item.title ?? "Product image"),
      imageUrl: String(item.link ?? ""),
      thumbnailUrl: String(item.image?.thumbnailLink ?? item.link ?? ""),
      source: String(item.displayLink ?? ""),
    }))
    .filter((img) => Boolean(img.imageUrl && parseSafeImageUrl(img.imageUrl)));
}

function normalizeMime(raw: string | null): "image/jpeg" | "image/png" | "image/webp" | null {
  if (!raw) return null;
  const base = raw.split(";")[0]?.trim().toLowerCase() ?? "";
  if (base === "image/png") return "image/png";
  if (base === "image/webp") return "image/webp";
  if (base === "image/jpeg" || base === "image/jpg") return "image/jpeg";
  return null;
}

function detectMimeFromBytes(bytes: Uint8Array): "image/jpeg" | "image/png" | "image/webp" | null {
  if (bytes.length < 12) return null;
  // JPEG: FF D8 FF
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) return "image/jpeg";
  // PNG: 89 50 4E 47
  if (bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47) {
    return "image/png";
  }
  // WebP: RIFF....WEBP
  if (
    bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46 &&
    bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50
  ) {
    return "image/webp";
  }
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
    return json(500, { error: "Server configuration is missing.", code: "config_missing" });
  }

  const authHeader = req.headers.get("Authorization") ?? "";
  const match = authHeader.match(/^Bearer\s+(.+)$/i);
  const token = match?.[1]?.trim();
  if (!token) {
    return json(401, { error: "Authentication required.", code: "unauthorized" });
  }

  const supabaseAdmin = createClient(supabaseUrl, serviceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  const { data: callerData, error: callerErr } = await supabaseAdmin.auth.getUser(token);
  if (callerErr || !callerData?.user) {
    return json(401, { error: "Invalid or expired session.", code: "unauthorized" });
  }

  const { data: profile } = await supabaseAdmin
    .from("profiles")
    .select("role")
    .eq("id", callerData.user.id)
    .maybeSingle();

  if (!profile || profile.role !== "admin") {
    return json(403, { error: "Owner/admin access is required.", code: "not_authorized" });
  }

  let body: Record<string, unknown> = {};
  try {
    const parsed = await req.json();
    if (parsed && typeof parsed === "object") body = parsed as Record<string, unknown>;
  } catch {
    return json(400, { error: "Invalid JSON body.", code: "invalid_json" });
  }

  const action = typeof body.action === "string" ? body.action : "status";

  if (action === "status") {
    const provider = getSearchProvider();
    return json(200, {
      search_configured: provider !== "none",
      provider,
    });
  }

  if (action === "search") {
    const query = typeof body.query === "string" ? body.query.trim().slice(0, 140) : "";
    if (!query) {
      return json(400, { error: "Enter a search query.", code: "query_required" });
    }
    const provider = getSearchProvider();
    if (provider === "none") {
      return json(200, {
        configured: false,
        provider: "none",
        results: [],
        message: "Automatic web image search needs a free API key (SERPER_API_KEY, BRAVE_SEARCH_API_KEY, or GOOGLE_SEARCH_API_KEY + GOOGLE_SEARCH_CX) in Supabase Edge Function secrets. You can still use Google Images + Paste/Drop URL right away.",
      });
    }
    try {
      let results: ImageCandidate[] = [];
      if (provider === "serper") {
        results = await searchWithSerper(query, Deno.env.get("SERPER_API_KEY")!.trim());
      } else if (provider === "brave") {
        results = await searchWithBrave(query, Deno.env.get("BRAVE_SEARCH_API_KEY")!.trim());
      } else {
        results = await searchWithGoogleCse(
          query,
          Deno.env.get("GOOGLE_SEARCH_API_KEY")!.trim(),
          Deno.env.get("GOOGLE_SEARCH_CX")!.trim(),
        );
      }
      return json(200, { configured: true, provider, query, results });
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Image search failed.";
      return json(502, { error: msg, code: "search_failed" });
    }
  }

  if (action === "fetch") {
    const rawUrl = typeof body.url === "string" ? body.url.trim() : "";
    const safeUrl = parseSafeImageUrl(rawUrl);
    if (!safeUrl) {
      return json(400, { error: "Enter a valid public http/https image URL.", code: "invalid_url" });
    }

    try {
      const res = await fetch(safeUrl.toString(), {
        method: "GET",
        redirect: "follow",
        headers: {
          "User-Agent": "Mozilla/5.0 (compatible; AlynPOS-ImageStudio/1.0)",
          Accept: "image/webp,image/png,image/jpeg,image/*;q=0.8",
        },
        signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
      });

      // Re-verify final redirected URL against SSRF rules.
      const finalUrl = parseSafeImageUrl(res.url || safeUrl.toString());
      if (!finalUrl) {
        return json(400, { error: "Image redirect target is not allowed.", code: "blocked_redirect" });
      }
      if (!res.ok) {
        return json(502, {
          error: `Could not download image from host (HTTP ${res.status}).`,
          code: "fetch_failed",
        });
      }

      const contentLen = Number(res.headers.get("content-length") ?? "0");
      if (contentLen > MAX_IMAGE_BYTES) {
        return json(400, { error: "Image is larger than the 5 MB limit.", code: "too_large" });
      }

      const buffer = new Uint8Array(await res.arrayBuffer());
      if (buffer.byteLength === 0) {
        return json(400, { error: "Downloaded image is empty.", code: "empty_image" });
      }
      if (buffer.byteLength > MAX_IMAGE_BYTES) {
        return json(400, { error: "Image is larger than the 5 MB limit.", code: "too_large" });
      }

      const mime = normalizeMime(res.headers.get("content-type")) ?? detectMimeFromBytes(buffer);
      if (!mime || !ALLOWED_IMAGE_TYPES.has(mime)) {
        return json(400, {
          error: "Only JPG, PNG, and WebP images are supported.",
          code: "unsupported_type",
        });
      }

      return new Response(buffer, {
        status: 200,
        headers: {
          ...CORS_HEADERS,
          "Content-Type": mime,
          "Cache-Control": "no-store",
        },
      });
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Failed to fetch image URL.";
      return json(502, { error: msg, code: "fetch_failed" });
    }
  }

  return json(400, { error: `Unknown action: ${action}`, code: "unknown_action" });
});
