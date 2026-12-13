package pl.vistula.checker.core

import java.io.IOException
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import pl.vistula.checker.UsosClient

class ApiResilienceAndStatusTest {
    private fun apiException(status: Int, body: String = """{"message":"refused"}"""): UsosClient.ApiException =
        UsosClient.ApiException(status, ApiFailure(status, body, null, 1_000_000L), "services/sample/call")

    @Test
    fun diagnosticsRecordsPartialHttpAndFormatFailuresWithoutLeakingRawMessages() {
        val diag = ServiceDiagnostics()
        diag.recordSuccess()
        diag.recordMissingScope("staff_perspective")
        diag.recordMissingScope("staff_perspective")

        val httpFallback = diag.guard("surveys", "fallback") {
            throw apiException(403, """{"error":"forbidden_secret_body"}""")
        }
        val jsonFallback = diag.guard("messages", "fallback") {
            throw JSONException("secret malformed token")
        }

        assertEquals("fallback", httpFallback)
        assertEquals("fallback", jsonFallback)

        val result = diag.attachTo(JSONObject().put("items", JSONArray()))
        val meta = result.getJSONObject("_meta")
        assertEquals(listOf("staff_perspective"), (0 until meta.getJSONArray("missingScopes").length()).map {
            meta.getJSONArray("missingScopes").getString(it)
        })
        assertEquals(1, meta.getInt("loadedSources"))
        assertEquals(3, meta.getInt("totalSources"))

        val partials = meta.getJSONArray("partialErrors")
        assertEquals(2, partials.length())
        assertEquals("surveys", partials.getJSONObject(0).getString("source"))
        assertEquals("http", partials.getJSONObject(0).getString("kind"))
        assertEquals(403, partials.getJSONObject(0).getInt("status"))
        assertEquals("messages", partials.getJSONObject(1).getString("source"))
        assertEquals("format", partials.getJSONObject(1).getString("kind"))
        assertFalse(meta.toString().contains("forbidden_secret_body"))
        assertFalse(meta.toString().contains("malformed token"))
    }

    @Test
    fun diagnosticsRethrowsFatalNetworkAuthAndRetryableFailures() {
        val diagIo = ServiceDiagnostics()
        assertThrows(IOException::class.java) {
            diagIo.guard("s1", "fallback") { throw IOException("network down") }
        }

        val diag401 = ServiceDiagnostics()
        assertThrows(UsosClient.ApiException::class.java) {
            diag401.guard("s2", "fallback") { throw apiException(401, """{"error":"token_expired"}""") }
        }

        val diag429 = ServiceDiagnostics()
        assertThrows(UsosClient.ApiException::class.java) {
            diag429.guard("s3", "fallback") { throw apiException(429) }
        }

        val diag503 = ServiceDiagnostics()
        assertThrows(UsosClient.ApiException::class.java) {
            diag503.guard("s4", "fallback") { throw apiException(503) }
        }
    }

    @Test
    fun diagnosticsThrowsFirstFailureWhenAllAttemptedSourcesFail() {
        val diag = ServiceDiagnostics()
        diag.guard("a", emptyList<String>()) { throw apiException(404) }
        diag.guard("b", emptyList<String>()) { throw JSONException("bad json") }
        assertThrows(UsosClient.ApiException::class.java) {
            diag.attachTo(JSONObject())
        }
    }

    @Test
    fun syncStateSummaryDistinguishesAllHealthLevels() {
        val now = 1_700_000_000_000L
        assertEquals(ApiStatusSummary.Level.IDLE, ApiStatusSummary.fromSyncState(null, now).level)
        assertEquals(ApiStatusSummary.Level.FRESH, ApiStatusSummary.fromSyncState(JSONObject().put("successAt", now - 1000L), now).level)
        assertEquals(ApiStatusSummary.Level.ERROR, ApiStatusSummary.fromSyncState(JSONObject().put("error", "offline"), now).level)
        assertEquals(
            ApiStatusSummary.Level.CACHED_ERROR,
            ApiStatusSummary.fromSyncState(JSONObject().put("error", "offline").put("snapshot", JSONObject()), now).level
        )
        assertEquals(
            ApiStatusSummary.Level.COOLDOWN,
            ApiStatusSummary.fromSyncState(JSONObject().put("retryAt", now + 60_000L).put("error", "429"), now).level
        )
        assertEquals(
            ApiStatusSummary.Level.AUTH_EXPIRED,
            ApiStatusSummary.fromSyncState(JSONObject().put("authorizationError", true).put("retryAt", now + 60_000L), now).level
        )
    }

    @Test
    fun serviceEntrySummaryCapturesPartialScopesCachedAndFormatters() {
        val now = 1_700_000_000_000L
        assertEquals(ApiStatusSummary.Level.IDLE, ApiStatusSummary.fromServiceEntry(null, "", null, now).level)
        assertEquals(
            ApiStatusSummary.Level.SCOPE_MISSING,
            ApiStatusSummary.fromServiceEntry(null, "grades|payments", "crstests", now).level
        )

        val partialEntry = JSONObject()
            .put("fetchedAt", now - 5_000L)
            .put(
                "data",
                JSONObject().put(
                    "_meta",
                    JSONObject()
                        .put("missingScopes", JSONArray(listOf("events")))
                        .put("partialErrors", JSONArray().put(JSONObject().put("source", "surveys")))
                        .put("loadedSources", 2)
                        .put("totalSources", 3)
                )
            )
        val partialSummary = ApiStatusSummary.fromServiceEntry(partialEntry, "grades|surveys", null, now)
        assertEquals(ApiStatusSummary.Level.PARTIAL, partialSummary.level)
        assertEquals(1, partialSummary.partialFailedCount)
        assertEquals(listOf("events"), partialSummary.missingScopes)
        assertEquals(2, partialSummary.loadedSources)
        assertEquals(3, partialSummary.totalSources)

        assertEquals(
            ApiStatusSummary.Level.CACHED_ERROR,
            ApiStatusSummary.fromServiceEntry(
                JSONObject().put("fetchedAt", now - 5_000L).put("error", "timeout").put("data", JSONObject()),
                nowMillis = now
            ).level
        )

        assertEquals("512 B", ApiStatusSummary.formatByteSize(512))
        assertEquals("2.0 KB", ApiStatusSummary.formatByteSize(2048))
        assertEquals("1.5 MB", ApiStatusSummary.formatByteSize(1572864))
        assertEquals("—", ApiStatusSummary.formatCompactTime(0L, now, Locale.US))
        assertFalse(ApiStatusSummary.formatCompactTime(now - 3_600_000L, now, Locale.US).contains("—"))
    }
}
