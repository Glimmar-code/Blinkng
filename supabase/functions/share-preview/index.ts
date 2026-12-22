const SHARE_ORIGIN = "https://blink.com.ng";
const PLAY_STORE_URL = "https://blink.com.ng/download/";
const ALLOWED_TYPES = new Set(["profile", "post", "reel", "market"]);

function firstKeyFromJsonEnv(name: string): string {
  const raw = Deno.env.get(name);
  if (!raw) return "";
  try {
    const parsed = JSON.parse(raw) as Record<string, string>;
    return parsed.default || Object.values(parsed).find(Boolean) || "";
  } catch {
    return "";
  }
}

function serviceKey(): string {
  return firstKeyFromJsonEnv("SUPABASE_SECRET_KEYS") || Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") || "";
}

function escapeHtml(value: unknown): string {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#039;");
}

function cleanText(value: unknown, max = 180): string {
  return String(value ?? "").replace(/\s+/g, " ").trim().slice(0, max);
}

function isUuid(value: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

function gatewayHeaders(key: string): HeadersInit {
  const headers: Record<string, string> = { apikey: key, Accept: "application/json" };
  if (key && !key.startsWith("sb_")) headers.Authorization = `Bearer ${key}`;
  return headers;
}

async function rest(path: string): Promise<unknown[]> {
  const base = Deno.env.get("SUPABASE_URL") || "";
  const key = serviceKey();
  if (!base || !key) throw new Error("Supabase runtime credentials are unavailable");
  const response = await fetch(`${base}/rest/v1/${path}`, {
    headers: gatewayHeaders(key),
    signal: AbortSignal.timeout(2500),
  });
  if (!response.ok) throw new Error(`REST lookup failed (${response.status})`);
  return await response.json() as unknown[];
}

function findTypeAndId(url: URL): { type: string; id: string } | null {
  const qType = (url.searchParams.get("type") || "").toLowerCase();
  const qId = (url.searchParams.get("id") || "").trim();
  if (ALLOWED_TYPES.has(qType) && qId) return { type: qType, id: qId };

  // Public profile share links use /@username, not /profile/username.
  if (/^\/@[^/]+\/?$/.test(url.pathname)) {
    return { type: "profile", id: decodeURIComponent(url.pathname.slice(2).replace(/\/$/, "")) };
  }
  const segments = url.pathname.split("/").filter(Boolean).map((v) => decodeURIComponent(v));
  for (let i = 0; i < segments.length - 1; i++) {
    const type = segments[i].toLowerCase();
    const id = segments[i + 1]?.trim() || "";
    if (ALLOWED_TYPES.has(type) && id) return { type, id };
  }
  return null;
}

type Preview = {
  type: string;
  id: string;
  title: string;
  description: string;
  image: string;
  imageAlt?: string;
  video?: string;
  canonicalUrl: string;
};

function safePreviewImage(value: unknown): string {
  const candidate = cleanText(value, 2048);
  if (!candidate) return "";
  try {
    const parsed = new URL(candidate);
    return parsed.protocol === "https:" && !parsed.username && !parsed.password
      ? parsed.toString()
      : "";
  } catch {
    return "";
  }
}

function firstPreviewImage(...values: unknown[]): string {
  for (const value of values) {
    const candidate = safePreviewImage(value);
    if (candidate) return candidate;
  }
  return "";
}

function brandFallbackImageUrl(type: string, id: string): string {
  const base = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, "");
  if (!base) return "";
  const query = new URLSearchParams({ type, id, format: "brand-image" });
  return `${base}/functions/v1/share-preview?${query.toString()}`;
}

function brandedFallbackSvg(type: string): string {
  const kind = ALLOWED_TYPES.has(type) ? type.toUpperCase() : "CONTENT";
  return `<?xml version="1.0" encoding="UTF-8"?>
<svg xmlns="http://www.w3.org/2000/svg" width="1200" height="630" viewBox="0 0 1200 630" role="img" aria-label="BLINK ${kind} preview">
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="#101827"/>
      <stop offset="0.55" stop-color="#1d3150"/>
      <stop offset="1" stop-color="#513a87"/>
    </linearGradient>
    <linearGradient id="accent" x1="0" y1="0" x2="1" y2="0">
      <stop offset="0" stop-color="#8b5cf6"/>
      <stop offset="1" stop-color="#37b7ff"/>
    </linearGradient>
  </defs>
  <rect width="1200" height="630" fill="url(#bg)"/>
  <circle cx="1010" cy="95" r="260" fill="#ffffff" opacity=".045"/>
  <circle cx="1120" cy="560" r="330" fill="#8b5cf6" opacity=".10"/>
  <rect x="82" y="82" width="72" height="8" rx="4" fill="url(#accent)"/>
  <text x="82" y="250" fill="#ffffff" font-family="Arial, sans-serif" font-size="112" font-weight="800" letter-spacing="-5">BLINK</text>
  <text x="88" y="324" fill="#d7e2f4" font-family="Arial, sans-serif" font-size="34" font-weight="600" letter-spacing="7">${kind} ON BLINK</text>
  <text x="88" y="510" fill="#b4c5df" font-family="Arial, sans-serif" font-size="26">Discover the moment. Open it in BLINK.</text>
  <rect x="88" y="550" width="160" height="7" rx="3.5" fill="url(#accent)"/>
</svg>`;
}

