package pl.vistula.checker.ui

import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import pl.vistula.checker.core.LessonTime

internal class TodayLessonText(private val tentative: String, private val roomLabel: (String) -> String) {
    private val clock = DateTimeFormatter.ofPattern("HH:mm")

    fun row(lesson: LessonTime, date: String? = null): String =
        detail(lesson, date) + if (lesson.tentative()) " · $tentative" else ""

    fun detail(lesson: LessonTime, date: String? = null): String {
        val start = lesson.start.format(clock)
        val time = if (date == null) "$start–${lesson.end.format(clock)}" else "$date · $start"
        val room = ScheduleScreenController.lessonRoom(lesson.record)
        return if (room.isEmpty()) time else "$time · ${roomLabel(room)}"
    }

    fun status(lesson: LessonTime, now: Instant, locale: Locale, countdown: (Boolean, Long) -> String): String {
        val today = now.atZone(lesson.start.zone).toLocalDate()
        return when {
            lesson.start.toLocalDate().isAfter(today) -> {
                val date = lesson.start.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale))
                if (lesson.tentative()) "$date · $tentative" else date
            }
            lesson.tentative() -> tentative
            lesson.current(now) -> countdown(true, minutes(now, lesson.end.toInstant()))
            else -> countdown(false, minutes(now, lesson.start.toInstant()))
        }
    }

    fun progressPermille(lesson: LessonTime, now: Instant): Int? {
        if (lesson.tentative() || !lesson.current(now)) return null
        val totalMs = Duration.between(lesson.start.toInstant(), lesson.end.toInstant()).toMillis()
        if (totalMs <= 0L) return null
        val elapsedMs = Duration.between(lesson.start.toInstant(), now).toMillis()
        return ((elapsedMs * 1000L) / totalMs).toInt().coerceIn(0, 1000)
    }

    fun secondaryMeta(lesson: LessonTime): String = listOf(
        lesson.record.optMeta("classType").trim(),
        lesson.record.optMeta("lecturers").trim()
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun minutes(now: Instant, target: Instant): Long =
        // Positive durations: count each started minute, including a fractional second.
        Duration.between(now, target).minusNanos(1).toMinutes() + 1
}
