const JSON_HEADERS = {
  "content-type": "application/json; charset=utf-8",
  "cache-control": "no-store, no-cache, must-revalidate",
  "x-content-type-options": "nosniff",
};

const SPATIALREAL_TOKEN_API = "https://api.spatialreal.com";
const SPATIALREAL_CONTROL_API = "https://api.spatialreal.cloud";

function json(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: JSON_HEADERS });
}

async function issueSessionToken(request, env) {
  if (!env.SPATIALREAL_API_KEY || !env.SPATIALREAL_DEVICE_ACCESS_KEY) {
    return json({ error: "server is not configured" }, 503);
  }

  const authorization = request.headers.get("Authorization") || "";
  if (authorization !== `Bearer ${env.SPATIALREAL_DEVICE_ACCESS_KEY}`) {
    return json({ error: "unauthorized" }, 401);
  }

  const clientIp = request.headers.get("CF-Connecting-IP") || "unknown";
  const limit = await env.TOKEN_LIMITER.limit({ key: clientIp });
  if (!limit.success) {
    return json({ error: "too many token requests; try again shortly" }, 429);
  }

  try {
    const upstream = await fetch(`${SPATIALREAL_TOKEN_API}/v1/auth/session-token`, {
      method: "POST",
      headers: {
        "X-API-KEY": env.SPATIALREAL_API_KEY,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ expire_at: Math.floor(Date.now() / 1000) + 3600 }),
    });
    if (!upstream.ok) {
      return json({
        error: "SpatialReal rejected the token request",
        upstream_status: upstream.status,
      }, 502);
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
    return json({ error: "could not reach SpatialReal token service" }, 502);
  }
}

/**
 * The Android SDK fetches avatar metadata from api.spatialreal.cloud.
 * Some mobile networks cannot reach that host reliably. Keep the upstream fixed
 * (never accept an arbitrary target URL) and forward the SDK request through this
 * Worker. The SDK's session-token bearer credential is passed through unchanged.
 */
async function proxySpatialRealControlApi(request, url) {
  if (request.method !== "GET" && request.method !== "HEAD") {
    return json({ error: "method not allowed" }, 405);
  }

  const upstreamUrl = new URL(url.pathname + url.search, SPATIALREAL_CONTROL_API);
  const headers = new Headers(request.headers);
  headers.delete("host");
  headers.delete("content-length");
  headers.delete("cf-connecting-ip");
  headers.delete("cf-ray");
  headers.delete("connection");

  try {
    const upstream = await fetch(new Request(upstreamUrl.toString(), {
      method: request.method,
      headers,
      redirect: "manual",
    }));
    const responseHeaders = new Headers(upstream.headers);
    responseHeaders.set("cache-control", "no-store, no-cache, must-revalidate");
    responseHeaders.set("x-content-type-options", "nosniff");
    return new Response(upstream.body, {
      status: upstream.status,
      statusText: upstream.statusText,
      headers: responseHeaders,
    });
  } catch {
    return json({ error: "could not reach SpatialReal metadata service" }, 502);
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (url.pathname === "/session-token") {
      if (request.method === "OPTIONS") {
        return new Response(null, {
          status: 204,
          headers: {
            ...JSON_HEADERS,
            "access-control-allow-methods": "POST, OPTIONS",
            "access-control-allow-headers": "content-type, authorization",
            "access-control-max-age": "86400",
          },
        });
      }
      if (request.method !== "POST") {
        return json({ error: "method not allowed" }, 405);
      }
      return issueSessionToken(request, env);
    }

    if (url.pathname.startsWith("/v2/character/")) {
      return proxySpatialRealControlApi(request, url);
    }

    return json({ error: "not found" }, 404);
  },
};
