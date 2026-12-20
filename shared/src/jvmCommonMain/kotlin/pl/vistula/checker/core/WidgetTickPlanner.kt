package pl.vistula.checker.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Computes the next exact boundary (lesson start, lesson end, or local midnight) when schedule widgets change status. */
object WidgetTickPlanner {
    @JvmStatic
    @JvmOverloads
    fun nextBoundary(snapshot: Snapshot?, now: Instant, zone: ZoneId = ZoneId.of("Europe/Warsaw")): Instant? {
        val today = now.atZone(zone).toLocalDate()
        val midnight = today.plusDays(1).atStartOfDay(zone).toInstant()
        var earliest = midnight
        if (snapshot != null) {
            for (r in snapshot.records.values) {
                if (r.kind != "plan") continue
                val lt = runCatching { LessonTime.of(r) }.getOrNull() ?: continue
                if (lt.tentative()) continue
                val start = lt.start.toInstant()
                val end = lt.end.toInstant()
                if (start.isAfter(now) && start.isBefore(earliest)) earliest = start
                if (end.isAfter(now) && end.isBefore(earliest)) earliest = end
            }
        }
        return if (earliest.isAfter(now)) earliest else null
    }
}
