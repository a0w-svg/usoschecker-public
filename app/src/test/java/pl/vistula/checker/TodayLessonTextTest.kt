package pl.vistula.checker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.vistula.checker.core.LessonTime
import pl.vistula.checker.core.Record
import pl.vistula.checker.ui.TodayLessonText

class TodayLessonTextTest {
    private val lesson = LessonTime.of(Record("id", "plan", "Course", "09:00 – 10:30", "", "2026-10-18"))
    private val text = TodayLessonText("Tentative") { "Room $it" }

    @Test fun nextDayRowIncludesKnownRoomOnly() {
        lesson.record.metadata.put("room", " 315 ")
        assertEquals("Sun, 18 Oct · 09:00 · Room 315", text.row(lesson, "Sun, 18 Oct"))
        lesson.record.metadata.put("room", " ")
        assertEquals("Sun, 18 Oct · 09:00", text.row(lesson, "Sun, 18 Oct"))
    }

    @Test fun tentativeFocusKeepsFutureDateWithoutCountdown() {
        lesson.record.metadata.put("frequency", "other")
        val now = lesson.start.minusMinutes(15)
        fun status(daysBefore: Long) = text.status(lesson, now.minusDays(daysBefore).toInstant(), java.util.Locale.ENGLISH) { _, _ ->
            error("Tentative lessons have no countdown")
        }
        assertEquals("Sunday, 18 October · Tentative", status(1))
        assertEquals("Tentative", status(0))
    }

    @Test fun countdownRoundsAnyFractionOfAMinuteUp() {
        fun status(now: java.time.Instant) = text.status(lesson, now, java.util.Locale.ENGLISH) { ongoing, minutes ->
            if (ongoing) "remaining $minutes" else "starts $minutes"
        }
        val start = lesson.start.toInstant()
        val end = lesson.end.toInstant()
        assertEquals("starts 1", status(start.minusNanos(1)))
        assertEquals("starts 1", status(start.minusSeconds(60)))
        assertEquals("starts 2", status(start.minusSeconds(60).minusNanos(1)))
        assertEquals("remaining 90", status(start))
        assertEquals("remaining 2", status(end.minusSeconds(60).minusNanos(1)))
        assertEquals("remaining 1", status(end.minusSeconds(60)))
        assertEquals("remaining 1", status(end.minusNanos(1)))
    }

    @Test fun progressPermilleTracksOnlyActiveTimedClasses() {
        val start = lesson.start.toInstant()
        val end = lesson.end.toInstant()
        assertNull(text.progressPermille(lesson, start.minusSeconds(1)))
        assertNull(text.progressPermille(lesson, end))
        assertEquals(0, text.progressPermille(lesson, start))
        assertEquals(500, text.progressPermille(lesson, start.plusSeconds(45 * 60L)))
        assertEquals(999, text.progressPermille(lesson, end.minusMillis(1)))

        val tentative = LessonTime.of(
            Record("t", "plan", "Course", "09:00 – 10:30", "", "2026-10-18", "", "", "", Double.NaN, org.json.JSONObject().put("frequency", "other"))
        )
        assertNull(text.progressPermille(tentative, start.plusSeconds(10 * 60L)))
    }

    @Test fun secondaryMetaJoinsClassTypeAndLecturersCleanly() {
        val full = LessonTime.of(
            Record(
                "m1", "plan", "Course", "09:00 – 10:30", "", "2026-10-18", "", "", "", Double.NaN,
                org.json.JSONObject().put("classType", " Laboratorium ").put("lecturers", "dr Jan Nowak")
            )
        )
        assertEquals("Laboratorium · dr Jan Nowak", text.secondaryMeta(full))

        val single = LessonTime.of(
            Record("m2", "plan", "Course", "09:00 – 10:30", "", "2026-10-18", "", "", "", Double.NaN, org.json.JSONObject().put("classType", "Wykład"))
        )
        assertEquals("Wykład", text.secondaryMeta(single))

        val blank = LessonTime.of(
            Record("m3", "plan", "Course", "09:00 – 10:30", "", "2026-10-18", "", "", "", Double.NaN, org.json.JSONObject().put("classType", "  "))
        )
        assertEquals("", text.secondaryMeta(blank))
    }
}
