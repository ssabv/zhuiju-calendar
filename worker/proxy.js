const TMDB_API_BASE = "https://api.themoviedb.org/3";
const TVDB_API_BASE = "https://api4.thetvdb.com/v4";
const LEGACY_TVDB_PLACEHOLDER_TOKEN = "relay-placeholder";
const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_MAX_REQUESTS = 300;
const MAX_RATE_LIMIT_BUCKETS = 10_000;

const rateLimitBuckets = new Map();
let cachedTvdbToken = null;
let tvdbTokenExpiresAt = 0;
let tvdbLoginPromise = null;

export default {
    async fetch(request, env) {
        const url = new URL(request.url);
        const legacyLoginPath = url.pathname === "/tvdb/login";
        if (!legacyLoginPath && !url.pathname.startsWith("/tmdb/") && !url.pathname.startsWith("/tvdb/")) {
            return notFound();
        }

        const ip = request.headers.get("CF-Connecting-IP") || "unknown";
        const retryAfter = consumeRateLimit(ip);
        if (retryAfter !== null) {
            return jsonResponse({ error: "Too many requests" }, 429, { "Retry-After": String(retryAfter) });
        }

        if (legacyLoginPath) {
            if (request.method !== "POST") {
                return jsonResponse({ error: "Method not allowed" }, 405, { Allow: "POST" });
            }
            return jsonResponse({ data: { token: LEGACY_TVDB_PLACEHOLDER_TOKEN } }, 200);
        }

        if (request.method !== "GET") {
            return jsonResponse({ error: "Method not allowed" }, 405, { Allow: "GET" });
        }

        try {
            if (url.pathname.startsWith("/tvdb/")) return await proxyTvdb(url, env);
            return await proxyTmdb(url, env);
        } catch {
            return jsonResponse({ error: "Upstream request failed" }, 502);
        }
    },
};

async function proxyTvdb(url, env) {
    const upstreamPath = url.pathname.slice("/tvdb".length);
    if (!isAllowedTvdbPath(upstreamPath, url.searchParams)) return notFound();

    const token = await getTvdbToken(env);
    let response = await fetch(`${TVDB_API_BASE}${upstreamPath}${url.search}`, {
        method: "GET",
        headers: { Accept: "application/json", Authorization: `Bearer ${token}` },
    });
    if (response.status === 401) {
        if (cachedTvdbToken === token) {
            cachedTvdbToken = null;
            tvdbTokenExpiresAt = 0;
        }
        const renewedToken = await getTvdbToken(env);
        response = await fetch(`${TVDB_API_BASE}${upstreamPath}${url.search}`, {
            method: "GET",
            headers: { Accept: "application/json", Authorization: `Bearer ${renewedToken}` },
        });
    }
    return forwardResponse(response);
}

async function proxyTmdb(url, env) {
    const token = env.TMDB_API_READ_ACCESS_TOKEN || env.TMDB_KEY;
    if (!token) return jsonResponse({ error: "TMDB relay is not configured" }, 503);

    const upstreamPath = url.pathname.slice("/tmdb".length);
    const isReadToken = token.includes(".");
    const upstreamUrl = new URL(`${TMDB_API_BASE}${upstreamPath}${url.search}`);
    if (!isReadToken) upstreamUrl.searchParams.set("api_key", token);
    const headers = { Accept: "application/json" };
    if (isReadToken) headers.Authorization = `Bearer ${token}`;
    const response = await fetch(upstreamUrl, { method: "GET", headers });
    return forwardResponse(response);
}

function isAllowedTvdbPath(path, searchParams) {
    if (/^\/series\/[1-9]\d*\/extended$/.test(path)) return searchParams.size === 0;
    if (!/^\/series\/[1-9]\d*\/episodes\/default$/.test(path)) return false;
    if (searchParams.size !== 1 || !searchParams.has("page")) return false;
    const page = searchParams.get("page");
    return /^(0|[1-9]\d*)$/.test(page) && Number(page) < 20;
}

async function getTvdbToken(env) {
    if (cachedTvdbToken && Date.now() < tvdbTokenExpiresAt) return cachedTvdbToken;
    const tvdbKey = env.TVDB_API_KEY || env.TVDB_KEY;
    if (!tvdbKey) throw new Error("TVDB relay is not configured");

    if (!tvdbLoginPromise) {
        tvdbLoginPromise = (async () => {
            const response = await fetch(`${TVDB_API_BASE}/login`, {
                method: "POST",
                headers: { Accept: "application/json", "Content-Type": "application/json" },
                body: JSON.stringify({ apikey: tvdbKey }),
            });
            if (!response.ok) throw new Error("TVDB login failed");
            const payload = await response.json();
            const token = payload?.data?.token;
            if (typeof token !== "string" || token.length === 0) throw new Error("TVDB login returned no token");
            cachedTvdbToken = token;
            tvdbTokenExpiresAt = Date.now() + 20 * 24 * 60 * 60 * 1000;
            return token;
        })();
    }

    const login = tvdbLoginPromise;
    try {
        return await login;
    } finally {
        if (tvdbLoginPromise === login) tvdbLoginPromise = null;
    }
}

function consumeRateLimit(ip, now = Date.now()) {
    let bucket = rateLimitBuckets.get(ip);
    if (!bucket || now - bucket.startedAt >= RATE_LIMIT_WINDOW_MS) {
        bucket = { startedAt: now, count: 0 };
        rateLimitBuckets.set(ip, bucket);
    }
    if (bucket.count >= RATE_LIMIT_MAX_REQUESTS) {
        return Math.max(1, Math.ceil((bucket.startedAt + RATE_LIMIT_WINDOW_MS - now) / 1000));
    }
    bucket.count += 1;

    if (rateLimitBuckets.size > MAX_RATE_LIMIT_BUCKETS) {
        for (const [key, value] of rateLimitBuckets) {
            if (now - value.startedAt >= RATE_LIMIT_WINDOW_MS) rateLimitBuckets.delete(key);
        }
        while (rateLimitBuckets.size > MAX_RATE_LIMIT_BUCKETS) {
            rateLimitBuckets.delete(rateLimitBuckets.keys().next().value);
        }
    }
    return null;
}

function forwardResponse(response) {
    const headers = new Headers({
        "Cache-Control": "no-store",
        "Content-Type": response.headers.get("Content-Type") || "application/json",
    });
    return new Response(response.body, { status: response.status, headers });
}

function notFound() {
    return jsonResponse({ error: "Not found" }, 404);
}

function jsonResponse(body, status, extraHeaders = {}) {
    return new Response(JSON.stringify(body), {
        status,
        headers: { "Content-Type": "application/json", "Cache-Control": "no-store", ...extraHeaders },
    });
}