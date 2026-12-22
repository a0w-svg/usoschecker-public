package pl.vistula.checker.core

import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyDataBackupTest {
    @Test
    fun exportsAndParsesOnlyAllowlistedStudyFieldsWithZeroSecrets() {
        val tasks = JSONArray().put(
            JSONObject()
                .put("id", "t1")
                .put("title", "Homework")
                .put("course", "Algebra")
                .put("due", "2026-12-25").put("dueTime", "18:45").put("reminderEnabled", false)
                .put("done", false)
                .put("secret", "SHOULD_NOT_APPEAR")
                .put("token", "OAUTH_SECRET_LEAK")
        )
        val attendance = JSONObject()
            .put(
                "k1",
                JSONObject()
                    .put("name", "Algebra")
                    .put("courseId", "MAT101")
                    .put("term", "2026Z")
                    .put("classType", "Wykład")
                    .put("absences", 2)
                    .put("limit", 4)
                    .put("password", "NO_LEAK")
            )
            .put(
                "k_legacy",
                JSONObject()
                    .put("title", "Calculus")
                    .put("course", "MAT102")
                    .put("term", "2026Z")
                    .put("type", "Ćwiczenia")
                    .put("absences", 1)
                    .put("limit", 3)
            )
        val exported = StudyDataBackup.exportJson(
            tasks = tasks,
            attendance = attendance,
            apiFavorites = listOf("services/users/user", "../evil/path", "services/grades/terms2"),
            exportedAt = Instant.parse("2026-12-20T12:00:00Z")
        )
        assertFalse(exported.contains("SHOULD_NOT_APPEAR"))
        assertFalse(exported.contains("OAUTH_SECRET_LEAK"))
        assertFalse(exported.contains("NO_LEAK"))
        assertFalse(exported.contains("../evil/path"))

        val imported = StudyDataBackup.parseImport(exported)
        assertEquals(1, imported.tasks.length())
        assertEquals("18:45", imported.tasks.getJSONObject(0).getString("dueTime"))
        assertFalse(imported.tasks.getJSONObject(0).getBoolean("reminderEnabled"))
        assertEquals("Homework", imported.tasks.getJSONObject(0).getString("title"))
        val k1 = imported.attendance.getJSONObject("k1")
        assertEquals("Algebra", k1.getString("name"))
        assertEquals("MAT101", k1.getString("courseId"))
        assertEquals("Wykład", k1.getString("classType"))
        assertEquals(2, k1.getInt("absences"))
        assertEquals(4, k1.getInt("limit"))
        val legacy = imported.attendance.getJSONObject("k_legacy")
        assertEquals("Calculus", legacy.getString("name"))
        assertEquals("MAT102", legacy.getString("courseId"))
        assertEquals("Ćwiczenia", legacy.getString("classType"))
        assertEquals(1, legacy.getInt("absences"))
        assertEquals(listOf("services/grades/terms2", "services/users/user"), imported.apiFavorites)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWrongFormat() {
        StudyDataBackup.parseImport("""{"format":"other","version":1}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedBackup() {
        val big = " ".repeat(StudyDataBackup.MAX_BACKUP_BYTES + 10)
        StudyDataBackup.parseImport(big)
    }
}
