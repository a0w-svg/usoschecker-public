const DEFAULT_USOS_BASE = "https://usosapps.vistula.edu.pl/";
const MAX_BODY_BYTES = 8 * 1024 * 1024;
const MAX_FORM_BODY_BYTES = 256 * 1024;
const UPSTREAM_TIMEOUT_MS = 20_000;
const ALLOWED_ENDPOINT = /^services\/(?:[a-z0-9_]+\/)+[a-z0-9_]+$/;
const ALLOWED_OAUTH_CALLBACKS = new Set(["oob", "usoschecker://oauth"]);
const ALLOWED_MULTIPART_ENDPOINTS = new Set([
  "services/blobbox/put",
  "services/blobbox/put_unsigned",
  "services/mailclient/put_attachment",
]);

const textEncoder = new TextEncoder();

export function percentEncode(value) {
  return encodeURIComponent(String(value))
    .replace(/!/g, "%21")
    .replace(/'/g, "%27")
    .replace(/\(/g, "%28")
    .replace(/\)/g, "%29")
    .replace(/\*/g, "%2A")
    .replace(/%7E/g, "~");
}

export function buildSortedQuery(params) {
  const pairs = Object.entries(params).map(([k, v]) => [percentEncode(k), percentEncode(v)]);
  pairs.sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : a[1] < b[1] ? -1 : a[1] > b[1] ? 1 : 0));
  return pairs.map(([k, v]) => `${k}=${v}`).join("&");
}

export function isAllowedEndpoint(endpoint) {
  return typeof endpoint === "string" && ALLOWED_ENDPOINT.test(endpoint);
}

export function normalizeUsosBase(rawBase) {
  const value = (rawBase || DEFAULT_USOS_BASE).trim();
  const parsed = new URL(value);
  if (parsed.protocol !== "https:" || parsed.username || parsed.password || parsed.search || parsed.hash) {
    throw new Error("USOS_BASE must be a clean https URL");
  }
  return value.endsWith("/") ? value : `${value}/`;
}

async function hmacSha1Base64(keyStr, baseStr) {
  const cryptoKey = await crypto.subtle.importKey(
    "raw",
    textEncoder.encode(keyStr),
    { name: "HMAC", hash: "SHA-1" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign("HMAC", cryptoKey, textEncoder.encode(baseStr));
  const bytes = new Uint8Array(sig);
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

async function sha256Bytes(value) {
  const digest = await crypto.subtle.digest("SHA-256", textEncoder.encode(value));
  return new Uint8Array(digest);
}

async function constantTimeEqual(a, b) {
  const hashA = await sha256Bytes(a);
  const hashB = await sha256Bytes(b);
  let diff = 0;
  for (let i = 0; i < hashA.length; i++) {
    diff |= hashA[i] ^ hashB[i];
  }
  return diff === 0;
}

function jsonResponse(payload, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      ...extraHeaders,
    },
  });
}

function isPublicProxyAllowed(env) {
  return String(env?.ALLOW_PUBLIC_PROXY || "").trim().toLowerCase() === "true";
}

async function checkAccessToken(request, env) {
  const expected = typeof env?.PROXY_ACCESS_TOKEN === "string" ? env.PROXY_ACCESS_TOKEN.trim() : "";
  if (!expected) return isPublicProxyAllowed(env) ? "ok" : "misconfigured";
  const auth = request.headers.get("Authorization") || "";
  if (!auth.toLowerCase().startsWith("bearer ")) return "unauthorized";
  const supplied = auth.slice(7).trim();
  if (!supplied) return "unauthorized";
  return (await constantTimeEqual(supplied, expected)) ? "ok" : "unauthorized";
}

