package pl.vistula.checker

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import pl.vistula.checker.core.OAuth
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

class UsosClientTest {
    @Test
    fun lecturerOnlySyncUsesCombinedTimetableWithoutStudentModules() {
        val calls = AtomicInteger()
        val state = credentials().put("staffStatus", 2).put("studentStatusCode", 0).put("scopes", "offline_access")
        val client = UsosClient(state, {}) { address ->
            assertTrue(address, address.contains("/tt/staff?"))
            calls.incrementAndGet()
            Connection().apply { body = "[]" }
        }
        val snapshot = client.snapshot()
        assertEquals(16, calls.get())
        assertTrue(snapshot.courses.isEmpty())
        assertNull(snapshot.payments)
    }

    @Test
    fun studentLecturerKeepsStudentDataAndUsesCombinedTimetable() {
        val state = credentials().put("staffStatus", 2).put("studentStatusCode", 2)
        val pages = AtomicInteger()
        val client = UsosClient(state, {}) { address ->
            assertFalse(address.contains("/tt/student?"))
            if (address.contains("/tt/user?")) {
                pages.incrementAndGet()
                Connection().apply { body = "[]" }
            } else snapshotConnection(address)
        }
        assertNotNull(client.snapshot().payments)
        assertEquals(16, pages.get())
    }

    @Test
    fun basicConsentSkipsPaymentRequestsAndStillLoadsGradesAndPlan() {
        for (scopes in listOf("grades|studies|offline_access", " grades | studies | other_payments | offline_access ")) {
            val planPages = AtomicInteger()
            val gradeRequests = AtomicInteger()
            val client = UsosClient(credentials().put("scopes", scopes), {}) { address ->
                assertFalse("No payment consent", address.contains("services/payments/"))
                if (address.contains("grades/terms2")) gradeRequests.incrementAndGet()
                if (address.contains("tt/student")) planPages.incrementAndGet()
                snapshotConnection(address)
            }
            val snapshot = client.snapshot()
            assertTrue(snapshot.payments!!.scopeMissing)
            assertTrue(snapshot.payments!!.statusNotice.contains("payments"))
            assertEquals(1, gradeRequests.get())
            assertEquals(16, planPages.get())
        }
    }

    @Test
    fun snapshotStoresAllUiLanguagesWithoutExtraRequests() {
        val calls = AtomicInteger()
        val client = UsosClient(credentials().put("scopes", "grades|studies"), {}) { address ->
            calls.incrementAndGet()
            val result = snapshotConnection(address)
            if (address.contains("services/courses/user?")) {
                result.body = "{\"course_editions\":{\"2026Z\":[{\"course_id\":\"C\",\"course_name\":{\"pl\":\"Analiza\",\"en\":\"Analysis\",\"uk\":\"Аналіз\"}}]}}"
            }
            result
        }
        val snapshot = client.snapshot()
        assertEquals("Analiza", snapshot.courses[0].title)
        assertEquals("Analysis", snapshot.forLanguage("en").courses[0].title)
        assertEquals("Аналіз", snapshot.forLanguage("uk").courses[0].title)
        assertTrue("One download per endpoint/page", calls.get() < 25)
        val view = Repository.localizedView(JSONObject().put("snapshot", snapshot.json()), "en")
        assertEquals("Analysis", view.getJSONObject("snapshot").getJSONArray("courses").getJSONObject(0).getString("title"))
        assertEquals("Analiza", snapshot.courses[0].title)
    }

    @Test fun thesisUsesAuthenticatedUserAndDocumentedResponseShape() {
        val client = UsosClient(credentials().put("scopes", "grades|studies"), {}) { address ->
            when {
                address.contains("services/users/user?") -> Connection().apply { body = """{"id":"42"}""" }
                address.contains("services/theses/user?") -> Connection().apply {
                    assertTrue(address.contains("user_id=42"))
                    assertTrue(address.contains("authored_theses"))
                    body = """{"authored_theses":[{"title":"Tytuł główny","titles":{"pl":"Praca","en":"Thesis"},"supervisors":[{"first_name":"Anna","last_name":"Nowak"}]}]}"""
                }
                else -> snapshotConnection(address)
            }
        }
        val snapshot = client.snapshot()
        assertEquals("Praca", snapshot.thesis!!.title)
        assertEquals("Anna Nowak", snapshot.thesis!!.supervisors)
        assertEquals("Thesis", snapshot.forLanguage("en").thesis!!.title)
    }

    @Test
    fun missingCoreConsentAbortsBeforeNetworkRequests() {
        for (scopes in listOf("", "studies|payments", "grades|payments")) {
            val client = UsosClient(credentials().put("scopes", scopes), {}) {
                throw AssertionError("Must preserve snapshot until core consent is available")
            }
            try {
                client.snapshot()
                fail()
            } catch (failure: UsosClient.SyncException) {
                assertTrue(Repository.cause(failure) is IllegalStateException)
                assertTrue(Repository.message(failure).contains("zgody"))
            }
        }
    }

    @Test
    fun paymentConsentRejectedByServerSkipsRemainingPaymentRequests() {
        val deniedRequests = intArrayOf(0)
        val client = UsosClient(credentials(), {}) { address ->
            assertFalse(address.contains("payments/user_payments"))
            val connection = snapshotConnection(address)
            if (address.contains("payments/user_accounts")) {
                deniedRequests[0]++
                connection.status = 403
            }
            connection
        }
        assertTrue(client.snapshot().payments!!.scopeMissing)
        assertEquals(1, deniedRequests[0])
    }

    @Test
    fun profileFieldsFollowConsentAndMailIsNotEmailConsent() {
        val basic = UsosClient.profileFields(credentials().put("scopes", "grades|studies|mail|offline_access"))
        assertTrue(basic.contains("student_number"))
        assertFalse(basic.contains("email"))
        assertFalse(basic.contains("photo_urls"))
        val extended = UsosClient.profileFields(credentials().put("scopes", " studies | email | photo "))
        assertTrue(extended.contains("|email"))
        assertTrue(extended.contains("|photo_urls[200x200]"))
        val unknown = UsosClient.profileFields(JSONObject())
        assertFalse(unknown.contains("student_programmes"))
        assertFalse(unknown.contains("email"))
    }

