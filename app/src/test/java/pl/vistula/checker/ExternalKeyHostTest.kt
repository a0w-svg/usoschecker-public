package pl.vistula.checker

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExternalKeyHostTest {
    private class MockConn(
        var body: String = "{}",
        var status: Int = 200,
        private val headers: Map<String, String> = emptyMap()
    ) : HttpURLConnection(URL("https://proxy.example/")) {
        val sent = ByteArrayOutputStream()
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray(StandardCharsets.UTF_8))
        override fun getErrorStream(): InputStream = inputStream
        override fun getOutputStream(): OutputStream = sent
        override fun getContentType(): String = "application/json"
        override fun getHeaderField(name: String?): String? = headers[name]
    }

    private class MemoryVault : VaultStore {
        private var state = JSONObject()
        private var writeSeq = 0L
        override val storePath: String = "memory://external-host-test"
        override fun read(): JSONObject = JSONObject(state.toString())
        override fun write(value: JSONObject) {
            state = JSONObject(value.toString())
            writeSeq++
        }
        override fun clear() {
            state = JSONObject()
            writeSeq++
        }
        override fun stamp(): Long = writeSeq
    }

    @Test
    fun normalizeUrlAcceptsPublicHttpsAndRejectsUnsafeUrls() {
        assertEquals("https://usos.workers.dev", ExternalKeyHost.normalizeUrl("https://USOS.workers.dev/"))
        assertEquals("https://example.com:8443/v1", ExternalKeyHost.normalizeUrl(" https://example.com:8443/v1/// "))
        assertEquals("usos.workers.dev", ExternalKeyHost.hostLabel("https://usos.workers.dev/path"))

        val rejected = listOf(
            "",
            "http://usos.workers.dev",
            "https://user:pass@usos.workers.dev",
            "https://usos.workers.dev?foo=bar",
            "https://usos.workers.dev#frag",
            "https://localhost",
            "https://localhost.",
            "https://sub.localhost",
            "https://mybox.local",
            "https://mybox.local.",
            "https://service.internal",
            "https://service.internal.",
            "https://intranet",
            "https://127.0.0.1",
            "https://0177.0.0.1",
            "https://127.1",
            "https://2130706433",
            "https://0x7f000001",
            "https://224.0.0.1",
            "https://10.0.0.5",
            "https://192.168.1.1",
            "https://172.16.5.4",
            "https://169.254.169.254",
            "https://100.64.0.1",
            "https://[::1]",
            "https://[::127.0.0.1]",
            "https://[64:ff9b::127.0.0.1]",
            "https://[::ffff:0:127.0.0.1]",
            "https://[2002:7f00:0001::]",
            "https://[2606:4700::1%25eth0]",
            "https://[fe80::1]",
            "https://[ff02::1]",
            "https://usos.workers.dev/../secret"
        )
        for (url in rejected) {
            try {
                ExternalKeyHost.normalizeUrl(url)
                fail("Should reject URL: $url")
            } catch (_: IllegalArgumentException) {
                // Expected
            }
        }
        try {
            ExternalKeyHost.validateResolvedHost("https://proxy.example") {
                arrayOf(java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            }
            fail("Should reject private resolved IP")
        } catch (_: IOException) {
            // Expected
        }
        try {
            ExternalKeyHost.probe("https://proxy.example", "tok\nen", connections = UsosClient.ConnectionSource { MockConn() })
            fail("Should reject control char in proxy token")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun probeReportsConfiguredUnconfiguredUnauthorizedAndRejectsRedirects() {
        var seenHeader: String? = null
        val ready = ExternalKeyHost.probe(
            "https://proxy.workers.dev/",
            "tok123",
            UsosClient.ConnectionSource { address ->
                assertEquals("https://proxy.workers.dev/health", address)
                MockConn("""{"ok":true,"service":"usos-key-proxy","configured":true}""").also {
                    seenHeader = null
                    // Captured after request property setup below
                }
            }
        )
        assertTrue(ready.ok)
        assertTrue(ready.configured)
        assertNull(seenHeader)

        lateinit var captured: MockConn
        val unconfigured = ExternalKeyHost.probe(
            "https://proxy.workers.dev",
            "tok123",
            UsosClient.ConnectionSource {
                MockConn("""{"ok":true,"service":"usos-key-proxy","configured":false}""").also { captured = it }
            }
        )
        assertTrue(unconfigured.ok)
        assertFalse(unconfigured.configured)
        assertEquals("Bearer tok123", captured.getRequestProperty("Authorization"))
        assertFalse(captured.instanceFollowRedirects)

        val unauthorized = ExternalKeyHost.probe(
            "https://proxy.workers.dev",
            "wrong",
            UsosClient.ConnectionSource { MockConn("""{"code":"proxy_unauthorized"}""", 401) }
        )
        assertFalse(unauthorized.ok)
        assertEquals(401, unauthorized.status)

        try {
            ExternalKeyHost.probe(
                "https://proxy.workers.dev",
                "",
                UsosClient.ConnectionSource { MockConn("", 302) }
            )
            fail("Must reject 3xx redirects")
        } catch (_: IOException) {
            // Expected
        }
    }

    @Test
    fun clientRoutesSignedRequestsThroughProxyAndLeavesUnsignedDirect() {
        val state = JSONObject()
            .put("proxyUrl", "https://proxy.workers.dev/")
            .put("proxyToken", "ptok")
            .put("token", "utok")
            .put("tokenSecret", "utsec")
            .put("scopes", "grades|studies|offline_access")

        val seenUrls = ArrayList<String>()
        val seenConns = ArrayList<MockConn>()
        val client = UsosClient(state, {}) { address ->
            seenUrls.add(address)
            val body = when {
                address.contains("services/oauth/request_token") -> "oauth_token=rt&oauth_token_secret=rs&oauth_callback_confirmed=true"
                address.contains("services/oauth/access_token") -> "oauth_token=at&oauth_token_secret=as"
                else -> """{"id":"42"}"""
            }
            MockConn(body).also { seenConns.add(it) }
        }

        val beginRes = client.begin("grades|studies", "oob")
        assertEquals("rt", beginRes["oauth_token"])
        assertTrue(seenUrls[0].startsWith("https://proxy.workers.dev/proxy/services/oauth/request_token?"))
        assertFalse(seenUrls[0].contains("oauth_signature"))
        assertEquals("1", seenConns[0].getRequestProperty("X-Usos-Sign"))
        assertEquals("Bearer ptok", seenConns[0].getRequestProperty("Authorization"))

        val finishRes = client.finish(JSONObject().put("requestToken", "rt").put("requestSecret", "rs"), "123456")
        assertEquals("at", finishRes["oauth_token"])
        assertTrue(seenUrls[1].startsWith("https://proxy.workers.dev/proxy/services/oauth/access_token?"))
        assertEquals("rt", seenConns[1].getRequestProperty("X-Usos-Token"))
        assertEquals("rs", seenConns[1].getRequestProperty("X-Usos-Token-Secret"))

        client.get("services/users/user", mapOf("fields" to "id"))
        assertTrue(seenUrls[2].startsWith("https://proxy.workers.dev/proxy/services/users/user?"))
        assertEquals("utok", seenConns[2].getRequestProperty("X-Usos-Token"))
        assertEquals("utsec", seenConns[2].getRequestProperty("X-Usos-Token-Secret"))

        // Unsigned explore call (consumer == ignored) still targets USOS directly
        val unsignedMeta = JSONObject()
            .put("name", "services/apiref/method")
            .put("auth_options", JSONObject().put("consumer", "ignored").put("token", "ignored"))
        client.explore(unsignedMeta, mapOf("name" to "services/users/user"), "GET", null, null)
        assertTrue(seenUrls[3].startsWith(UsosClient.BASE + "services/apiref/method?"))

        // Signed multipart upload goes to proxy without OAuth Authorization overwrite
        val uploadMeta = JSONObject()
            .put("name", "services/blobbox/put")
            .put("auth_options", JSONObject().put("consumer", "required").put("token", "required"))
        client.explore(uploadMeta, mapOf("item_id" to "1"), "POST", byteArrayOf(1, 2, 3), "doc.pdf")
        assertTrue(seenUrls[4].startsWith("https://proxy.workers.dev/proxy/services/blobbox/put?"))
        assertEquals("Bearer ptok", seenConns[4].getRequestProperty("Authorization"))
        assertEquals("utok", seenConns[4].getRequestProperty("X-Usos-Token"))
    }

    @Test
    fun repositoryBeginWithExternalHostFinishAndSameAccountWorkEndToEnd() {
        val vault = MemoryVault()
        val repo = SharedRepository(
            vault,
            clients = SharedRepository.ClientFactory { state ->
                UsosClient(state, {}) { address ->
                    when {
                        address.contains("services/oauth/request_token") ->
                            MockConn("oauth_token=req1&oauth_token_secret=sec1&oauth_callback_confirmed=true")
                        address.contains("services/oauth/access_token") ->
                            MockConn("oauth_token=acc1&oauth_token_secret=accsec1")
                        address.contains("services/users/user") ->
                            MockConn("""{"id":"1","first_name":"Ala","last_name":"Makota"}""")
                        else -> MockConn("{}")
                    }
                }
            }
        )

        repo.beginWithExternalHost("https://my-proxy.workers.dev/", "secret-tok", "grades|studies", "oob")
        val pending = repo.read()
        assertEquals("", pending.optString("key"))
        assertEquals("", pending.optString("secret"))
        assertEquals("https://my-proxy.workers.dev", pending.optString("proxyUrl"))
        assertEquals("secret-tok", pending.optString("proxyToken"))
        assertEquals("req1", pending.optString("requestToken"))

        repo.finish("654321")
        val connected = repo.read()
        assertEquals("acc1", connected.optString("token"))
        assertEquals("Ala Makota", connected.optString("user"))
        assertTrue(SharedRepository.sameAccount(connected, JSONObject(connected.toString())))
        assertFalse(SharedRepository.sameAccount(connected, JSONObject(connected.toString()).put("proxyUrl", "https://other.workers.dev")))
    }

    @Test
    fun proxyUnauthorizedDoesNotSetUsosSessionExpiredFlag() {
        val state = JSONObject().put("proxyUrl", "https://proxy.workers.dev").put("proxyToken", "bad")
        val client = UsosClient(state, {}) { _ ->
            MockConn("""{"code":"proxy_unauthorized"}""", 401, mapOf("X-Usos-Proxy-Error" to "unauthorized"))
        }.withRetryPause { }
        try {
            client.get("services/users/user", emptyMap())
            fail()
        } catch (e: UsosClient.ApiException) {
            assertEquals(401, e.status)
            assertFalse(e.authorization)
            assertTrue(e.message.contains("HTTP 401"))
        }
    }
}
