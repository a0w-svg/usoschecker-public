package pl.vistula.checker.ui

import android.content.res.ColorStateList
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.function.Consumer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.LessonTime
import pl.vistula.checker.core.PaymentAmounts
import pl.vistula.checker.core.ScheduleConflictDetector
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.core.TaskTools

/**
 * Controller for the Home dashboard. Each block is inflated from XML (`view_home_*`, `item_home_*`);
 * this class decides what to show and binds the data.
 */
class HomeScreenController private constructor() {

    companion object {
        @JvmStatic
        @Throws(Exception::class)
        fun render(
            activity: MainActivity,
            content: LinearLayout,
            d: JSONObject,
            state: JSONObject,
            demo: Boolean,
            demoTasks: JSONArray?,
            onLessonDetails: Consumer<LessonTime>
        ) {
            val snapshot = d.optJSONObject("snapshot")?.let { Snapshot.from(it) }
            val lessons = LessonTime.sorted(snapshot?.records?.values ?: emptyList())
            renderWeek(activity, content, snapshot, lessons)
            renderFocus(activity, content, snapshot, lessons, onLessonDetails)
            if (!demo) ApiStatusUi.renderSyncHealth(activity, content, state, demo) { activity.sync() }
            renderDeadlinesPreview(activity, content, if (demo) demoTasks else state.optJSONArray("tasks"), if (demo) null else state.optJSONObject("studentServices"))
            if (!demo) renderPlatonUnread(activity, content, state)
            renderShortcuts(activity, content)
            snapshot ?: return
            renderPaymentsAlert(activity, content, snapshot)
            renderConflictAlert(activity, content, snapshot)
            if (d.optLong("successAt") > 0) {
                val stamp = inflate(activity, R.layout.home_updated, content) as TextView
                stamp.text = activity.getString(R.string.home_updated_at, UiHelper.timestamp(d.optLong("successAt")))
                content.addView(stamp)
            }
        }

        private val DUE_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")

        private fun inflate(activity: MainActivity, layout: Int, parent: LinearLayout): View =
            UiHelper.inflate(activity, layout, parent)

        private fun sectionLink(activity: MainActivity, parent: LinearLayout, title: Int, action: () -> Unit) {
            val link = inflate(activity, R.layout.view_section_link, parent) as MaterialButton
            link.text = activity.getString(R.string.home_section_link, activity.getString(title))
            link.setOnClickListener { action() }
            parent.addView(link)
        }

        private fun openDay(activity: MainActivity, day: LocalDate) {
            activity.setCalendarQuery("")
            activity.setCalendarMode("day")
            activity.openScheduleDate(day.toString())
        }

        private fun renderShortcuts(activity: MainActivity, content: LinearLayout) {
            val view = inflate(activity, R.layout.view_home_shortcuts, content) as android.widget.GridLayout
            val config = activity.resources.configuration
            if (config.screenWidthDp < 360 * config.fontScale) view.columnCount = 2
            view.findViewById<View>(R.id.home_open_schedule).setOnClickListener { openDay(activity, LocalDate.now(UsosClient.ZONE)) }
            view.findViewById<View>(R.id.home_open_grades).setOnClickListener { activity.navigate(Tabs.GRADES) }
            view.findViewById<View>(R.id.home_open_tasks).setOnClickListener { activity.navigate(Tabs.TASKS) }
            view.findViewById<View>(R.id.home_open_news).setOnClickListener { activity.navigate(Tabs.NEWS) }
            content.addView(view)
        }

        private fun tint(activity: MainActivity, view: View, color: Int) {
            view.backgroundTintList = ColorStateList.valueOf(activity.getColor(color))
        }

        private fun alert(
            activity: MainActivity, content: LinearLayout, eyebrow: String, eyebrowColor: Int, title: String,
            body: String, note: String, button: String, destination: () -> Unit
        ): View {
            val card = inflate(activity, R.layout.view_home_alert, content)
            card.findViewById<TextView>(R.id.alert_eyebrow).apply {
                text = eyebrow
                setTextColor(activity.getColor(eyebrowColor))
            }
            card.findViewById<TextView>(R.id.alert_title).text = title
            card.findViewById<TextView>(R.id.alert_body).showIfNotEmpty(body)
            card.findViewById<TextView>(R.id.alert_note).showIfNotEmpty(note)
            card.findViewById<MaterialButton>(R.id.alert_button).apply {
                text = button
                setOnClickListener { destination() }
            }
            card.setOnClickListener { destination() }
            content.addView(card)
            return card
        }

        private fun renderPaymentsAlert(activity: MainActivity, content: LinearLayout, snapshot: Snapshot) {
            val payments = snapshot.payments ?: return
            if (!payments.hasOverdue()) return
            val title = if (payments.hasUnknownSettlement()) activity.getString(R.string.payments_settlement_unknown)
                else activity.getString(R.string.home_payments_due, PaymentAmounts.unpaid(payments, Language.currentLocale(activity).language))
            val card = alert(
                activity, content,
                activity.getString(R.string.home_payments_attention),
                R.color.app_error,
                title, "", "", activity.getString(R.string.home_payments_btn)
            ) { activity.navigate(Tabs.PAYMENTS) }
            tint(activity, card, R.color.app_badge_error_bg)
        }

        private fun renderConflictAlert(activity: MainActivity, content: LinearLayout, snapshot: Snapshot) {
            val conflicts = ScheduleConflictDetector.findConflicts(snapshot.records.values)
            if (conflicts.isEmpty()) return
            val card = alert(
                activity, content,
                activity.getString(R.string.home_conflicts_title, conflicts.size), R.color.app_warning,
                activity.getString(R.string.home_conflicts_heading), conflicts[0].description(),
                if (conflicts.size > 1) activity.getString(R.string.home_conflicts_more, conflicts.size - 1) else "",
                activity.getString(R.string.home_conflicts_btn)
            ) {
                activity.setCalendarMode("day")
                activity.openScheduleDate(conflicts[0].first.date)
            }
            tint(activity, card, R.color.app_badge_warning_bg)
        }

        private fun renderFocus(
            activity: MainActivity, parent: LinearLayout, snapshot: Snapshot?,
            lessons: List<LessonTime>, details: Consumer<LessonTime>
        ) {
            val now = Instant.now()
            val today = LocalDate.now(UsosClient.ZONE)
            val current = lessons.filter { !it.tentative() && it.current(now) }
            val focus = current.firstOrNull() ?: lessons.firstOrNull { it.start.toInstant().isAfter(now) }

            val view = inflate(activity, R.layout.view_home_focus, parent)
            parent.addView(view)
            view.findViewById<TextView>(R.id.home_caption).setText(if (current.isNotEmpty()) R.string.classes_ongoing else R.string.design_next_class)
            view.findViewById<TextView>(R.id.home_title).text =
                focus?.record?.title ?: activity.getString(if (snapshot == null) R.string.dashboard_no_data else R.string.classes_no_upcoming)

            if (focus != null) {
                bindFocusLesson(activity, view, focus, now)
                view.findViewById<View>(R.id.home_hero).apply {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { details.accept(focus) }
                }
            } else {
                view.findViewById<TextView>(R.id.home_hint).apply {
                    setText(if (snapshot == null) R.string.refresh_offline else R.string.home_schedule_empty_hint)
                    visibility = View.VISIBLE
                }
                view.findViewById<MaterialButton>(R.id.home_focus_action).apply {
                    setText(if (snapshot == null) R.string.btn_connect else R.string.btn_open_plan)
                    visibility = View.VISIBLE
                    setOnClickListener { if (snapshot == null) activity.navigate(Tabs.ACCOUNT) else openDay(activity, today) }
                }
            }

            // Concurrent classes and tentative times stay visible, without a false countdown.
            val focusDate = focus?.start?.toLocalDate() ?: today
            val rest = lessons.filter { it !== focus && it.intersects(focusDate) && it.end.toInstant().isAfter(now) }
            if (rest.isNotEmpty()) {
                sectionLink(activity, parent, if (focusDate == today) R.string.design_later_today else R.string.design_later_that_day) { openDay(activity, focusDate) }
                val box = UiHelper.card(activity, parent)
                rest.forEachIndexed { index, lesson ->
                    if (index > 0) UiHelper.trayDivider(activity, box)
                    box.addView(lessonRow(activity, box, lesson, details))
                }
            }
            val upcoming = lessons.firstOrNull { it.start.toInstant().isAfter(now) }
            if (current.isNotEmpty() && upcoming != null && !upcoming.intersects(today)) {
                sectionLink(activity, parent, R.string.design_next_class) { openDay(activity, upcoming.start.toLocalDate()) }
                val nextBox = UiHelper.card(activity, parent)
                nextBox.addView(lessonRow(activity, nextBox, upcoming, details, UiHelper.shortDate(upcoming.start.toLocalDate())))
            }
        }

        private fun bindFocusLesson(activity: MainActivity, view: View, focus: LessonTime, now: Instant) {
            val labels = lessonText(activity)
            view.findViewById<TextView>(R.id.home_detail).apply {
                text = labels.detail(focus)
                visibility = View.VISIBLE
            }
            view.findViewById<TextView>(R.id.home_meta).showIfNotEmpty(labels.secondaryMeta(focus))
            view.findViewById<TextView>(R.id.home_status).apply {
                text = labels.status(focus, now, Language.currentLocale(activity)) { ongoing, minutes ->
                    activity.getString(if (ongoing) R.string.home_classes_remaining_min else R.string.design_starts_minutes, minutes)
                }
                visibility = View.VISIBLE
            }
            val progress = labels.progressPermille(focus, now)
            view.findViewById<android.widget.ProgressBar>(R.id.home_progress).apply {
                if (progress != null) {
                    setProgress(progress)
                    visibility = View.VISIBLE
                } else {
                    visibility = View.GONE
                }
            }
        }

        private fun lessonText(activity: MainActivity) = TodayLessonText(activity.getString(R.string.design_tentative)) {
            activity.getString(R.string.lesson_room_label, it)
        }

        private fun lessonRow(
            activity: MainActivity, parent: LinearLayout, lesson: LessonTime, details: Consumer<LessonTime>, date: String? = null
        ): View {
            val row = inflate(activity, R.layout.item_home_lesson, parent)
            row.findViewById<TextView>(R.id.home_lesson_title).text = lesson.record.title
            row.findViewById<TextView>(R.id.home_lesson_time).text = lessonText(activity).row(lesson, date)
            row.setOnClickListener { details.accept(lesson) }
            return row
        }

        private fun renderWeek(activity: MainActivity, parent: LinearLayout, snapshot: Snapshot?, lessons: List<LessonTime>) {
            if (snapshot == null) return
            val today = LocalDate.now(UsosClient.ZONE)
            val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            val todayCount = lessons.count { it.intersects(today) && !it.tentative() }
            val headerRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setOnClickListener { openDay(activity, today) }
            }
            val heading = inflate(activity, R.layout.home_date, headerRow) as TextView
            val date = today.format(DateTimeFormatter.ofPattern("EEE, d MMM", Language.currentLocale(activity)))
            heading.text = activity.getString(R.string.home_today_date, date)
            heading.setOnClickListener { openDay(activity, today) }
            headerRow.addView(heading, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiHelper.dp(activity, 8)
            })
            val countPill = TextView(activity).apply {
                text = activity.getString(R.string.design_class_count, todayCount)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, android.graphics.Typeface.BOLD)
                fontFeatureSettings = "tnum"
                setTextColor(activity.getColor(if (todayCount > 0) R.color.app_accent else R.color.app_muted))
                setBackgroundResource(R.drawable.bg_home_status_pill)
                setPadding(UiHelper.dp(activity, 10), UiHelper.dp(activity, 4), UiHelper.dp(activity, 10), UiHelper.dp(activity, 4))
            }
            headerRow.addView(countPill)
            parent.addView(headerRow)
            val weekFrame = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(UiHelper.dp(activity, 4), UiHelper.dp(activity, 6), UiHelper.dp(activity, 4), UiHelper.dp(activity, 6))
                addView(PrototypeUi.week(activity, monday, today, lessons, false) { openDay(activity, it) }, LinearLayout.LayoutParams(-1, -2))
            }
            parent.addView(weekFrame, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = UiHelper.dp(activity, 4)
            })
        }

        private class Deadline(val title: String, val due: LocalDate?, val open: () -> Unit)

        /** Exam registration closing dates come from the cached exams service; past ones are not deadlines any more. */
        private fun examDeadlines(activity: MainActivity, services: JSONObject?, today: LocalDate): List<Deadline> {
            val exams = services?.optJSONObject("exams")?.optJSONObject("data")?.optJSONArray("exams") ?: return emptyList()
            val result = ArrayList<Deadline>()
            for (i in 0 until exams.length()) {
                val exam = exams.optJSONObject(i) ?: continue
                val due = runCatching { LocalDate.parse(exam.optString("registration_end").take(10)) }.getOrNull() ?: continue
                if (due.isBefore(today)) continue
                val course = pl.vistula.checker.core.ApiLanguage.text(exam.opt("course_name")).ifEmpty { exam.optString("code") }
                result.add(Deadline(activity.getString(R.string.deadline_exam_registration, course), due) { activity.navigate(Tabs.ACADEMIC_EXTRAS) })
            }
            return result
        }

        /** One tappable line when the Platon inbox has unread messages (they include grade notices). */
        private fun renderPlatonUnread(activity: MainActivity, content: LinearLayout, state: JSONObject) {
            val rows = state.optJSONArray("platonMessages") ?: return
            var unread = 0
            for (i in 0 until rows.length()) if (rows.optJSONObject(i)?.optBoolean("unread") == true) unread++
            if (unread == 0) return
            val box = UiHelper.card(activity, content)
            (box.layoutParams as? LinearLayout.LayoutParams)?.topMargin = UiHelper.dp(activity, 8)
            val row = UiHelper.actionRow(activity, activity.getString(R.string.home_platon_unread, unread)) {
                activity.openPlatonMessages()
            }
            row.setTextColor(activity.getColor(R.color.app_accent))
            box.addView(row)
        }

        @Throws(JSONException::class)
        private fun renderDeadlinesPreview(activity: MainActivity, content: LinearLayout, rows: JSONArray?, services: JSONObject?) {
            val today = LocalDate.now(UsosClient.ZONE)
            val all = ArrayList<Deadline>()
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    if (!row.optBoolean("done")) all.add(Deadline(row.optString("title"), TaskTools.dueDate(row)) { activity.navigate(Tabs.TASKS) })
                }
            }
            all.addAll(examDeadlines(activity, services, today))
            if (all.isEmpty()) return
            // Dated items first, soonest on top; items without a date stay last.
            val open = all.sortedWith(compareBy<Deadline> { it.due == null }.thenBy { it.due })
            sectionLink(activity, content, R.string.deadlines_upcoming) { activity.navigate(Tabs.TASKS) }
            val box = UiHelper.card(activity, content)
            open.take(3).forEachIndexed { index, deadline ->
                if (index > 0) UiHelper.trayDivider(activity, box)
                val due = deadline.due
                val item = inflate(activity, R.layout.item_home_deadline, box)
                item.findViewById<TextView>(R.id.home_deadline_title).text = deadline.title
                item.findViewById<TextView>(R.id.home_deadline_due).apply {
                    if (due == null) {
                        setText(R.string.tasks_due_unknown)
                    } else {
                        val days = java.time.temporal.ChronoUnit.DAYS.between(today, due).toInt()
                        val countdown = when {
                            days < 0 -> activity.resources.getQuantityString(R.plurals.deadline_overdue_days, -days, -days)
                            days == 0 -> activity.getString(R.string.tasks_chip_today)
                            days == 1 -> activity.getString(R.string.deadline_tomorrow)
                            else -> activity.resources.getQuantityString(R.plurals.deadline_in_days, days, days)
                        }
                        text = activity.getString(R.string.deadline_line, countdown, due.format(DUE_DATE))
                        when {
                            days < 0 -> setTone(Tone.ERROR)
                            days <= 2 -> setTone(Tone.WARNING)
                        }
                    }
                }
                item.setOnClickListener { deadline.open() }
                box.addView(item)
            }
            val openTasks = UiHelper.button(activity, activity.getString(R.string.home_open_tasks), { activity.navigate(Tabs.TASKS) }, false)
            box.addView(openTasks)
            (openTasks.layoutParams as? LinearLayout.LayoutParams)?.topMargin = UiHelper.dp(activity, 8)
        }
    }
}
