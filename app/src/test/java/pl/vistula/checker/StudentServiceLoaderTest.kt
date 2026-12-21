package pl.vistula.checker

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class StudentServiceLoaderTest {
    @Test fun failedConcurrentRequestRetainsTheNewestSuccessfulPaymentData() {
        val saved = entry("settled", 10).put("fetchedAt", 25)
        val state = account().put("studentServices", JSONObject().put("payments", saved))
        val failed = entry("unpaid", 20).put("fetchedAt", 5).put("error", "Offline")
        StudentServiceLoader.applyUpdates(state, account(), JSONObject().put("payments", failed))
        val result = state.getJSONObject("studentServices").getJSONObject("payments")
        assertEquals("settled", result.getString("data"))
        assertEquals(25L, result.getLong("fetchedAt"))
        assertEquals("Offline", result.getString("error"))
    }

    @Test fun lateNewsResponseCannotReplaceTheNewCampusFeed() {
        val state = account().put("campusOverride", "G0000")
            .put("studentServices", JSONObject().put("news", entry("Gdansk", 10)))
        StudentServiceLoader.applyUpdates(state, account().put("campusOverride", "0000"),
            JSONObject().put("news", entry("Warsaw", 30)))
        assertEquals("Gdansk", state.getJSONObject("studentServices").getJSONObject("news").getString("data"))
    }

    @Test
    fun failedRefreshKeepsPreviouslyFetchedDataAndTime() {
        val store = JSONObject().put(
            "cards",
            JSONObject().put("data", JSONArray().put("old")).put("fetchedAt", 123L).put("error", "")
        )
        StudentServiceLoader.fetch(store, "cards") { throw IOException("Offline") }
        assertEquals("old", store.getJSONObject("cards").getJSONArray("data").getString(0))
        assertEquals(123L, store.getJSONObject("cards").getLong("fetchedAt"))
        assertFalse(store.getJSONObject("cards").getString("error").isEmpty())
    }

    @Test
    fun successfulRefreshReplacesOnlySelectedServiceAndClearsError() {
        val store = JSONObject().put("cards", JSONObject().put("error", "Offline"))
            .put("documents", JSONObject().put("data", "untouched"))
        StudentServiceLoader.fetch(store, "cards") { JSONArray() }
        assertEquals("", store.getJSONObject("cards").getString("error"))
        assertTrue(store.getJSONObject("cards").getLong("fetchedAt") > 0)
        assertEquals("untouched", store.getJSONObject("documents").getString("data"))
    }

    @Test
    fun mergingCardsPreservesDocumentsFetchedByAnotherRequest() {
        val state = account().put(
            "studentServices",
            JSONObject().put("documents", entry("new documents", 20)).put("cards", entry("old cards", 1))
        )
        StudentServiceLoader.applyUpdates(state, account(), JSONObject().put("cards", entry("new cards", 10)))
        val services = state.getJSONObject("studentServices")
        assertEquals("new documents", services.getJSONObject("documents").getString("data"))
        assertEquals("new cards", services.getJSONObject("cards").getString("data"))
    }

    @Test
    fun unrelatedCachedErrorsDoNotDisableSyncAgain() {
        val state = account().put("enabled", true).put(
            "studentServices",
            JSONObject().put("mcard", entry("cached", 1).put("authorizationError", true).put("retryAt", Long.MAX_VALUE))
        )
        StudentServiceLoader.applyUpdates(state, account(), JSONObject().put("documents", entry("new", 10)))
        assertTrue(state.getBoolean("enabled"))
        assertFalse(state.optBoolean("authorizationError"))
        assertEquals(0L, state.optLong("retryAt"))
    }

    @Test
    fun lateOlderResponseCannotReplaceNewerServiceDataOrRestoreItsError() {
        val state = account().put("enabled", true).put("studentServices", JSONObject().put("cards", entry("fresh", 20)))
        val old = entry("stale", 10).put("authorizationError", true).put("retryAt", Long.MAX_VALUE)
        StudentServiceLoader.applyUpdates(state, account(), JSONObject().put("cards", old))
        assertEquals("fresh", state.getJSONObject("studentServices").getJSONObject("cards").getString("data"))
        assertTrue(state.getBoolean("enabled"))
        assertFalse(state.optBoolean("authorizationError"))
    }

    @Test
    fun credentialChangesRejectCachedResultsBeforeMutatingState() {
        for (key in arrayOf("token", "tokenSecret", "key", "secret", "accountSession")) {
            val state = account().put(key, "changed")
            val before = state.toString()
            try {
                StudentServiceLoader.applyUpdates(state, account(), JSONObject().put("cards", entry("private", 1)))
                fail()
            } catch (expected: IllegalStateException) {
            }
            assertEquals(before, state.toString())
        }
    }

    @Test
    fun retryableErrorsStopFurtherCallsEvenWithoutRetryAfter() {
        for (status in intArrayOf(401, 429, 503)) {
            val store = JSONObject()
            val proceed = StudentServiceLoader.fetch(store, "cards") { throw UsosClient.ApiException(status, "api_error") }
            assertFalse("Must stop after HTTP $status", proceed)
            if (status == 401) assertEquals(0L, store.getJSONObject("cards").getLong("retryAt"))
            else assertTrue(store.getJSONObject("cards").getLong("retryAt") > System.currentTimeMillis())
        }
        assertFalse(StudentServiceLoader.fetch(JSONObject(), "cards") { throw SocketTimeoutException() })
        assertTrue(StudentServiceLoader.fetch(JSONObject(), "cards") { throw UsosClient.ApiException(403, "api_error") })
    }

    @Test
    fun freshTransportFailureDoesNotReuseAuthorizationFlagsFromAnOlderAttempt() {
        val store = JSONObject().put("cards", entry("cached", 1).put("authorizationError", true).put("retryAt", Long.MAX_VALUE))
        StudentServiceLoader.fetch(store, "cards") { throw IOException() }
        val result = store.getJSONObject("cards")
        assertEquals("cached", result.getString("data"))
        assertFalse(result.getBoolean("authorizationError"))
        assertEquals(0L, result.getLong("retryAt"))
    }

    @Test
    fun separatedSectionsMapToExactRequiredOrOptionalScopes() {
        assertEquals("mailclient", StudentServiceLoader.requiredScope("usosmail"))
        assertFalse(StudentServiceLoader.isScopeOptional("usosmail"))
        assertEquals("surveys_filling", StudentServiceLoader.requiredScope("surveys"))
        assertFalse(StudentServiceLoader.isScopeOptional("surveys"))
        assertEquals("placement_tests", StudentServiceLoader.requiredScope("placementTests"))
        assertFalse(StudentServiceLoader.isScopeOptional("placementTests"))
        assertEquals("slips", StudentServiceLoader.requiredScope("slips"))
        assertFalse(StudentServiceLoader.isScopeOptional("slips"))
        assertEquals("studies", StudentServiceLoader.requiredScope("programmes"))
        assertFalse(StudentServiceLoader.isScopeOptional("programmes"))
        assertEquals("surveys_reports", StudentServiceLoader.requiredScope("lecturerSurveys"))
        assertFalse(StudentServiceLoader.isScopeOptional("lecturerSurveys"))
        assertEquals("staff_perspective", StudentServiceLoader.requiredScope("lecturerTheses"))
        assertFalse(StudentServiceLoader.isScopeOptional("lecturerTheses"))
        for (optional in listOf("statements", "academicCalendar", "campusDirectory", "guideAndDorms", "mobility", "theses")) {
            assertTrue("$optional should be scope-optional", StudentServiceLoader.isScopeOptional(optional))
        }
    }

    @Test
    fun reauthorizePreservesExistingTokenOnFailureAndSwapsOnSuccess() {
        val vault = object : VaultStore {
            override val storePath: String = "memory://reauth-test"
            var data = JSONObject()
                .put("token", "old-tok")
                .put("tokenSecret", "old-sec")
                .put("key", "ck")
                .put("secret", "cs")
                .put("scopes", "grades|studies|offline_access")
                .put("tasks", JSONArray().put(JSONObject().put("id", "t1").put("title", "Keep me")))
            override fun read(): JSONObject = JSONObject(data.toString())
            override fun write(state: JSONObject) { data = JSONObject(state.toString()) }
            override fun clear() { data = JSONObject() }
            override fun stamp(): Long = 1L
        }
        val failingRepo = SharedRepository(vault, clients = {
            UsosClient(it, {}, { throw IOException("offline") }).withRetryPause {}
        })
        try {
            failingRepo.reauthorize("ck", "cs", "grades|studies|mailclient|offline_access")
            fail("Expected failure when USOS is unreachable")
        } catch (_: Exception) {
        }
        val afterFailure = vault.read()
        assertEquals("old-tok", afterFailure.getString("token"))
        assertEquals("grades|studies|offline_access", afterFailure.getString("scopes"))

        val okRepo = SharedRepository(vault, clients = {
            UsosClient(it, {}, { _ ->
                object : java.net.HttpURLConnection(java.net.URL(UsosClient.BASE)) {
                    override fun connect() {}
                    override fun disconnect() {}
                    override fun usingProxy() = false
                    override fun getResponseCode() = 200
                    override fun getInputStream() = "oauth_token=new-req&oauth_token_secret=new-rsec&oauth_callback_confirmed=true".byteInputStream()
                }
            }).withRetryPause {}
        })
        okRepo.reauthorize("ck", "cs", "grades|studies|mailclient|offline_access")
        val afterSuccess = vault.read()
        assertEquals("", afterSuccess.optString("token"))
        assertEquals("new-req", afterSuccess.getString("requestToken"))
        assertEquals("grades|studies|mailclient|offline_access", afterSuccess.getString("scopes"))
        assertEquals(1, afterSuccess.getJSONArray("tasks").length())
    }

    private fun account(): JSONObject =
        JSONObject().put("token", "test-token").put("tokenSecret", "test-token-secret")
            .put("key", "test-key").put("secret", "test-secret")

    private fun entry(data: String, attemptAt: Long): JSONObject =
        JSONObject().put("data", data).put("attemptAt", attemptAt)
}