export async function signOAuthParams({
  method,
  url,
  params,
  consumerKey,
  consumerSecret,
  token = "",
  tokenSecret = "",
  timestamp = String(Math.floor(Date.now() / 1000)),
  nonce = crypto.randomUUID(),
}) {
  const signed = { ...params };
  signed.oauth_consumer_key = consumerKey;
  signed.oauth_signature_method = "HMAC-SHA1";
  signed.oauth_timestamp = timestamp;
  signed.oauth_nonce = nonce;
  signed.oauth_version = "1.0";
  if (token) {
    signed.oauth_token = token;
  }
  delete signed.oauth_signature;
  const base = `${method.toUpperCase()}&${percentEncode(url)}&${percentEncode(buildSortedQuery(signed))}`;
  const signingKey = `${percentEncode(consumerSecret)}&${percentEncode(tokenSecret)}`;
  signed.oauth_signature = await hmacSha1Base64(signingKey, base);
  return signed;
}

function parseFormBody(text) {
  const params = Object.create(null);
  if (!text) return params;
  for (const part of text.split("&")) {
    if (!part) continue;
    const eq = part.indexOf("=");
    if (eq === -1) {
      params[decodeURIComponent(part.replace(/\+/g, " "))] = "";
    } else {
      const k = decodeURIComponent(part.slice(0, eq).replace(/\+/g, " "));
      const v = decodeURIComponent(part.slice(eq + 1).replace(/\+/g, " "));
      params[k] = v;
    }
  }
  return params;
}

function collectSafeParams(sourceParams, endpoint) {
  const result = Object.create(null);
  for (const [name, value] of Object.entries(sourceParams)) {
    if (name.startsWith("oauth_")) {
      const allowedCallback = endpoint === "services/oauth/request_token" && name === "oauth_callback";
      const allowedVerifier = endpoint === "services/oauth/access_token" && name === "oauth_verifier";
      if (!allowedCallback && !allowedVerifier) {
        throw new Error(`Forbidden client OAuth parameter: ${name}`);
      }
      if (allowedCallback && !ALLOWED_OAUTH_CALLBACKS.has(String(value))) {
        throw new Error("Unsupported oauth_callback value.");
      }
    }
    result[name] = value;
  }
  return result;
}

class PayloadTooLargeError extends Error {
  constructor(message) {
    super(message);
    this.name = "PayloadTooLargeError";
  }
}

async function readBodyLimited(source, maxBytes) {
  const declared = Number(source.headers?.get("Content-Length") || "");
  if (Number.isFinite(declared) && declared > maxBytes) {
    throw new PayloadTooLargeError("Payload exceeds limit.");
  }
  if (!source.body || typeof source.body.getReader !== "function") {
    const buf = new Uint8Array(await source.arrayBuffer());
    if (buf.byteLength > maxBytes) throw new PayloadTooLargeError("Payload exceeds limit.");
    return buf;
  }
  const reader = source.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxBytes) {
        await reader.cancel().catch(() => {});
        throw new PayloadTooLargeError("Payload exceeds limit.");
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  const out = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    out.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return out;
}