    @Test fun courseTestsFetchOnlyVisibleNodesWithDocumentedSelectors() {
        val details = ArrayList<String>()
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply {
                    val decoded = java.net.URLDecoder.decode(address, "UTF-8")
                    assertTrue(decoded.contains("results_visible_to_students"))
                    assertFalse(decoded.contains("subnodes_deep[id|parent_id|name|type|results_visible_to_students|task_node_details"))
                    body = """[{"course_edition":{"course":{"id":"C"},"term":{"id":"T"}},"root":{"id":"r","type":"root","results_visible_to_students":true,"subnodes":[{"id":"injected","task_node_details":{"students_points":{"points":99}}}],"subnodes_deep":[{"id":"f","parent_id":"r","type":"folder","results_visible_to_students":false,"rules_visible_to_students":true},{"id":"hidden","parent_id":"f","type":"task","results_visible_to_students":true},{"id":"shown","parent_id":"r","type":"task","results_visible_to_students":true,"name":{"en":"Quiz"}}]}}]"""
                }
                address.contains("crstests/node2") -> Connection().apply {
                    details.add(address)
                    assertTrue(address.contains("node_id=shown"))
                    body = """{"id":"shown","parent_id":"r","type":"task","results_visible_to_students":true,"task_node_details":{"points_max":10,"students_points":{"points":7}},"grade_node_details":{"students_grade":{"grade_value":{"symbol":"5"}}}}"""
                }
                else -> snapshotConnection(address)
            }
        }
        val snapshot = client.snapshot()
        assertEquals(1, details.size)
        assertEquals(7.0, snapshot.tests.single().points, 0.0)
        assertEquals("", snapshot.tests.single().grade)
        assertEquals("Quiz", snapshot.forLanguage("en").tests.single().testName)
    }

    @Test fun incompleteCourseTestAncestryIsReportedWithoutFetchingDetails() {
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply {
                    body = """[{"root":{"id":"r","visible_for_students":true,"subnodes_deep":[{"id":"x","parent_id":"missing","type":"task","visible_for_students":true}]}}]"""
                }
                address.contains("crstests/node2") -> throw AssertionError("Untrusted ancestry must not be fetched")
                else -> snapshotConnection(address)
            }
        }
        val snapshot = client.snapshot()
        assertTrue(snapshot.tests.isEmpty())
        assertTrue(snapshot.serviceErrors.containsKey("crstests"))
    }

    @Test fun malformedCourseTestDetailsAreNotPresentedAsAnEmptySuccess() {
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply {
                    body = """[{"root":{"id":"r","visible_for_students":true,"subnodes_deep":[{"id":"x","parent_id":"r","type":"task","visible_for_students":true}]}}]"""
                }
                address.contains("crstests/node2") -> Connection().apply {
                    body = """{"id":"x","parent_id":"r","type":"task","visible_for_students":true,"task_node_details":null}"""
                }
                else -> snapshotConnection(address)
            }
        }
        val snapshot = client.snapshot()
        assertTrue(snapshot.tests.isEmpty())
        assertTrue(snapshot.serviceErrors.containsKey("crstests"))
    }

    @Test fun courseTestDetailRequestsAreCapped() {
        val children = org.json.JSONArray()
        repeat(51) { children.put(JSONObject().put("id", "n$it").put("parent_id", "r").put("type", "task").put("visible_for_students", true)) }
        val data = org.json.JSONArray().put(JSONObject().put("root", JSONObject().put("id", "r").put("visible_for_students", true).put("subnodes_deep", children)))
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply { body = data.toString() }
                address.contains("crstests/node2") -> throw AssertionError("Limit must be checked before detail requests")
                else -> snapshotConnection(address)
            }
        }
        assertTrue(client.snapshot().serviceErrors.containsKey("crstests"))
    }

    @Test fun courseTestDetailTimeoutDoesNotDiscardCoreSnapshot() {
        var gradesLoaded = false
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply {
                    body = """[{"root":{"id":"r","visible_for_students":true,"subnodes_deep":[{"id":"x","parent_id":"r","type":"task","visible_for_students":true}]}}]"""
                }
                address.contains("crstests/node2") -> throw SocketTimeoutException("fixture timeout")
                else -> {
                    if (address.contains("grades/terms2")) gradesLoaded = true
                    snapshotConnection(address)
                }
            }
        }
        val snapshot = client.snapshot()
        assertTrue(snapshot.serviceErrors.containsKey("crstests"))
        assertTrue(snapshot.tests.isEmpty())
        assertTrue(gradesLoaded)
    }

    @Test fun courseTestTaskCannotBeAnAncestorOfAnotherTask() {
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply {
                    body = """[{"root":{"id":"r","type":"root","visible_for_students":true,"subnodes_deep":[{"id":"a","parent_id":"r","type":"task","visible_for_students":true},{"id":"b","parent_id":"a","type":"task","visible_for_students":true}]}}]"""
                }
                address.contains("crstests/node2") -> throw AssertionError("Invalid hierarchy must be rejected before details")
                else -> snapshotConnection(address)
            }
        }
        assertTrue(client.snapshot().serviceErrors.containsKey("crstests"))
    }

    @Test fun unexpectedNestedCourseTestTreeIsReportedAsIncomplete() {
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply {
                    body = """[{"root":{"id":"r","visible_for_students":true,"subnodes_deep":[{"id":"folder","parent_id":"r","type":"folder","visible_for_students":true,"subnodes":[{"id":"lost"}]}]}}]"""
                }
                address.contains("crstests/node2") -> throw AssertionError("Unexpected tree must not be fetched")
                else -> snapshotConnection(address)
            }
        }
        assertTrue(client.snapshot().serviceErrors.containsKey("crstests"))
    }

    private class Connection : HttpURLConnection(URL(UsosClient.BASE)) {
        val sent = ByteArrayOutputStream()
        var status = 200
        var body = "{}"
        var mime = "Application/JSON; charset=utf-8"
        var disconnected = false

        override fun connect() {}
        override fun disconnect() {
            disconnected = true
        }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getContentType(): String = mime
        override fun getHeaderField(name: String?): String? =
            if (name == "Retry-After") "60" else null
        override fun getInputStream(): InputStream =
            ByteArrayInputStream(body.toByteArray(StandardCharsets.UTF_8))
        override fun getErrorStream(): InputStream = inputStream
        override fun getOutputStream(): OutputStream = sent
    }

    private fun credentials(): JSONObject =
        JSONObject().put("key", "test-key").put("secret", "test-secret")
            .put("token", "private-token").put("tokenSecret", "private-secret")
            .put("scopes", "grades|studies|payments|crstests|offline_access")

    private fun metadata(consumer: String, token: String): JSONObject =
        JSONObject().put("name", "services/apisrv/installation")
            .put("auth_options", JSONObject().put("consumer", consumer).put("token", token))

    @Test
    fun ignoredTokenIsNotSentAndMimeIsNormalized() {
        val connection = Connection()
        val url = arrayOf("")
        val client = UsosClient(credentials(), {}) { address ->
            url[0] = address
            connection
        }
        val response = client.explore(metadata("required", "ignored"), emptyMap(), "GET", null, null)
        assertTrue(url[0].contains("oauth_signature="))
        assertFalse(url[0].contains("oauth_token="))
        assertFalse(url[0].contains("private-token"))
        assertEquals("application/json", response.mime)
        assertFalse(response.binary())
        assertTrue(connection.disconnected)
    }

    @Test
    fun authenticatedResponsesCannotUseThePlatformCache() {
        val connection = Connection()
        val client = UsosClient(credentials(), {}) { connection }
        client.get("services/apisrv/installation", emptyMap())
        assertFalse(connection.useCaches)
        assertEquals("no-store", connection.getRequestProperty("Cache-Control"))
    }

    @Test
    fun formPostKeepsParametersInBodyAndSignsPost() {
        val connection = Connection()
        val url = arrayOf("")
        val client = UsosClient(credentials(), {}) { address ->
            url[0] = address
            connection
        }
        client.explore(metadata("required", "required"), mapOf("fields" to "name|id"), "POST", null, null)
        assertFalse(url[0].contains("?"))
        assertEquals("POST", connection.requestMethod)
        assertTrue(connection.sent.toString("UTF-8").contains("fields=name%7Cid"))
        assertTrue(connection.sent.toString("UTF-8").contains("oauth_token=private-token"))
        assertTrue(connection.disconnected)
    }

    @Test
    fun multipartCredentialsUseAuthorizationHeaderInsteadOfUrlOrBody() {
        val connection = Connection()
        val url = arrayOf("")
        val credentials = credentials().put("secret", "consumer&secret").put("tokenSecret", "token/secret")
        val client = UsosClient(credentials, {}) { address ->
            url[0] = address
            connection
        }
        client.requestData(
            "POST", "services/blobbox/put", mapOf("read_access" to "consumer"), true,
            "private-token", "token/secret", "test-file".toByteArray(StandardCharsets.UTF_8), "upload.txt"
        )
        assertEquals(UsosClient.BASE + "services/blobbox/put?read_access=consumer", url[0])
        val header = connection.getRequestProperty("Authorization")
        assertTrue(header.startsWith("OAuth "))
        assertTrue(header.contains("oauth_signature_method=\"PLAINTEXT\""))
        assertTrue(header.contains("oauth_token=\"private-token\""))
        val signature = OAuth.encode("consumer&secret") + "&" + OAuth.encode("token/secret")
        assertTrue(header.contains("oauth_signature=\"" + OAuth.encode(signature) + "\""))
        assertTrue(connection.sent.toString("UTF-8").contains("test-file"))
        assertFalse(connection.sent.toString("UTF-8").contains("oauth_"))
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(connection.disconnected)
    }

    @Test
    fun unsignedMultipartDoesNotAcquireAnAuthorizationHeader() {
        val connection = Connection()
        val client = UsosClient(credentials(), {}) { address ->
            assertEquals(UsosClient.BASE + "services/blobbox/put_unsigned", address)
            connection
        }
        client.requestData("POST", "services/blobbox/put_unsigned", emptyMap(), false, "", "", byteArrayOf(1), "upload.bin")
        assertNull(connection.getRequestProperty("Authorization"))
    }

    @Test
    fun formErrorsPreserveRetryInformationAndHideRawBody() {
        val connection = Connection()
        connection.status = 429
        connection.body = "oauth_problem=rate_limit&oauth_token=private-token"
        val client = UsosClient(credentials(), {}) { connection }
        val before = System.currentTimeMillis()
        try {
            client.get("services/apisrv/installation", emptyMap())
            fail("Expected API failure")
        } catch (failure: UsosClient.ApiException) {
            assertTrue(failure.retryable)
            assertFalse(failure.authorization)
            assertTrue(failure.retryAt >= before + 60000)
            assertFalse(failure.message.contains("private-token"))
        }
        assertTrue(connection.disconnected)
    }

    @Test
    fun rejectedLocalRequestsNeverOpenAConnection() {
        val client = UsosClient(credentials(), {}) { throw AssertionError("Network must not be used") }
        try {
            client.explore(metadata("required", "required"), mapOf("oauth_token" to "injected"), "GET", null, null)
            fail()
        } catch (expected: IllegalArgumentException) {
        }
        try {
            client.explore(metadata("required", "required"), emptyMap(), "POST", ByteArray(1), "file.bin")
            fail()
        } catch (expected: IllegalArgumentException) {
        }
        try {
            client.request("DELETE", "services/apisrv/installation", emptyMap(), false, "", "")
            fail()
        } catch (expected: IllegalArgumentException) {
        }
    }

    @Test
    fun completeSnapshotAcceptsEmptyGradeCollectionsAndLoadsEveryWeek() {
        val pages = AtomicInteger()
        val client = UsosClient(credentials().put("scopes", "grades|studies|payments"), {}) { address ->
            val connection = Connection()
            when {
                address.contains("courses/user_ects_points") -> connection.body = "{}"
                address.contains("courses/user") -> connection.body = "{\"course_editions\":{\"2026Z\":[{\"course_id\":\"FIN\",\"course_name\":{\"pl\":\"Finanse\"}}]}}"
                address.contains("grades/terms2") -> connection.body = "{\"2026Z\":{\"FIN\":{\"course_grades\":null,\"course_units_grades\":{}}}}"
                address.contains("tt/student") -> {
                    connection.body = "[]"
                    pages.incrementAndGet()
                }
                address.contains("services/users/user?") -> connection.body = "{\"id\":\"42\"}"
                address.contains("theses/user") -> connection.body = "{\"authored_theses\":[]}"
                address.contains("terms/terms") || address.contains("payments/") || address.contains("news/search") -> connection.body = "[]"
                address.contains("crstests/participant2") -> connection.body = "[{\"course_edition\": {\"course\": {\"id\": \"FIN\", \"name\": {\"pl\": \"Finanse\"}}, \"term\": {\"id\": \"2026Z\"}}, \"root\": {\"id\": \"root\", \"type\": \"root\", \"subnodes_deep\": [{\"id\": \"t1\", \"name\": {\"pl\": \"Kolokwium 1\"}, \"type\": \"task\", \"task_node_details\": {\"points_max\": 20, \"students_points\": {\"points\": 18, \"last_changed\": \"2026-10-10\"}}}]}}]"
                else -> throw AssertionError("Unexpected request: $address")
            }
            connection
        }
        val snapshot = client.snapshot()
        assertTrue(snapshot.records.isEmpty())
        assertEquals(1, snapshot.courses.size)
        assertEquals("Finanse", snapshot.courses[0].title)
        assertEquals("2026Z", snapshot.courses[0].term)
        assertEquals(16, pages.get())
    }

    @Test
    fun completeSnapshotParsesEctsAndAttachesToGradeRecord() {
        val client = UsosClient(credentials().put("scopes", "grades|studies|payments"), {}) { address ->
            val connection = Connection()
            when {
                address.contains("courses/user_ects_points") -> connection.body = "{\"2026Z\":{\"FIN\":\"5.0\"}}"
                address.contains("courses/user") -> connection.body = "{\"course_editions\":{\"2026Z\":[{\"course_id\":\"FIN\",\"course_name\":{\"pl\":\"Finanse\"}}]}}"
                address.contains("grades/terms2") -> connection.body = "{\"2026Z\":{\"FIN\":{\"course_grades\":[{\"1\":{\"exam_id\":10,\"exam_session_number\":1,\"value_symbol\":\"4.5\",\"date_modified\":\"2026-10-14 12:00:00\",\"comment\":null}}],\"course_units_grades\":{}}}}"
                address.contains("tt/student") -> connection.body = "[]"
                address.contains("services/users/user?") -> connection.body = "{\"id\":\"42\"}"
                address.contains("theses/user") -> connection.body = "{\"authored_theses\":[]}"
                address.contains("terms/terms") || address.contains("payments/") || address.contains("news/search") -> connection.body = "[]"
                address.contains("crstests/participant2") -> connection.body = "[{\"course_edition\": {\"course\": {\"id\": \"FIN\", \"name\": {\"pl\": \"Finanse\"}}, \"term\": {\"id\": \"2026Z\"}}, \"root\": {\"id\": \"root\", \"type\": \"root\", \"subnodes_deep\": [{\"id\": \"t1\", \"name\": {\"pl\": \"Kolokwium 1\"}, \"type\": \"task\", \"task_node_details\": {\"points_max\": 20, \"students_points\": {\"points\": 18, \"last_changed\": \"2026-10-10\"}}}]}}]"
                else -> throw AssertionError("Unexpected request: $address")
            }
            connection
        }
        val snapshot = client.snapshot()
        assertEquals(1, snapshot.records.size)
        val grade = snapshot.records["grade:10:1"]
        assertNotNull(grade)
        assertEquals(5.0, grade!!.ects, 0.0001)
    }

    @Test
    fun completeSnapshotLoadsTermsPaymentsThesesAndTests() {
        val client = UsosClient(credentials(), {}) { address ->
            val connection = Connection()
            when {
                address.contains("courses/user_ects_points") -> connection.body = "{}"
                address.contains("courses/user") -> connection.body = "{\"course_editions\":{\"2026Z\":[{\"course_id\":\"FIN\",\"course_name\":{\"pl\":\"Finanse\"}}]}}"
                address.contains("terms/terms") -> connection.body = "{\"2026Z\":{\"name\":{\"pl\":\"Semestr zimowy\"},\"start_date\":\"2026-10-01\",\"end_date\":\"2027-02-15\"}}"
                address.contains("payments/user_accounts") -> connection.body = "[{\"account_number\":\"PL999\",\"name\":\"Subkonto czesnego\",\"currency\":\"PLN\"}]"
                address.contains("payments/user_payments") -> connection.body = "[{\"id\":\"p1\",\"total_amount\":850.0,\"currency\":\"PLN\",\"description\":{\"pl\":\"Czesne\"},\"state\":\"unsettled\",\"payment_deadline\":\"2026-10-31\"}]"
                address.contains("services/users/user?") -> connection.body = "{\"id\":\"42\"}"
                address.contains("theses/user") -> connection.body = "{\"authored_theses\":[{\"title\":\"System wykrywania anomalii\"}]}"
                address.contains("crstests/participant2") -> connection.body = "[{\"course_edition\":{\"course\":{\"id\":\"FIN\",\"name\":{\"pl\":\"Finanse\"}},\"term\":{\"id\":\"2026Z\"}},\"root\":{\"id\":\"root\",\"type\":\"root\",\"visible_for_students\":true,\"subnodes_deep\":[{\"id\":\"t1\",\"parent_id\":\"root\",\"name\":{\"pl\":\"Kolokwium 1\"},\"type\":\"task\",\"visible_for_students\":true}]}}]"
                address.contains("crstests/node2") -> connection.body = "{\"id\":\"t1\",\"parent_id\":\"root\",\"type\":\"task\",\"visible_for_students\":true,\"task_node_details\":{\"points_max\":20,\"students_points\":{\"points\":18,\"last_changed\":\"2026-10-10\"}}}"
                address.contains("news/search") -> connection.body = "{\"items\":[{\"article\":{\"id\":\"n1\",\"title\":{\"pl\":\"Inauguracja roku\"},\"publication_date\":\"2026-10-01\"}}]}"
                address.contains("grades/terms2") -> connection.body = "{\"2026Z\":{\"FIN\":{\"course_grades\":[],\"course_units_grades\":{}}}}"
                address.contains("tt/student") -> connection.body = "[]"
                else -> throw AssertionError("Unexpected request: $address")
            }
            connection
        }
        val snapshot = client.snapshot()
        assertEquals(1, snapshot.terms.size)
        assertEquals("Semestr zimowy", snapshot.terms["2026Z"]!!.name)
        assertNotNull(snapshot.payments)
        assertEquals("PL999", snapshot.payments!!.accounts[0].bankAccountNumber)
        assertNotNull(snapshot.thesis)
        assertEquals("System wykrywania anomalii", snapshot.thesis!!.title)
        assertEquals(1, snapshot.tests.size)
        assertEquals("Kolokwium 1", snapshot.tests[0].testName)
        assertEquals("2026Z", snapshot.tests[0].term)
        assertEquals(18.0, snapshot.tests[0].points, 0.001)
        assertEquals(1, snapshot.news.size)
        assertEquals("Inauguracja roku", snapshot.news[0].title)
    }

    @Test
    fun malformedGradesReportTheirStageWithoutExposingResponseBodies() {
        val client = UsosClient(credentials(), {}) { address ->
            val connection = Connection()
            connection.body = when {
                address.contains("courses/user_ects_points") -> "{}"
                address.contains("courses/user") -> "{\"course_editions\":{\"2026Z\":[]}}"
                else -> "private-response"
            }
            connection
        }
        try {
            client.snapshot()
            fail("Expected invalid grades")
        } catch (failure: UsosClient.SyncException) {
            assertTrue(Repository.message(failure).contains("grades/terms2"))
            assertFalse(Repository.message(failure).contains("private-response"))
            assertTrue(Repository.cause(failure) is JSONException)
        }
    }

    @Test
    fun wrappedAuthorizationErrorsRetainTheirClassification() {
        val connection = Connection()
        connection.status = 401
        connection.body = "oauth_problem=token_expired"
        val client = UsosClient(credentials(), {}) { connection }.withParallelism(1)
        try {
            client.snapshot()
            fail("Expected expired session")
        } catch (failure: UsosClient.SyncException) {
            val cause = Repository.cause(failure) as UsosClient.ApiException
            assertTrue(cause.authorization)
            assertFalse(cause.retryable)
            assertTrue(Repository.message(failure).contains("services/courses/user"))
        }
    }

    @Test
    fun paymentScopeMissingIsCapturedGracefullyInSnapshot() {
        val client = UsosClient(credentials().put("scopes", "grades|studies|payments"), {}) { address ->
            val connection = Connection()
            when {
                address.contains("courses/user_ects_points") -> connection.body = "{}"
                address.contains("courses/user") -> connection.body = "{\"course_editions\":{\"2026Z\":[{\"course_id\":\"FIN\",\"course_name\":{\"pl\":\"Finanse\"}}]}}"
                address.contains("terms/terms") -> connection.body = "{\"2026Z\":{\"name\":{\"pl\":\"Semestr zimowy\"},\"start_date\":\"2026-10-01\",\"end_date\":\"2027-02-15\"}}"
                address.contains("payments/") -> {
                    connection.status = 403
                    connection.body = "{\"message\":\"User has not granted access to scope 'payments'\"}"
                }
                address.contains("theses/user") || address.contains("news/search") -> connection.body = "[]"
                address.contains("crstests/participant2") -> connection.body = "[{\"course_edition\": {\"course\": {\"id\": \"FIN\", \"name\": {\"pl\": \"Finanse\"}}, \"term\": {\"id\": \"2026Z\"}}, \"root\": {\"id\": \"root\", \"type\": \"root\", \"subnodes_deep\": [{\"id\": \"t1\", \"name\": {\"pl\": \"Kolokwium 1\"}, \"type\": \"task\", \"task_node_details\": {\"points_max\": 20, \"students_points\": {\"points\": 18, \"last_changed\": \"2026-10-10\"}}}]}}]"
                address.contains("grades/terms2") -> connection.body = "{\"2026Z\":{\"FIN\":{\"course_grades\":[],\"course_units_grades\":{}}}}"
                address.contains("tt/student") -> connection.body = "[]"
            }
            connection
        }
        val snapshot = client.snapshot()
        assertNotNull(snapshot.payments)
        assertTrue(snapshot.payments!!.scopeMissing)
        assertTrue(snapshot.payments!!.statusNotice.contains("payments"))
    }

    @Test
    fun beginSanitizesDirtyScopesWithoutEmptyTokens() {
        val captured = arrayOf("")
        val client = UsosClient(credentials(), {}) { address ->
            captured[0] = address
            val c = Connection()
            c.body = "oauth_token=tok1&oauth_token_secret=sec1&oauth_callback_confirmed=true"
            c
        }
        val res = client.begin(" grades | | studies||offline_access| ")
        assertEquals("tok1", res["oauth_token"])
        assertTrue(captured[0].contains("scopes=grades%7Cstudies%7Coffline_access"))
        assertFalse(captured[0].contains("%7C%7C"))
    }

    @Test
    fun beginSendsTheAppCallbackAndDefaultsToOutOfBand() {
        val captured = ArrayList<String>()
        val client = UsosClient(credentials(), {}) { address ->
            captured.add(address)
            val c = Connection()
            c.body = "oauth_token=tok1&oauth_token_secret=sec1&oauth_callback_confirmed=true"
            c
        }
        client.begin("grades", "usoschecker://oauth")
        client.begin("grades")
        assertTrue(captured[0].contains("oauth_callback=usoschecker%3A%2F%2Foauth"))
        assertTrue(captured[1].contains("oauth_callback=oob"))
    }

    @Test
    fun paymentHttpFailuresAbortSnapshotWithTheirRetryAndAuthClassification() {
        for (endpoint in listOf("payments/user_accounts", "payments/user_payments")) {
            for (status in intArrayOf(401, 429, 503)) {
                val client = paymentFailureClient(
                    endpoint,
                    status,
                    if (status == 401) "oauth_problem=token_expired" else "oauth_problem=api_error",
                    false
                )
                try {
                    client.snapshot()
                    fail("Failed payment request must not produce an empty snapshot")
                } catch (failure: UsosClient.SyncException) {
                    val cause = Repository.cause(failure) as UsosClient.ApiException
                    assertEquals(status, cause.status)
                    assertTrue(failure.stage.contains(endpoint))
                    assertEquals(status == 401, cause.authorization)
                    assertEquals(status != 401, cause.retryable)
                }
            }
        }
    }

    @Test
    fun paymentTransportAndMalformedResponseFailuresAbortSnapshot() {
        for (endpoint in listOf("payments/user_accounts", "payments/user_payments")) {
            try {
                paymentFailureClient(endpoint, 200, "", true).snapshot()
                fail()
            } catch (failure: UsosClient.SyncException) {
                assertTrue(Repository.cause(failure) is SocketTimeoutException)
                assertTrue(failure.stage.contains(endpoint))
            }
            try {
                paymentFailureClient(endpoint, 200, "{", false).snapshot()
                fail()
            } catch (failure: UsosClient.SyncException) {
                assertTrue(Repository.cause(failure) is JSONException)
            }
        }
    }

    private fun paymentFailureClient(endpoint: String, status: Int, body: String, timeout: Boolean): UsosClient =
        UsosClient(credentials(), {}) { address ->
            val connection = Connection()
            if (address.contains(endpoint)) {
                if (timeout) throw SocketTimeoutException("Simulated payment timeout")
                connection.status = status
                connection.body = body
            } else if (address.contains("courses/user_ects_points")) {
                connection.body = "{}"
            } else if (address.contains("courses/user")) {
                connection.body = "{\"course_editions\":{}}"
            } else {
                connection.body = "[]"
            }
            connection
        }

    @Test
    fun optionalModulesHonorSessionExpiryAndCooldownsBeforeMakingMoreRequests() {
        for (endpoint in listOf("courses/user_ects_points", "terms/terms", "theses/user", "crstests/participant2", "news/search")) {
            for (status in intArrayOf(401, 429, 503)) {
                val failed = booleanArrayOf(false)
                val client = UsosClient(credentials(), {}) { address ->
                    assertFalse("Continued requests after optional-module failure", failed[0])
                    val connection = snapshotConnection(address)
                    if (address.contains(endpoint)) {
                        failed[0] = true
                        connection.status = status
                        connection.body = if (status == 401) "oauth_problem=token_expired" else "{}"
                    }
                    connection
                }.withParallelism(1) // strictly sequential: nothing at all may be requested after the failure
                try {
                    client.snapshot()
                    fail("Optional-module failures must preserve the previous snapshot")
                } catch (failure: UsosClient.SyncException) {
                    val cause = Repository.cause(failure) as UsosClient.ApiException
                    assertEquals(status, cause.status)
                    assertEquals("services/$endpoint", cause.endpoint)
                    assertEquals(status == 401, cause.authorization)
                    assertEquals(status != 401, cause.retryable)
                }
            }
        }
    }

    @Test
    fun unavailableOptionalModulesStillAllowCoreSnapshot() {
        val client = UsosClient(credentials(), {}) { address ->
            val connection = snapshotConnection(address)
            if (address.contains("courses/user_ects_points") || address.contains("terms/terms") ||
                address.contains("theses/user") || address.contains("crstests/participant2") || address.contains("news/search")
            ) {
                connection.status = 403
                connection.body = "{}"
            }
            connection
        }
        assertTrue(client.snapshot().records.isEmpty())
    }

    @Test fun gradeRefreshSkipsUnrelatedServicesAndKeepsTheTimetable() {
        val old = pl.vistula.checker.core.Snapshot("2026-10-01", "2026-10-31")
        old.add(pl.vistula.checker.core.Record("meeting", "plan", "Class", "", "", "2026-10-02"))
        val state = credentials().put("scopes", "grades").put("snapshot", old.json())
        val client = UsosClient(state, {}) { address ->
            Connection().apply {
                body = when {
                    address.contains("courses/user?") -> """{"course_editions":{"2026Z":[{"course_id":"C","course_name":{"en":"Analysis","pl":"Analiza"}}]}}"""
                    address.contains("grades/terms2") -> """{"2026Z":{"C":{"course_grades":[{"1":{"exam_id":7,"exam_session_number":1,"value_symbol":"5"}}],"course_units_grades":{}}}}"""
                    else -> throw AssertionError("Unexpected module in grades-only refresh")
                }
            }
        }
        val fresh = client.gradesOnly()
        assertEquals("Class", fresh.records["meeting"]!!.title)
        assertEquals("Analiza", fresh.records["grade:7:1"]!!.title)
        assertEquals("Analysis", fresh.forLanguage("en").records["grade:7:1"]!!.title)
        assertEquals("5", fresh.records["grade:7:1"]!!.optMeta("valueSymbol"))
        assertEquals(1, old.records.size)
    }

    @Test fun incompleteGradeResponseCannotWipeSavedGrades() {
        val old = pl.vistula.checker.core.Snapshot("2026-10-01", "2026-10-31")
        old.add(pl.vistula.checker.core.Record("grade:7:1", "ocena", "Analysis", "5", "", "", "2026Z"))
        val state = credentials().put("snapshot", old.json())
        val client = UsosClient(state, {}) { address ->
            snapshotConnection(address).apply { if (address.contains("grades/terms2")) body = "{}" }
        }
        assertThrows(UsosClient.SyncException::class.java) { client.gradesOnly() }
        assertEquals(1, state.getJSONObject("snapshot").getJSONArray("records").length())
    }

    private fun snapshotConnection(address: String): Connection {
        val connection = Connection()
        connection.body = when {
            address.contains("services/users/user?") -> "{\"id\":\"42\"}"
            address.contains("services/theses/user?") -> "{\"authored_theses\":[]}"
            address.contains("courses/user_ects_points") -> "{}"
            address.contains("courses/user") -> "{\"course_editions\":{\"2026Z\":[]}}"
            address.contains("grades/terms2") -> "{\"2026Z\":{}}"
            else -> "[]"
        }
        return connection
    }

    @Test
    fun finishStripsWhitespaceFromPinVerifier() {
        val captured = arrayOf("")
        val client = UsosClient(credentials(), {}) { address ->
            captured[0] = address
            val c = Connection()
            c.body = "oauth_token=accTok&oauth_token_secret=accSec"
            c
        }
        val state = JSONObject().put("requestToken", "reqT").put("requestSecret", "reqS")
        val res = client.finish(state, " 1234 5678 \n")
        assertEquals("accTok", res["oauth_token"])
        assertTrue(captured[0].contains("oauth_verifier=12345678"))
    }

    @Test
    fun finishDoesNotRetryOnSocketTimeout() {
        var calls = 0
        val client = UsosClient(credentials(), {}) {
            calls++
            throw java.net.SocketTimeoutException("simulated timeout")
        }.withRetryPause {}
        val state = JSONObject().put("requestToken", "reqT").put("requestSecret", "reqS")
        assertThrows(java.net.SocketTimeoutException::class.java) { client.finish(state, "1234") }
        assertEquals(1, calls)
    }

    @Test
    fun termsRequestOmitsFieldsAndLecturerOnlyUsesStaffTimetable() {
        val requested = java.util.Collections.synchronizedList(mutableListOf<String>())
        val studentState = credentials()
        val studentClient = UsosClient(studentState, {}) { address ->
            requested.add(address)
            val c = snapshotConnection(address)
            if (address.contains("services/courses/user?")) {
                c.body = """{"course_editions":{"2026Z":[{"course_id":"C1","course_name":{"pl":"Math"}}]}}"""
            }
            c
        }
        studentClient.snapshot()
        val termsCall = synchronized(requested) { requested.firstOrNull { it.contains("services/terms/terms?") } }
        assertNotNull(termsCall)
        assertFalse("terms/terms must not send fields=: $termsCall", termsCall!!.contains("fields="))

        val lecturerUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val lecturerOnlyState = JSONObject()
            .put("key", "k").put("secret", "s")
            .put("token", "t").put("tokenSecret", "ts")
            .put("staffStatus", 2).put("studentStatusCode", 0)
            .put("scopes", "offline_access")
        UsosClient(lecturerOnlyState, {}) { address ->
            lecturerUrls.add(address)
            Connection().apply { body = if (address.contains("services/tt/")) "[]" else "{}" }
        }.snapshot()
        assertTrue(lecturerUrls.any { it.contains("services/tt/staff?") })
        assertFalse(lecturerUrls.any { it.contains("services/tt/user?") })
    }
    @Test
    fun parallelAndSequentialSyncsProduceTheSameSnapshot() {
        fun snapshotJson(parallelism: Int): String =
            UsosClient(credentials(), {}) { address -> snapshotConnection(address) }.withParallelism(parallelism).snapshot().json().toString()
        val sequential = snapshotJson(1)
        assertEquals(sequential, snapshotJson(4))
        assertEquals(sequential, snapshotJson(2))
    }

    @Test
    fun aRateLimitOrSessionFailureStopsFurtherRequests() {
        for (status in intArrayOf(401, 429, 503)) {
            val requests = intArrayOf(0)
            val client = UsosClient(credentials(), {}) { address ->
                requests[0]++
                val connection = snapshotConnection(address)
                if (address.contains("news/search")) {
                    connection.status = status
                    connection.body = if (status == 401) "oauth_problem=token_expired" else "{}"
                }
                connection
            }.withParallelism(4)
            try {
                client.get("services/news/search", emptyMap())
                fail("Expected the failure")
            } catch (expected: UsosClient.ApiException) {
                assertEquals(status, expected.status)
            }
            val before = requests[0]
            for (endpoint in listOf("services/courses/user", "services/terms/terms", "services/payments/user_accounts")) {
                try {
                    client.get(endpoint, emptyMap())
                    fail("No request may start after the failure")
                } catch (again: UsosClient.ApiException) {
                    assertEquals(status, again.status)
                }
            }
            assertEquals("requests were sent after the failure (status $status)", before, requests[0])
        }
    }

    @Test
    fun gradeAuthorReusesCachedLecturerNamesAndPersistsResolvedAuthors() {
        val state = credentials().put("lecturerNames", JSONObject().put("77", "dr hab. Anna Nowak"))
        val userBatchRequests = ArrayList<String>()
        val client = UsosClient(state, {}) { address ->
            val connection = snapshotConnection(address)
            when {
                address.contains("courses/user") && !address.contains("user_ects_points") -> {
                    connection.body = """{"course_editions":{"2026Z":[{"course_id":"FIN","course_name":{"pl":"Finanse"}}]}}"""
                }
                address.contains("grades/terms2") -> {
                    connection.body = """{"2026Z":{"FIN":{"course_grades":[{"1":{"exam_id":10,"exam_session_number":1,"value_symbol":"5","modification_author":"77"}},{"1":{"exam_id":11,"exam_session_number":1,"value_symbol":"4.5","modification_author":"88"}}],"course_units_grades":{}}}}"""
                }
                address.contains("services/users/users?") -> {
                    userBatchRequests.add(address)
                    connection.body = """{"88":{"first_name":"Jan","last_name":"Kowalski","titles":{"before":"dr"}}}"""
                }
            }
            connection
        }
        val snapshot = client.snapshot()
        assertEquals(1, userBatchRequests.size)
        val decoded = java.net.URLDecoder.decode(userBatchRequests.single(), "UTF-8")
        assertTrue(decoded.contains("user_ids=88&") || decoded.endsWith("user_ids=88"))
        assertFalse(decoded.contains("user_ids=77"))
        assertEquals("dr hab. Anna Nowak", snapshot.records["grade:10:1"]!!.optMeta("modificationAuthorName"))
        assertEquals("Jan Kowalski", snapshot.records["grade:11:1"]!!.optMeta("modificationAuthorName"))
        assertEquals("dr hab. Anna Nowak", snapshot.lecturerNames["77"])
        assertEquals("Jan Kowalski", snapshot.lecturerNames["88"])
    }

    @Test
    fun parallelCourseTestNodeDetailsPreserveDeterministicOrdering() {
        val client = UsosClient(credentials(), {}) { address ->
            when {
                address.contains("crstests/participant2") -> Connection().apply {
                    body = """[{"course_edition":{"course":{"id":"FIN","name":{"pl":"Finanse"}},"term":{"id":"2026Z"}},"root":{"id":"r","type":"root","visible_for_students":true,"subnodes_deep":[{"id":"n1","parent_id":"r","type":"task","visible_for_students":true,"name":{"pl":"Test 1"}},{"id":"n2","parent_id":"r","type":"task","visible_for_students":true,"name":{"pl":"Test 2"}},{"id":"n3","parent_id":"r","type":"task","visible_for_students":true,"name":{"pl":"Test 3"}}]}}]"""
                }
                address.contains("crstests/node2") -> Connection().apply {
                    val id = when {
                        address.contains("node_id=n1") -> "n1"
                        address.contains("node_id=n2") -> "n2"
                        else -> "n3"
                    }
                    val pts = when (id) {
                        "n1" -> 11
                        "n2" -> 15
                        else -> 19
                    }
                    body = """{"id":"$id","parent_id":"r","type":"task","visible_for_students":true,"task_node_details":{"points_max":20,"students_points":{"points":$pts,"last_changed":"2026-10-10"}}}"""
                }
                else -> snapshotConnection(address)
            }
        }.withParallelism(3)
        val snapshot = client.snapshot()
        assertEquals(listOf("Test 1", "Test 2", "Test 3"), snapshot.tests.map { it.testName })
        assertEquals(listOf(11.0, 15.0, 19.0), snapshot.tests.map { it.points })
    }
}