async function publicContent(id: string, type: string): Promise<Record<string, unknown> | null> {
  const base = Deno.env.get("SUPABASE_URL") || "";
  const key = serviceKey();
  if (!base || !key) throw new Error("Supabase runtime credentials are unavailable");
  // Reuse the existing authenticated-policy-independent PUBLIC content projection:
  // this RPC excludes inactive, non-Everyone posts AND private authors.
  const response = await fetch(`${base}/rest/v1/rpc/get_public_web_content`, {
    method: "POST",
    headers: { ...gatewayHeaders(key), "Content-Type": "application/json" },
    body: JSON.stringify({ p_content_id: id, p_content_type: type }),
    signal: AbortSignal.timeout(3000),
  });
  if (!response.ok) throw new Error(`Public content lookup failed (${response.status})`);
  const record = await response.json() as Record<string, unknown>;
  return record.available === true ? record : null;
}

async function buildPreview(type: string, id: string): Promise<Preview | null> {
  if (id.length > 128) return null;
  const canonicalUrl = type === "profile"
    ? `${SHARE_ORIGIN}/@${encodeURIComponent(id.replace(/^@+/, ""))}`
    : `${SHARE_ORIGIN}/${type}/${encodeURIComponent(id)}`;

  if (type === "profile") {
    const selector = isUuid(id)
      ? `id=eq.${encodeURIComponent(id)}`
      : `username=eq.${encodeURIComponent(id.replace(/^@+/, ""))}`;
    const rows = await rest(`profiles?${selector}&select=id,username,full_name,avatar_url,bio,professional_headline,university&limit=1`);
    const p = rows[0] as Record<string, unknown> | undefined;
    if (!p) return null;
    // A public link must not reveal private account biography/avatar.
    const privateRows = await rest(`user_settings?user_id=eq.${encodeURIComponent(String(p.id))}&select=private_account&limit=1`);
    if ((privateRows[0] as Record<string, unknown> | undefined)?.private_account === true) return null;
    const username = cleanText(p.username, 60);
    const fullName = cleanText(p.full_name, 90) || username;
    const detail = cleanText(p.professional_headline, 180) || cleanText(p.bio, 180) || cleanText(p.university, 180);
    return {
      type, id: String(p.id || id),
      title: `${fullName}${username ? ` (@${username})` : ""} on Blink`,
      description: detail || `View ${fullName}'s profile on Blink.`,
      image: firstPreviewImage(p.avatar_url) || brandFallbackImageUrl(type, id),
      imageAlt: `${fullName}'s profile picture`,
      canonicalUrl,
    };
  }

  if (!isUuid(id)) return null;
  if (type === "market") {
    const listings = await rest(
      `market_items?id=eq.${encodeURIComponent(id)}&status=eq.active&is_sold=eq.false&moderation_state=eq.approved&select=id,title,description,image_url,image_urls,seller_id,price,currency&limit=1`
    );
    const item = listings[0] as Record<string, unknown> | undefined;
    if (!item) return null;
    const seller = await rest(
      `profiles?id=eq.${encodeURIComponent(String(item.seller_id || ""))}&select=is_seller_active,seller_status,is_verified&limit=1`
    );
    const approved = seller[0] as Record<string, unknown> | undefined;
    if (!approved || approved.is_seller_active !== true ||
        approved.seller_status !== "active" || approved.is_verified !== true) return null;
    const imgs = Array.isArray(item.image_urls) ? item.image_urls.filter(Boolean).map(String) : [];
    return {
      type, id, title: `${cleanText(item.title, 105) || "Market item"} on Blink Market`,
      description: cleanText(item.description, 180) || "Explore this listing on Blink Market.",
      image: firstPreviewImage(imgs[0], item.image_url) || brandFallbackImageUrl(type, id),
      imageAlt: cleanText(item.title, 120) || "Blink Market listing",
      canonicalUrl
    };
  }
  const result = await publicContent(id, type);
  if (!result) return null;
  const content = (result.content || {}) as Record<string, unknown>;
  const author = (content.author || {}) as Record<string, unknown>;
  const username = cleanText(author.username, 60);
  const caption = cleanText(content.text, 180) || cleanText(content.caption, 180);
  const images = Array.isArray(content.imageUrls) ? content.imageUrls.filter(Boolean).map(String) : [];
  const video = type === "reel" ? safePreviewImage(content.videoUrl) : "";
  const explicitVideoThumbnail = firstPreviewImage(
    content.videoThumbnailUrl,
    content.video_thumbnail_url,
    content.thumbnailUrl,
    content.thumbnail_url,
    content.posterUrl,
    content.poster_url,
    content.coverImageUrl,
    content.cover_image_url
  );
  // A reel must preview its own poster/media, never silently substitute the
  // author's avatar. Posts prefer their first public photo; empty media uses
  // a BLINK-branded image generated by this same public Edge Function.
  const contentImage = type === "reel"
    ? firstPreviewImage(explicitVideoThumbnail, images[0])
    : firstPreviewImage(images[0]);
  return {
    type, id,
    title: `${type === "reel" ? "Reel" : "Post"}${username ? ` by @${username}` : ""} on Blink`,
    description: caption || `Open this ${type} on Blink.`,
    image: contentImage || brandFallbackImageUrl(type, id),
    imageAlt: type === "reel" ? "Blink reel thumbnail" : "Blink post image",
    video: video || undefined,
    canonicalUrl,
  };
}