export async function handleRequest(request, env, fetcher = fetch) {
  const reqUrl = new URL(request.url);
  const path = reqUrl.pathname;

  if (path === "/health" || path === "/") {
    if (request.method !== "GET") {
      return jsonResponse({ code: "method_not_allowed", message: "Only GET is allowed." }, 405);
    }
    const authState = await checkAccessToken(request, env);
    if (authState === "misconfigured") {
      return jsonResponse(
        { code: "proxy_misconfigured", message: "PROXY_ACCESS_TOKEN must be configured (or explicitly enable ALLOW_PUBLIC_PROXY=true)." },
        503,
        { "X-Usos-Proxy-Error": "misconfigured" },
      );
    }
    if (authState !== "ok") {
      return jsonResponse(
        { code: "proxy_unauthorized", message: "Missing or invalid access token." },
        401,
        { "X-Usos-Proxy-Error": "unauthorized" },
      );
    }
    const consumerKey = typeof env?.USOS_CONSUMER_KEY === "string" ? env.USOS_CONSUMER_KEY.trim() : "";
    const consumerSecret = typeof env?.USOS_CONSUMER_SECRET === "string" ? env.USOS_CONSUMER_SECRET.trim() : "";
    let usosBase = DEFAULT_USOS_BASE;
    try {
      usosBase = normalizeUsosBase(env?.USOS_BASE);
    } catch {
      return jsonResponse(
        { code: "proxy_misconfigured", message: "Invalid USOS_BASE configuration." },
        503,
        { "X-Usos-Proxy-Error": "misconfigured" },
      );
    }
    return jsonResponse({
      ok: true,
      service: "usos-key-proxy",
      configured: Boolean(consumerKey && consumerSecret),
      usosBase,
    });
  }

  if (!path.startsWith("/proxy/")) {
    return jsonResponse({ code: "not_found", message: "Unknown route." }, 404);
  }

  if (request.method !== "GET" && request.method !== "POST") {
    return jsonResponse({ code: "method_not_allowed", message: "Only GET and POST are allowed." }, 405);
  }

  const authState = await checkAccessToken(request, env);
  if (authState === "misconfigured") {
    return jsonResponse(
      { code: "proxy_misconfigured", message: "PROXY_ACCESS_TOKEN must be configured (or explicitly enable ALLOW_PUBLIC_PROXY=true)." },
      503,
      { "X-Usos-Proxy-Error": "misconfigured" },
    );
  }
  if (authState !== "ok") {
    return jsonResponse(
      { code: "proxy_unauthorized", message: "Missing or invalid access token." },
      401,
      { "X-Usos-Proxy-Error": "unauthorized" },
    );
  }

  const consumerKey = typeof env?.USOS_CONSUMER_KEY === "string" ? env.USOS_CONSUMER_KEY.trim() : "";
  const consumerSecret = typeof env?.USOS_CONSUMER_SECRET === "string" ? env.USOS_CONSUMER_SECRET.trim() : "";
  if (!consumerKey || !consumerSecret) {
    return jsonResponse(
      { code: "proxy_misconfigured", message: "USOS consumer credentials are not configured on the worker." },
      503,
      { "X-Usos-Proxy-Error": "misconfigured" },
    );
  }

  const endpoint = path.slice("/proxy/".length);
  if (!isAllowedEndpoint(endpoint)) {
    return jsonResponse({ code: "invalid_endpoint", message: "Unsupported USOS service endpoint." }, 400);
  }

  let usosBase;
  try {
    usosBase = normalizeUsosBase(env?.USOS_BASE);
  } catch {
    return jsonResponse(
      { code: "proxy_misconfigured", message: "Invalid USOS_BASE configuration." },
      503,
      { "X-Usos-Proxy-Error": "misconfigured" },
    );
  }

  const targetBaseUrl = `${usosBase}${endpoint}`;
  const token = (request.headers.get("X-Usos-Token") || "").trim();
  const tokenSecret = (request.headers.get("X-Usos-Token-Secret") || "").trim();
  const contentType = request.headers.get("Content-Type") || "";
  const isMultipart = request.method === "POST" && /^multipart\/form-data(?:\s*;|$)/i.test(contentType);

  if (isMultipart && !ALLOWED_MULTIPART_ENDPOINTS.has(endpoint)) {
    return jsonResponse({ code: "invalid_multipart", message: "Multipart upload is not allowed for this endpoint." }, 400);
  }

  let upstreamUrl = targetBaseUrl;
  let upstreamHeaders = {
    "User-Agent": "VistulaChecker-KeyProxy/1.0",
    "Accept": "application/json, text/plain, */*",
    "Cache-Control": "no-store",
  };
  let upstreamBody;

  try {
    if (isMultipart) {
      let rawBytes;
      try {
        rawBytes = await readBodyLimited(request, MAX_BODY_BYTES);
      } catch (err) {
        if (err instanceof PayloadTooLargeError) {
          return jsonResponse({ code: "payload_too_large", message: "Upload exceeds 8 MB limit." }, 413);
        }
        throw err;
      }
      const queryParams = Object.create(null);
      for (const [k, v] of reqUrl.searchParams.entries()) {
        queryParams[k] = v;
      }
      const safeParams = collectSafeParams(queryParams, endpoint);
      const oauthValues = {
        oauth_consumer_key: consumerKey,
        oauth_signature_method: "PLAINTEXT",
        oauth_timestamp: String(Math.floor(Date.now() / 1000)),
        oauth_nonce: crypto.randomUUID(),
        oauth_version: "1.0",
        oauth_signature: `${percentEncode(consumerSecret)}&${percentEncode(tokenSecret)}`,
      };
      if (token) {
        oauthValues.oauth_token = token;
      }
      const headerParts = Object.entries(oauthValues).map(
        ([k, v]) => `${percentEncode(k)}="${percentEncode(v)}"`,
      );
      upstreamHeaders["Authorization"] = `OAuth ${headerParts.join(", ")}`;
      upstreamHeaders["Content-Type"] = contentType;
      const qs = buildSortedQuery(safeParams);
      if (qs) {
        upstreamUrl = `${targetBaseUrl}?${qs}`;
      }
      upstreamBody = rawBytes;
    } else if (request.method === "POST") {
      if ([...reqUrl.searchParams.keys()].length > 0) {
        return jsonResponse({ code: "invalid_request", message: "Unexpected query parameters on POST request." }, 400);
      }
      let rawBytes;
      try {
        rawBytes = await readBodyLimited(request, MAX_FORM_BODY_BYTES);
      } catch (err) {
        if (err instanceof PayloadTooLargeError) {
          return jsonResponse({ code: "payload_too_large", message: "Request body exceeds 256 KB limit." }, 413);
        }
        throw err;
      }
      const bodyText = new TextDecoder().decode(rawBytes);
      const rawParams = parseFormBody(bodyText);
      const safeParams = collectSafeParams(rawParams, endpoint);
      const signed = await signOAuthParams({
        method: "POST",
        url: targetBaseUrl,
        params: safeParams,
        consumerKey,
        consumerSecret,
        token,
        tokenSecret,
      });
      upstreamHeaders["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8";
      upstreamBody = buildSortedQuery(signed);
    } else {
      const rawParams = Object.create(null);
      for (const [k, v] of reqUrl.searchParams.entries()) {
        rawParams[k] = v;
      }
      const safeParams = collectSafeParams(rawParams, endpoint);
      const signed = await signOAuthParams({
        method: "GET",
        url: targetBaseUrl,
        params: safeParams,
        consumerKey,
        consumerSecret,
        token,
        tokenSecret,
      });
      const qs = buildSortedQuery(signed);
      upstreamUrl = qs ? `${targetBaseUrl}?${qs}` : targetBaseUrl;
    }
  } catch (err) {
    return jsonResponse({ code: "invalid_request", message: err?.message || "Invalid request." }, 400);
  }

  let upstream;
  try {
    upstream = await fetcher(upstreamUrl, {
      method: request.method,
      headers: upstreamHeaders,
      body: request.method === "POST" ? upstreamBody : undefined,
      redirect: "manual",
      signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
    });
  } catch {
    return jsonResponse({ code: "upstream_unreachable", message: "Could not reach USOS." }, 502);
  }

  if (upstream.status >= 300 && upstream.status <= 399) {
    return jsonResponse({ code: "upstream_redirect", message: "Upstream returned a redirect." }, 502);
  }

  const outHeaders = new Headers({
    "Cache-Control": "no-store",
    "Content-Type": upstream.headers.get("Content-Type") || "application/json; charset=utf-8",
    "X-Content-Type-Options": "nosniff",
    "Content-Security-Policy": "default-src 'none'; sandbox",
  });
  const retryAfter = upstream.headers.get("Retry-After");
  if (retryAfter) {
    outHeaders.set("Retry-After", retryAfter);
  }

  let responseBytes;
  try {
    responseBytes = await readBodyLimited(upstream, MAX_BODY_BYTES);
  } catch (err) {
    if (err instanceof PayloadTooLargeError) {
      return jsonResponse({ code: "upstream_too_large", message: "USOS response exceeds 8 MB limit." }, 502);
    }
    return jsonResponse({ code: "upstream_read_failed", message: "Could not read USOS response." }, 502);
  }

  const isNullBodyStatus = upstream.status === 204 || upstream.status === 205 || upstream.status === 304;
  const responseBody = isNullBodyStatus && responseBytes.byteLength === 0 ? null : responseBytes;
  return new Response(responseBody, {
    status: upstream.status,
    headers: outHeaders,
  });
}

export default {
  async fetch(request, env) {
    return handleRequest(request, env);
  },
};
