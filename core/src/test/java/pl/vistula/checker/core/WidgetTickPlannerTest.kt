package pl.vistula.checker.core

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetTickPlannerTest {
    private val zone = ZoneId.of("Europe/Warsaw")

    @Test
    fun picksEarliestLessonBoundaryOrMidnight() {
        val snap = Snapshot("2026-12-20", "2026-12-21")
        snap.add(
            Record(
                id = "p1",
                kind = "plan",
                title = "Math",
                value = "09:00–10:30",
                sourceTime = "",
                date = "2026-12-20",
                term = "2026Z",
                startTime = "2026-12-20 09:00:00",
                endTime = "2026-12-20 10:30:00"
            )
        )
        val beforeClass = Instant.parse("2026-12-20T07:30:00Z") // 08:30 CET
        assertEquals(Instant.parse("2026-12-20T08:00:00Z"), WidgetTickPlanner.nextBoundary(snap, beforeClass, zone))

        val duringClass = Instant.parse("2026-12-20T08:15:00Z") // 09:15 CET
        assertEquals(Instant.parse("2026-12-20T09:30:00Z"), WidgetTickPlanner.nextBoundary(snap, duringClass, zone))

        val afterClass = Instant.parse("2026-12-20T15:00:00Z") // 16:00 CET
        assertEquals(Instant.parse("2026-12-20T23:00:00Z"), WidgetTickPlanner.nextBoundary(snap, afterClass, zone))
    }
}
