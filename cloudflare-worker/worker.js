/**
 * KAKTARUA (কাকতাড়ুয়া) — Secure Cloudflare Worker AI & Weather Edge Proxy (v3)
 * Powered by Kaktarua WeatherBird (kaktarua.org)
 *
 * Capabilities & Security Safeguards:
 * 1. GEMINI_API_KEY stays 100% on Cloudflare's server (Environment Secret) — NEVER in the Android APK.
 * 2. Latest Gemini 4 & 3.x model support:
 *      - Primary: gemini-4-hydrogen (ThinkingLevel.LOW)
 *      - Supported: gemini-4-hydrogen, gemini-4-neon, gemini-4-carbon, gemini-3.8-flash, gemini-3.5-flash-lite
 *      - Multi-tier automatic failover -> gemini-4-hydrogen -> gemini-3.5-flash-lite (ThinkingLevel.MINIMAL)
 * 3. Verifies Android package header (X-Meghdoot-App) and optional shared secret (APP_PROXY_TOKEN)
 *    using constant-time comparison.
 * 4. Payload size limit (6 MB) + maxOutputTokens cap (2048) + per-IP rate limiting (30 req / 10 min).
 * 5. Edge-cached Bangladesh + 24 bordering regional station observation endpoint (GET /v1/synop, 20-min cache).
 *
 * Required Cloudflare Secret (Worker Settings -> Variables and Secrets):
 *   GEMINI_API_KEY   = <your Google AI Studio Gemini API key>
 * Optional Cloudflare Secret:
 *   APP_PROXY_TOKEN  = <any private random string matching MEGHDOOT_PROXY_TOKEN in AI Studio Secrets>
 */

const ALLOWED_PACKAGE = "com.aistudio.meghdoot.wrbqzn";
const WORKER_VERSION = 3;
const PRIMARY_MODEL = "gemini-4-hydrogen";
const FALLBACK_MODEL = "gemini-3.5-flash-lite";
const BORDER_SYNOP_IDS = new Set([
  "42398", "42399", "42403", "42404", "42406", "42407", "42410",
  "42503", "42515", "42516", "42527", "42603", "42619", "42623",
  "42706", "42709", "42711", "42714", "42724", "42726",
  "42807", "42809", "42811", "42812",
]);
const ALLOWED_MODELS = new Set([
  "gemini-4-hydrogen",
  "gemini-4-neon",
  "gemini-4-carbon",
  "gemini-3.8-flash",
  "gemini-3.5-flash-lite",
]);
const MAX_BODY_BYTES = 6 * 1024 * 1024; // 6 MB (safe for compressed Sky Scan / Radar JPEGs)
const MAX_OUTPUT_TOKENS = 2048;

