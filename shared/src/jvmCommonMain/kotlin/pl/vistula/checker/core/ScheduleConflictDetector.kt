package pl.vistula.checker.core

import java.time.Duration
import java.time.LocalDateTime
import java.util.Locale

object ScheduleConflictDetector {
    class Conflict(
        @JvmField val first: Record,
        @JvmField val second: Record,
        @JvmField val overlapMinutes: Long,
    ) {
        fun description(): String = String.format(
            Locale.forLanguageTag("pl-PL"),
            "Kolizja w planie zajęć: %s oraz %s nakładają się na siebie przez %d min (%s)",
            first.title, second.title, overlapMinutes, first.date,
        )
    }

    @JvmStatic
    fun findConflicts(records: Collection<Record>?): List<Conflict> {
        if (records == null || records.size < 2) return emptyList()

        val sorted = LessonTime.sorted(records)
        val conflicts = ArrayList<Conflict>()
        for (i in sorted.indices) {
            val a = sorted[i]
            val startA = a.start.toInstant()
            val endA = a.end.toInstant()
            for (j in i + 1 until sorted.size) {
                val b = sorted[j]
                val startB = b.start.toInstant()
                if (!startB.isBefore(endA)) break
                val endB = b.end.toInstant()
                val overlapStart = if (startA.isAfter(startB)) startA else startB
                val overlapEnd = if (endA.isBefore(endB)) endA else endB
                val minutes = Duration.between(overlapStart, overlapEnd).toMinutes()
                if (minutes > 0) {
                    conflicts.add(Conflict(a.record, b.record, minutes))
                }
            }
        }
        return conflicts
    }

    @JvmStatic
    fun hasConflicts(records: Collection<Record>?): Boolean = findConflicts(records).isNotEmpty()
}