function html(preview: Preview | null, requestedUrl: string): string {
  const p = preview || {
    type: "content",
    id: "",
    title: "Open on Blink",
    description: "See this content in the Blink app.",
    image: "",
    canonicalUrl: requestedUrl,
  };
  const imageMeta = p.image
    ? `<meta property="og:image" content="${escapeHtml(p.image)}"><meta property="og:image:alt" content="${escapeHtml(p.imageAlt || "Blink preview")}"><meta name="twitter:image" content="${escapeHtml(p.image)}">`
    : "";
  const videoMeta = p.video ? `<meta property="og:video" content="${escapeHtml(p.video)}"><meta property="og:video:type" content="video/mp4">` : "";
  return `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${escapeHtml(p.title)}</title>
<meta name="description" content="${escapeHtml(p.description)}">
<meta property="og:type" content="website"><meta property="og:site_name" content="Blink">
<meta property="og:title" content="${escapeHtml(p.title)}"><meta property="og:description" content="${escapeHtml(p.description)}">
<meta property="og:url" content="${escapeHtml(p.canonicalUrl)}">${imageMeta}${videoMeta}
<meta name="twitter:card" content="summary_large_image"><meta name="twitter:title" content="${escapeHtml(p.title)}"><meta name="twitter:description" content="${escapeHtml(p.description)}">
<style>body{font-family:system-ui,-apple-system,sans-serif;margin:0;background:#0d0d12;color:#fff;display:grid;place-items:center;min-height:100vh}.card{width:min(92vw,520px);background:#181820;border:1px solid #2d2d38;border-radius:24px;overflow:hidden;box-shadow:0 20px 70px #0008}.hero{width:100%;aspect-ratio:16/9;object-fit:cover;background:#24242f}.body{padding:24px}.muted{color:#b8b8c7;line-height:1.5}.actions{display:flex;gap:10px;flex-wrap:wrap;margin-top:20px}a{padding:12px 16px;border-radius:14px;text-decoration:none;font-weight:700}.primary{background:#8b5cf6;color:white}.secondary{background:#2a2a35;color:white}</style></head>
<body><main class="card">${p.image ? `<img class="hero" src="${escapeHtml(p.image)}" alt="Preview">` : ""}<section class="body"><h1>${escapeHtml(p.title)}</h1><p class="muted">${escapeHtml(p.description)}</p><div class="actions"><a class="primary" href="${escapeHtml(p.canonicalUrl)}">Open in Blink</a><a class="secondary" href="${PLAY_STORE_URL}">Get Blink</a></div></section></main></body></html>`;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "GET" && req.method !== "HEAD") return new Response("Method not allowed", { status: 405 });
  const url = new URL(req.url);
  const parsed = findTypeAndId(url);
  if (!parsed) return new Response("Invalid Blink share link", { status: 400 });

  if (url.searchParams.get("format") === "brand-image") {
    return new Response(
      req.method === "HEAD" ? null : brandedFallbackSvg(parsed.type),
      {
        status: 200,
        headers: {
          "Content-Type": "image/svg+xml; charset=utf-8",
          "Cache-Control": "public, max-age=3600, s-maxage=86400",
          "X-Content-Type-Options": "nosniff",
        },
      }
    );
  }

  try {
    const preview = await buildPreview(parsed.type, parsed.id);
    if (url.searchParams.get("format") === "json") {
      return Response.json(preview || { available: false }, {
        status: preview ? 200 : 404,
        headers: { "Cache-Control": "public, max-age=60, s-maxage=300" },
      });
    }
    return new Response(html(preview, `${SHARE_ORIGIN}/${parsed.type}/${encodeURIComponent(parsed.id)}`), {
      status: preview ? 200 : 404,
      headers: {
        "Content-Type": "text/html; charset=utf-8",
        "Cache-Control": "public, max-age=60, s-maxage=300",
        "X-Content-Type-Options": "nosniff",
      },
    });
  } catch (error) {
    console.error("share-preview error", error);
    if (url.searchParams.get("format") === "json") {
      return Response.json({ error: "Preview temporarily unavailable" }, { status: 503 });
    }
    return new Response(html(null, `${SHARE_ORIGIN}/${parsed.type}/${encodeURIComponent(parsed.id)}`), {
      status: 503,
      headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" },
    });
  }
});