// Lightweight per-isolate sliding window rate limit (30 requests per 10 minutes per IP)
const RATE_WINDOW_MS = 10 * 60 * 1000;
const RATE_MAX_REQUESTS = 30;
const ipHits = new Map();

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    // Health & capability discovery endpoint (GET / or /health)
    if (request.method === "GET" && (url.pathname === "/" || url.pathname === "/health")) {
      return jsonResponse(
        {
          service: "Kaktarua WeatherBird AI & Weather Edge Proxy",
          version: WORKER_VERSION,
          status: env.GEMINI_API_KEY ? "ready" : "missing_gemini_api_key_secret",
          primaryModel: PRIMARY_MODEL,
          models: Array.from(ALLOWED_MODELS),
          synopEdge: true,
          regionalBorderFusion: true,
        },
        200
      );
    }

    // Verify Kaktarua Android client header for all protected endpoints
    const appHeader = (request.headers.get("X-Meghdoot-App") || "").trim();
    if (appHeader !== ALLOWED_PACKAGE) {
      return jsonResponse({ error: "Unauthorized client application." }, 403);
    }

    // Verify optional shared proxy token (constant-time) if configured in Cloudflare Secrets
    const expectedToken = (env.APP_PROXY_TOKEN || "").trim();
    if (expectedToken.length > 0) {
      const providedToken = (request.headers.get("X-Meghdoot-Token") || "").trim();
      if (!timingSafeEqual(providedToken, expectedToken)) {
        return jsonResponse({ error: "Invalid proxy authentication token." }, 401);
      }
    }

    // Edge-cached Bangladesh synoptic observation endpoint (GET /v1/synop)
    if (request.method === "GET" && url.pathname === "/v1/synop") {
      return handleSynopEdge(request, ctx);
    }

    // Only accept POST on / or /v1/stream for AI streaming
    if (request.method !== "POST" || (url.pathname !== "/" && url.pathname !== "/v1/stream")) {
      return jsonResponse({ error: "Method or path not allowed" }, 405);
    }

    // Verify server-side GEMINI_API_KEY secret is configured
    const apiKey = (env.GEMINI_API_KEY || "").trim();
    if (!apiKey) {
      return jsonResponse(
        { error: "Server secret GEMINI_API_KEY is not configured in Cloudflare Worker Settings." },
        503
      );
    }

    // Per-IP sliding-window rate limiting
    const clientIp = request.headers.get("CF-Connecting-IP") || "unknown";
    if (!checkRateLimit(clientIp)) {
      return jsonResponse(
        { error: "Rate limit exceeded. Please wait a few minutes before retrying." },
        429
      );
    }

    // Validate payload size before parsing
    const contentLength = Number(request.headers.get("Content-Length") || "0");
    if (contentLength > MAX_BODY_BYTES) {
      return jsonResponse({ error: "Request payload too large (max 6 MB)." }, 413);
    }

    let bodyText;
    try {
      bodyText = await request.text();
    } catch {
      return jsonResponse({ error: "Unable to read request body." }, 400);
    }
    if (bodyText.length > MAX_BODY_BYTES) {
      return jsonResponse({ error: "Request payload too large (max 6 MB)." }, 413);
    }

    let payload;
    try {
      payload = JSON.parse(bodyText);
    } catch {
      return jsonResponse({ error: "Invalid JSON body." }, 400);
    }

    if (!payload || !Array.isArray(payload.contents) || payload.contents.length === 0) {
      return jsonResponse({ error: "Missing required 'contents' array." }, 400);
    }

    // Build ordered failover chain: requestedModel -> PRIMARY_MODEL (gemini-4-hydrogen) -> FALLBACK_MODEL (gemini-3.5-flash-lite)
    const requestedModel = typeof payload.model === "string" ? payload.model.trim() : PRIMARY_MODEL;
    const firstModel = ALLOWED_MODELS.has(requestedModel) ? requestedModel : PRIMARY_MODEL;

    const modelChain = [];
    for (const candidate of [firstModel, PRIMARY_MODEL, FALLBACK_MODEL]) {
      if (!modelChain.includes(candidate)) {
        modelChain.push(candidate);
      }
    }

    const maxTokens = Math.min(
      MAX_OUTPUT_TOKENS,
      Math.max(128, Number(payload.generationConfig?.maxOutputTokens) || MAX_OUTPUT_TOKENS)
    );
    const temperature =
      typeof payload.generationConfig?.temperature === "number"
        ? Math.min(1.2, Math.max(0, payload.generationConfig.temperature))
        : 0.35;

    let upstream = null;
    for (let i = 0; i < modelChain.length; i++) {
      const model = modelChain[i];
      const thinkingLevel = model === FALLBACK_MODEL ? "MINIMAL" : "LOW";
      const sanitizedBody = {
        contents: payload.contents,
        generationConfig: {
          maxOutputTokens: maxTokens,
          temperature,
          thinkingConfig: { thinkingLevel },
        },
      };
      if (payload.systemInstruction && Array.isArray(payload.systemInstruction.parts)) {
        sanitizedBody.systemInstruction = { parts: payload.systemInstruction.parts };
      }

      upstream = await callGeminiStream(model, apiKey, JSON.stringify(sanitizedBody));
      if (upstream.ok) {
        return new Response(upstream.body, {
          status: 200,
          headers: {
            "Content-Type": "text/event-stream; charset=utf-8",
            "Cache-Control": "no-cache, no-store, must-revalidate",
            "X-Content-Type-Options": "nosniff",
            "X-Active-Model": model,
          },
        });
      }
      if (!shouldFailover(upstream.status)) {
        break;
      }
    }

    const errStatus = upstream ? upstream.status : 503;
    const errText = upstream ? await upstream.text().catch(() => "") : "";
    return jsonResponse(
      {
        error: extractUpstreamError(errText, errStatus),
        status: errStatus,
      },
      errStatus
    );
  },
};

