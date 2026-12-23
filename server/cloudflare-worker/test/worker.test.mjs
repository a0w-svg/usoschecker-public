import test from "node:test";
import assert from "node:assert/strict";
import {
  buildSortedQuery,
  handleRequest,
  isAllowedEndpoint,
  percentEncode,
  signOAuthParams,
} from "../src/index.js";

const ENV = {
  USOS_CONSUMER_KEY: "ckey",
  USOS_CONSUMER_SECRET: "csec",
  USOS_BASE: "https://usosapps.vistula.edu.pl/",
  ALLOW_PUBLIC_PROXY: "true",
};

test("RFC 5849 percentEncode matches OAuth.kt escaping", () => {
  assert.equal(percentEncode("a b*c~d!()'"), "a%20b%2Ac~d%21%28%29%27");
});

test("HMAC-SHA1 signature matches known RFC 5849 test vector", async () => {
  const signed = await signOAuthParams({
    method: "GET",
    url: "https://usosapps.vistula.edu.pl/services/users/user",
    params: { fields: "id|first_name" },
    consumerKey: "ckey",
    consumerSecret: "csec",
    token: "utok",
    tokenSecret: "utsec",
    timestamp: "1700000000",
    nonce: "fixed-nonce",
  });
  assert.equal(signed.oauth_consumer_key, "ckey");
  assert.equal(signed.oauth_token, "utok");
  assert.equal(signed.oauth_signature_method, "HMAC-SHA1");
  assert.equal(signed.oauth_signature, "CP9W78z8HwkZDS2EKJUbSUHlqro=");

  // Independently verify RFC 5849 sorting by encoded key then encoded value.
  assert.equal(buildSortedQuery({ a0: "2", a: "1" }), "a=1&a0=2");
  assert.equal(buildSortedQuery({ "answers[0]": "2", answers: "1" }), "answers=1&answers%5B0%5D=2");
  assert.equal(buildSortedQuery({ b: "2", a: "1" }), "a=1&b=2");
});

test("health fails closed without PROXY_ACCESS_TOKEN and checks bearer token", async () => {
  const misconfigured = await handleRequest(new Request("https://proxy.example/health"), {});
  assert.equal(misconfigured.status, 503);
  assert.equal(misconfigured.headers.get("X-Usos-Proxy-Error"), "misconfigured");

  const unconfigured = await handleRequest(
    new Request("https://proxy.example/health"),
    { ALLOW_PUBLIC_PROXY: "true" },
  );
  assert.equal(unconfigured.status, 200);
  assert.deepEqual(await unconfigured.json(), {
    ok: true,
    service: "usos-key-proxy",
    configured: false,
    usosBase: "https://usosapps.vistula.edu.pl/",
  });

  const protectedEnv = { ...ENV, PROXY_ACCESS_TOKEN: "ptok" };
  const denied = await handleRequest(new Request("https://proxy.example/health"), protectedEnv);
  assert.equal(denied.status, 401);
  assert.equal(denied.headers.get("X-Usos-Proxy-Error"), "unauthorized");

  const allowed = await handleRequest(
    new Request("https://proxy.example/health", {
      headers: { Authorization: "Bearer ptok" },
    }),
    protectedEnv,
  );
  assert.equal(allowed.status, 200);
  assert.equal((await allowed.json()).configured, true);
});

