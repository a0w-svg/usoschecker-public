package pl.vistula.checker

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.vistula.checker.core.GpaCalculator
import pl.vistula.checker.core.Record
import pl.vistula.checker.core.ReminderPlanner
import pl.vistula.checker.core.Snapshot

class BugFixRegressionTest {
    private class MockHttp(private val body: String) : HttpURLConnection(URL(UsosClient.BASE)) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = 200
        override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray(StandardCharsets.UTF_8))
        override fun getErrorStream(): InputStream = inputStream
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getContentType(): String = "application/json"
    }

    @Test
    fun gpaSimulatorNeverProducesNaNWhenCurrentAverageIsMissing() {
        val withRemaining = GpaCalculator.simulate(Double.NaN, 30.0, 4.50, 30.0)
        assertFalse(withRemaining.requiredGpa.isNaN())
        assertEquals(4.50, withRemaining.requiredGpa, 0.001)
        assertFalse(withRemaining.statusMessage.contains("NaN"))

        val noRemaining = GpaCalculator.simulate(Double.NaN, 30.0, 4.50, 0.0)
        assertFalse(noRemaining.requiredGpa.isNaN())
        assertFalse(noRemaining.achievable)
        assertFalse(noRemaining.statusMessage.contains("NaN"))
    }

    @Test
    fun thesesSectionIsScopeOptional() {
        assertTrue(StudentServiceLoader.isScopeOptional("theses"))
    }

    @Test
    fun reminderPlannerSkipsMalformedPlanRows() {
        val snapshot = Snapshot("2026-10-01", "2026-10-31")
        snapshot.records["bad"] = Record("bad", "plan", "Damaged", "bad time", "101", "invalid-date", "", "", "")
        snapshot.records["good"] = Record(
            "good", "plan", "Math", "10:00 - 11:30", "202",
            "2026-10-20", "", "2026-10-20 10:00:00", "2026-10-20 11:30:00"
        )
        val picked = ReminderPlanner.next(snapshot, emptySet(), Instant.parse("2026-10-20T06:00:00Z"))
        assertNotNull(picked)
        assertEquals("good", picked!!.record.id)
    }

    @Test
    fun desktopTaskToggleSyncsProgressWithDoneFlag() {
        val created = DesktopTaskActions.create(null, "Homework", "CS101", "2026-11-01")
        val doneList = DesktopTaskActions.toggle(created, created.getJSONObject(0))
        assertTrue(doneList.getJSONObject(0).getBoolean("done"))
        assertEquals(100, doneList.getJSONObject(0).getInt("progress"))

        val undoneList = DesktopTaskActions.toggle(doneList, doneList.getJSONObject(0))
        assertFalse(undoneList.getJSONObject(0).getBoolean("done"))
        assertEquals(0, undoneList.getJSONObject(0).getInt("progress"))
    }

    @Test
    fun gradesOnlyPreservesClassTypeIdUnitDataAndAuthorName() {
        val previous = Snapshot("2026-10-01", "2026-10-31")
        val oldGrade = Record("grade:E1:1", "ocena", "Algorithms", "5.0", "", "", "2026Z", "", "")
        oldGrade.metadata
            .put("unitId", "U1")
            .put("classTypeId", "WYK")
            .put("unitData", """{"classtype_id":"WYK"}""")
            .put("modificationAuthor", "77")
            .put("modificationAuthorName", "prof. Jan Kowalski")
        previous.records[oldGrade.id] = oldGrade

        val state = JSONObject()
            .put("key", "k")
            .put("secret", "s")
            .put("token", "t")
            .put("tokenSecret", "ts")
            .put("scopes", "grades|studies|offline_access")
            .put("snapshot", previous.json())
            .put("lecturerNames", JSONObject().put("88", "New author"))

        var author = "77"
        val client = UsosClient(state, {}) { address ->
            when {
                address.contains("services/courses/user") -> MockHttp(
                    """{"course_editions":{"2026Z":[{"course_id":"C1","course_name":{"pl":"Algorithms","en":"Algorithms","uk":"Algorithms"}}]}}"""
                )
                address.contains("services/grades/terms2") -> MockHttp(
                    """{"2026Z":{"C1":{"course_grades":[],"course_units_grades":{"U1":[{"1":{"exam_id":"E1","exam_session_number":1,"value_symbol":"5.0","value_description":{"pl":"bdb"},"counts_into_average":true,"passes":true,"modification_author":"$author"}}]}}}}"""
                )
                else -> MockHttp("{}")
            }
        }
        val refreshed = client.gradesOnly()
        val updated = refreshed.records["grade:E1:1"]!!
        assertEquals("WYK", updated.optMeta("classTypeId"))
        assertEquals("""{"classtype_id":"WYK"}""", updated.optMeta("unitData"))
        assertEquals("prof. Jan Kowalski", updated.optMeta("modificationAuthorName"))
        author = "88"
        assertEquals("New author", client.gradesOnly().records["grade:E1:1"]!!.optMeta("modificationAuthorName"))
        author = "99"
        assertEquals("", client.gradesOnly().records["grade:E1:1"]!!.optMeta("modificationAuthorName"))
    }

    @Test
    fun lessonTimeSortedSkipsMalformedRowsAndPlatonLoginFormHandlesQuery() {
        val good = Record("g", "plan", "Math", "10:00–11:30", "101", "2026-10-20", "", "2026-10-20 10:00:00", "2026-10-20 11:30:00")
        val bad = Record("b", "plan", "Broken", "invalid", "101", "2026-10-20", "", "", "")
        val sorted = pl.vistula.checker.core.LessonTime.sorted(listOf(bad, good))
        assertEquals(1, sorted.size)
        assertEquals("g", sorted[0].record.id)

        assertTrue(PlatonLoginActivity.isPlatonLoginForm("https://platon.vistula.edu.pl/Logowanie?ReturnUrl=%2F"))
        assertTrue(PlatonLoginActivity.isPlatonLoginForm("https://platon.vistula.edu.pl/Zaloguj?foo=1"))
        assertFalse(PlatonLoginActivity.isPlatonLoginForm("https://evil.example/Logowanie"))
    }
}