async function handleSynopEdge(request, ctx) {
  const cache = caches.default;
  const cacheKey = new Request("https://kaktarua-edge.internal/v1/synop/bd-regional-v3", {
    method: "GET",
  });
  const cached = await cache.match(cacheKey);
  if (cached) {
    return cached;
  }

  const formatBegin = (hoursAgo) => {
    const dt = new Date(Date.now() - hoursAgo * 60 * 60 * 1000);
    const pad = (n) => String(n).padStart(2, "0");
    return (
      dt.getUTCFullYear() +
      pad(dt.getUTCMonth() + 1) +
      pad(dt.getUTCDate()) +
      pad(dt.getUTCHours()) +
      "00"
    );
  };

  const bdUrl = `https://www.ogimet.com/cgi-bin/getsynop?state=Ban&begin=${formatBegin(26)}`;
  const borderUrl = `https://www.ogimet.com/cgi-bin/getsynop?block=42&begin=${formatBegin(18)}`;
  const fetchOpts = {
    headers: { "User-Agent": "Mozilla/5.0 KaktaruaWeatherBirdEdge/3.0" },
  };

  const [bdRes, borderRes] = await Promise.allSettled([
    fetch(bdUrl, fetchOpts),
    fetch(borderUrl, fetchOpts),
  ]);

  let bdText = "";
  if (bdRes.status === "fulfilled" && bdRes.value.ok) {
    bdText = await bdRes.value.text();
  }
  if (!bdText || !bdText.includes("AAXX")) {
    return jsonResponse({ error: "Primary station feed unavailable" }, 502);
  }

  let borderFiltered = "";
  if (borderRes.status === "fulfilled" && borderRes.value.ok) {
    try {
      const rawBorder = await borderRes.value.text();
      const kept = [];
      for (const line of rawBorder.split(/\r?\n/)) {
        if (line.length >= 6 && line[5] === "," && BORDER_SYNOP_IDS.has(line.slice(0, 5))) {
          kept.push(line);
        }
      }
      if (kept.length > 0) {
        borderFiltered = "\n" + kept.join("\n");
      }
    } catch {
      // Optional border feed — never fail primary Bangladesh response
    }
  }

  const combined = bdText + borderFiltered;
  const out = new Response(combined, {
    status: 200,
    headers: {
      "Content-Type": "text/plain; charset=utf-8",
      "Cache-Control": "public, max-age=1200",
      "X-Content-Type-Options": "nosniff",
      "X-Station-Network": "95-endpoints",
    },
  });
  if (ctx && typeof ctx.waitUntil === "function") {
    ctx.waitUntil(cache.put(cacheKey, out.clone()));
  }
  return out;
}

async function callGeminiStream(model, apiKey, bodyJson) {
  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
    model
  )}:streamGenerateContent?alt=sse`;

  return fetch(endpoint, {
    method: "POST",
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      Accept: "text/event-stream",
      "x-goog-api-key": apiKey,
    },
    body: bodyJson,
  });
}

function shouldFailover(status) {
  return (
    status === 400 ||
    status === 404 ||
    status === 429 ||
    status === 500 ||
    status === 502 ||
    status === 503 ||
    status === 504
  );
}

function extractUpstreamError(raw, status) {
  try {
    const parsed = JSON.parse(raw);
    const first = Array.isArray(parsed) ? parsed[0] : parsed;
    if (first?.error?.message) return first.error.message;
  } catch {
    // ignore JSON parse failure
  }
  return `Upstream Gemini API error (HTTP ${status})`;
}

function checkRateLimit(ip) {
  const now = Date.now();
  const list = (ipHits.get(ip) || []).filter((ts) => now - ts < RATE_WINDOW_MS);
  if (list.length >= RATE_MAX_REQUESTS) {
    ipHits.set(ip, list);
    return false;
  }
  list.push(now);
  ipHits.set(ip, list);
  if (ipHits.size > 5000) {
    const oldestKey = ipHits.keys().next().value;
    if (oldestKey) ipHits.delete(oldestKey);
  }
  return true;
}

function timingSafeEqual(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function jsonResponse(obj, status) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}