test("proxy signs GET requests and forwards USOS token headers", async () => {
  let seenUrl = "";
  let seenOptions = null;
  const mockFetch = async (url, options) => {
    seenUrl = url;
    seenOptions = options;
    return new Response(JSON.stringify({ id: "42" }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };

  const res = await handleRequest(
    new Request("https://proxy.example/proxy/services/users/user?fields=id", {
      headers: {
        "X-Usos-Token": "utok",
        "X-Usos-Token-Secret": "utsec",
      },
    }),
    ENV,
    mockFetch,
  );

  assert.equal(res.status, 200);
  assert.equal(res.headers.get("Cache-Control"), "no-store");
  assert.deepEqual(await res.json(), { id: "42" });
  const parsed = new URL(seenUrl);
  assert.equal(`${parsed.origin}${parsed.pathname}`, "https://usosapps.vistula.edu.pl/services/users/user");
  assert.equal(parsed.searchParams.get("fields"), "id");
  assert.equal(parsed.searchParams.get("oauth_consumer_key"), "ckey");
  assert.equal(parsed.searchParams.get("oauth_token"), "utok");
  assert.equal(seenOptions.redirect, "manual");
});

test("proxy signs POST form requests and rejects non-services or injected oauth params", async () => {
  assert.equal(isAllowedEndpoint("services/users/user"), true);
  assert.equal(isAllowedEndpoint("services/../admin"), false);
  assert.equal(isAllowedEndpoint("admin/users"), false);

  const badEndpoint = await handleRequest(
    new Request("https://proxy.example/proxy/admin/secret"),
    ENV,
  );
  assert.equal(badEndpoint.status, 400);

  const injectedOAuth = await handleRequest(
    new Request("https://proxy.example/proxy/services/users/user?oauth_consumer_key=evil"),
    ENV,
  );
  assert.equal(injectedOAuth.status, 400);

  let postedBody = "";
  const mockFetch = async (_url, options) => {
    postedBody = String(options.body);
    return new Response("ok", { status: 200 });
  };
  const postRes = await handleRequest(
    new Request("https://proxy.example/proxy/services/grades/terms2", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: "term_id=2026Z",
    }),
    ENV,
    mockFetch,
  );
  assert.equal(postRes.status, 200);
  const form = new URLSearchParams(postedBody);
  assert.equal(form.get("term_id"), "2026Z");
  assert.equal(form.get("oauth_consumer_key"), "ckey");
});

test("proxy forwards USOSmail attachments and rejects multipart message sends", async () => {
  const request = action => new Request("https://proxy.example/proxy/services/mailclient/" + action + "?message_id=7", {
    method: "POST",
    headers: { "Content-Type": "multipart/form-data; boundary=abc", "X-Usos-Token": "utok", "X-Usos-Token-Secret": "utsec" },
    body: "--abc\r\n\r\nhi\r\n--abc--",
  });
  const result = await handleRequest(request("put_attachment"), ENV, async (url, options) => {
    assert.equal(new URL(url).searchParams.get("message_id"), "7");
    assert.equal(options.method, "POST");
    return new Response("{}", { status: 200 });
  });
  assert.equal(result.status, 200);
  assert.equal((await handleRequest(request("send_message"), ENV, () => assert.fail())).status, 400);
});

test("proxy rejects upstream 3xx redirects and handles multipart blobbox/put", async () => {
  const redirectRes = await handleRequest(
    new Request("https://proxy.example/proxy/services/users/user"),
    ENV,
    async () => new Response(null, { status: 302, headers: { Location: "https://evil.example" } }),
  );
  assert.equal(redirectRes.status, 502);

  let seenAuth = "";
  const multipartRes = await handleRequest(
    new Request("https://proxy.example/proxy/services/blobbox/put?item_id=1", {
      method: "POST",
      headers: {
        "Content-Type": "multipart/form-data; boundary=abc",
        "X-Usos-Token": "utok",
        "X-Usos-Token-Secret": "utsec",
      },
      body: "--abc\r\n\r\nhi\r\n--abc--",
    }),
    ENV,
    async (_url, options) => {
      seenAuth = options.headers.Authorization;
      return new Response("{}", { status: 200 });
    },
  );
  assert.equal(multipartRes.status, 200);
  assert.ok(seenAuth.startsWith("OAuth "));
  assert.ok(seenAuth.includes('oauth_signature_method="PLAINTEXT"'));
});

test("proxy rejects POST query params, oversized bodies, and handles upstream read errors", async () => {
  const postWithQuery = await handleRequest(
    new Request("https://proxy.example/proxy/services/oauth/request_token?extra=1", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: "oauth_callback=oob",
    }),
    ENV,
    async () => new Response("ok", { status: 200 }),
  );
  assert.equal(postWithQuery.status, 400);

  const tooBig = await handleRequest(
    new Request("https://proxy.example/proxy/services/users/user", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded", "Content-Length": String(300 * 1024) },
      body: "x=1",
    }),
    ENV,
    async () => new Response("ok", { status: 200 }),
  );
  assert.equal(tooBig.status, 413);

  const evilCallback = await handleRequest(
    new Request("https://proxy.example/proxy/services/oauth/request_token?oauth_callback=https://evil.example/cb"),
    ENV,
    async () => new Response("ok", { status: 200 }),
  );
  assert.equal(evilCallback.status, 400);

  for (const cb of ["oob", "usoschecker://oauth"]) {
    const okCallback = await handleRequest(
      new Request(`https://proxy.example/proxy/services/oauth/request_token?oauth_callback=${encodeURIComponent(cb)}`),
      ENV,
      async () => new Response("oauth_token=t&oauth_token_secret=s&oauth_callback_confirmed=true", { status: 200 }),
    );
    assert.equal(okCallback.status, 200);
    assert.equal(okCallback.headers.get("X-Content-Type-Options"), "nosniff");
    assert.equal(okCallback.headers.get("Content-Security-Policy"), "default-src 'none'; sandbox");
  }

  const brokenUpstream = await handleRequest(
    new Request("https://proxy.example/proxy/services/users/user"),
    ENV,
    async () => ({
      status: 200,
      headers: new Headers({ "Content-Type": "application/json" }),
      arrayBuffer: async () => { throw new Error("reset"); },
    }),
  );
  assert.equal(brokenUpstream.status, 502);
  assert.equal((await brokenUpstream.json()).code, "upstream_read_failed");

  const empty204 = await handleRequest(
    new Request("https://proxy.example/proxy/services/users/user"),
    ENV,
    async () => new Response(null, { status: 204 }),
  );
  assert.equal(empty204.status, 204);
  assert.equal(empty204.body, null);
});