class UsosClientRetryTest {
    private fun state() = JSONObject().put("key", "k").put("secret", "s").put("token", "t").put("tokenSecret", "ts").put("scopes", "grades|studies|offline_access")

    private class OkConnection : HttpURLConnection(URL("https://usosapps.vistula.edu.pl/")) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getInputStream(): InputStream = ByteArrayInputStream("{\"ok\":true}".toByteArray(StandardCharsets.UTF_8))
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getContentType() = "application/json"
    }

    private class TimeoutConnection : HttpURLConnection(URL("https://usosapps.vistula.edu.pl/")) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode(): Int = throw SocketTimeoutException("read timed out")
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
    }

    @Test
    fun aTimedOutGetIsRepeatedWithFreshSignatureAndSucceeds() {
        val urls = mutableListOf<String>()
        val pauses = mutableListOf<Long>()
        val client = UsosClient(state(), {}) { address ->
            urls.add(address)
            if (urls.size < 3) TimeoutConnection() else OkConnection()
        }.withRetryPause { pauses.add(it) }
        val text = client.request("GET", "services/users/user", mapOf("fields" to "id"), true, "t", "ts")
        assertEquals("{\"ok\":true}", text)
        assertEquals(3, urls.size)
        assertEquals(2, pauses.size)
        assertTrue(pauses[0] in 400..550 && pauses[1] in 1200..1350)
        // oauth_nonce differs between attempts, so a retry is never rejected as a replay
        val nonces = urls.map { Regex("oauth_nonce=([^&]+)").find(it)!!.groupValues[1] }
        assertEquals(3, nonces.toSet().size)
    }

    @Test
    fun aGetThatKeepsTimingOutStopsAfterTwoRetries() {
        val attempts = AtomicInteger()
        val client = UsosClient(state(), {}) { _ ->
            attempts.incrementAndGet()
            TimeoutConnection()
        }.withRetryPause { }
        try {
            client.request("GET", "services/users/user", emptyMap(), true, "t", "ts")
            fail("must fail after the retries are used up")
        } catch (e: SocketTimeoutException) {
            assertEquals(3, attempts.get())
        }
    }

    @Test
    fun postRequestsAreNeverRepeated() {
        val attempts = AtomicInteger()
        val client = UsosClient(state(), {}) { _ ->
            attempts.incrementAndGet()
            TimeoutConnection()
        }.withRetryPause { }
        try {
            client.request("POST", "services/users/user", emptyMap(), true, "t", "ts")
            fail("a POST must not be retried")
        } catch (e: SocketTimeoutException) {
            assertEquals(1, attempts.get())
        }
    }
}
