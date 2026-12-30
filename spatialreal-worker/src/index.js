const JSON_HEADERS = {
  "content-type": "application/json; charset=utf-8",
  "cache-control": "no-store, no-cache, must-revalidate",
  "x-content-type-options": "nosniff",
};

function json(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: JSON_HEADERS });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          ...JSON_HEADERS,
          "access-control-allow-methods": "POST, OPTIONS",
          "access-control-allow-headers": "content-type",
          "access-control-max-age": "86400",
        },
      });
    }
    if (request.method !== "POST" || url.pathname !== "/session-token") {
      return json({ error: "not found" }, 404);
    }
    if (!env.SPATIALREAL_API_KEY || !env.SPATIALREAL_DEVICE_ACCESS_KEY) {
      return json({ error: "server is not configured" }, 503);
    }

    const authorization = request.headers.get("Authorization") || "";
    if (authorization !== `Bearer ${env.SPATIALREAL_DEVICE_ACCESS_KEY}`) {
      return json({ error: "unauthorized" }, 401);
    }

    // Personal-app guardrail. Cloudflare documents these limits as approximate
    // per-location counters; this is not a replacement for user authentication.
    const clientIp = request.headers.get("CF-Connecting-IP") || "unknown";
    const limit = await env.TOKEN_LIMITER.limit({ key: clientIp });
    if (!limit.success) {
      return json({ error: "too many token requests; try again shortly" }, 429);
    }

    try {
      const upstream = await fetch("https://api.spatialreal.com/v1/auth/session-token", {
        method: "POST",
        headers: {
          "X-API-KEY": env.SPATIALREAL_API_KEY,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ expire_at: Math.floor(Date.now() / 1000) + 3600 }),
      });
      if (!upstream.ok) {
        return json({ error: "SpatialReal rejected the token request", upstream_status: upstream.status }, 502);
      }
      const result = await upstream.json();
      if (typeof result.session_token !== "string" || !result.session_token) {
        return json({ error: "SpatialReal returned an invalid token response" }, 502);
      }
      return json({
        session_token: result.session_token,
        expire_at: result.expire_at,
      });
    } catch {
      return json({ error: "could not reach SpatialReal" }, 502);
    }
  },
};
