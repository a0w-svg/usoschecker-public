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
            renderWeek(activity, content, snapshot, lessons, if (demo) d else state, demo, demoTasks)
            renderFocus(activity, content, snapshot, lessons, onLessonDetails)
            if (!demo) ApiStatusUi.renderSyncHealth(activity, content, state, demo) { activity.sync() }
            renderDeadlinesPreview(activity, content, if (demo) demoTasks else state.optJSONArray("tasks"), if (demo) null else state.optJSONObject("studentServices"))
            snapshot ?: return
            renderPaymentsAlert(activity, content, d, snapshot)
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

        private fun renderPaymentsAlert(activity: MainActivity, content: LinearLayout, display: JSONObject, snapshot: Snapshot) {
            val entry = display.optJSONObject("studentServices")?.optJSONObject("payments") ?: JSONObject()
            val language = Language.currentLocale(activity).language
            val payments = pl.vistula.checker.PaymentSource(display, entry, language).payments ?: snapshot.payments ?: return
            if (!payments.hasOverdue()) return
            val title = if (payments.hasUnknownSettlement()) activity.getString(R.string.payments_settlement_unknown)
                else activity.getString(R.string.home_payments_due, PaymentAmounts.unpaid(payments, language))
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
            val today = now.atZone(UsosClient.ZONE).toLocalDate()
            val remaining = lessons.filter { it.intersects(today) && it.end.toInstant().isAfter(now) }
            val focus = remaining.firstOrNull { !it.tentative() && it.current(now) }
            if (focus != null || snapshot == null) {
                renderCurrentOrConnect(activity, parent, focus, now, details)
            }

            val rest = remaining.filter { it !== focus }
            if (rest.isEmpty()) return
            val title = if (rest.any { it.current(now) }) R.string.design_today else R.string.design_later_today
            sectionLink(activity, parent, title) { openDay(activity, today) }
            val box = UiHelper.card(activity, parent)
            rest.forEachIndexed { index, lesson ->
                if (index > 0) UiHelper.trayDivider(activity, box)
                box.addView(lessonRow(activity, box, lesson, details))
            }
        }

        private fun renderCurrentOrConnect(
            activity: MainActivity, parent: LinearLayout, focus: LessonTime?, now: Instant, details: Consumer<LessonTime>
        ) {
            val view = inflate(activity, R.layout.view_home_focus, parent)
            parent.addView(view)
            view.findViewById<TextView>(R.id.home_title).text =
                focus?.record?.title ?: activity.getString(R.string.dashboard_no_data)
            val caption = view.findViewById<TextView>(R.id.home_caption)
            if (focus != null) {
                caption.setText(R.string.classes_ongoing)
                bindFocusLesson(activity, view, focus, now)
                view.findViewById<View>(R.id.home_hero).apply {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { details.accept(focus) }
                }
            } else {
                caption.visibility = View.GONE
                view.findViewById<TextView>(R.id.home_hint).apply {
                    setText(R.string.refresh_offline)
                    visibility = View.VISIBLE
                }
                view.findViewById<MaterialButton>(R.id.home_focus_action).apply {
                    setText(R.string.btn_connect)
                    visibility = View.VISIBLE
                    setOnClickListener { activity.navigate(Tabs.ACCOUNT) }
                }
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
            activity: MainActivity, parent: LinearLayout, lesson: LessonTime, details: Consumer<LessonTime>
        ): View {
            val row = inflate(activity, R.layout.item_home_lesson, parent)
            row.findViewById<TextView>(R.id.home_lesson_title).text = lesson.record.title
            row.findViewById<TextView>(R.id.home_lesson_time).text = lessonText(activity).row(lesson)
            row.setOnClickListener { details.accept(lesson) }
            return row
        }

        private fun renderWeek(activity: MainActivity, parent: LinearLayout, snapshot: Snapshot?, lessons: List<LessonTime>, state: JSONObject, demo: Boolean, demoTasks: JSONArray?) {
            val lang = Language.currentLocale(activity).language
            val feed = pl.vistula.checker.core.NotificationCenter.build(state, snapshot, lang, demo, LocalDate.now(UsosClient.ZONE), if (demo) demoTasks else null)
            val unread = feed.unreadPlatonCount
            val badge = feed.badgeCount
            val today = LocalDate.now(UsosClient.ZONE)
            val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            val headerRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val heading = inflate(activity, R.layout.home_date, headerRow) as TextView
            val date = today.format(DateTimeFormatter.ofPattern("EEE, d MMM", Language.currentLocale(activity)))
            heading.id = R.id.home_open_schedule
            heading.text = activity.getString(R.string.home_today_date, date)
            heading.setOnClickListener { openDay(activity, today) }
            headerRow.addView(heading, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiHelper.dp(activity, 8)
            })
            val bell = inflate(activity, R.layout.home_platon_bell, headerRow) as MaterialButton
            val news = activity.getString(R.string.tool_news_title)
            val platon = when {
                unread > 0 -> activity.getString(R.string.home_platon_unread, unread)
                feed.totalPlatonCount > 0 -> activity.getString(R.string.tasks_platon_messages_menu)
                else -> null
            }
            if (badge > 0) {
                bell.iconPadding = UiHelper.dp(activity, 4)
                bell.text = if (badge > 99) "99+" else badge.toString()
            }
            bell.contentDescription = listOfNotNull(
                activity.getString(R.string.notifications_center_title), badge.takeIf { it > 0 }, news, platon
            ).joinToString(", ")
            bell.setOnClickListener {
                val visible = if (demo) {
                    val demoState = activity.noticeState(pl.vistula.checker.DemoStudentServices.data())
                    feed.copy(notices = pl.vistula.checker.core.UsosNotices.list(demoState, lang, true).filterNot { it.read })
                } else feed
                NotificationsCenterSheet.show(activity, visible)
            }
            headerRow.addView(bell)
            parent.addView(headerRow)
            if (snapshot == null) return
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

        private class Deadline(
            val title: String,
            val due: LocalDate?,
            val time: java.time.LocalTime? = null,
            val open: () -> Unit
        )

        /** Exam registration closing dates come from the cached exams service; past ones are not deadlines any more. */
        private fun examDeadlines(activity: MainActivity, services: JSONObject?, today: LocalDate): List<Deadline> {
            val exams = services?.optJSONObject("exams")?.optJSONObject("data")?.optJSONArray("exams") ?: return emptyList()
            val result = ArrayList<Deadline>()
            for (i in 0 until exams.length()) {
                val exam = exams.optJSONObject(i) ?: continue
                val due = runCatching { LocalDate.parse(exam.optString("registration_end").take(10)) }.getOrNull() ?: continue
                if (due.isBefore(today)) continue
                val course = pl.vistula.checker.core.ApiLanguage.text(
                    exam.opt("course_name"),
                    Language.currentLocale(activity).language
                ).ifEmpty { exam.optString("code") }
                result.add(Deadline(activity.getString(R.string.deadline_exam_registration, course), due) { activity.navigate(Tabs.EXAMS) })
            }
            return result
        }

        @Throws(JSONException::class)
        private fun renderDeadlinesPreview(activity: MainActivity, content: LinearLayout, rows: JSONArray?, services: JSONObject?) {
            val today = LocalDate.now(UsosClient.ZONE)
            val all = ArrayList<Deadline>()
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    if (!row.optBoolean("done")) {
                        all.add(Deadline(row.optString("title"), TaskTools.dueDate(row), TaskTools.dueTime(row)) {
                            activity.openTasks(TasksUiState.FILTER_ALL)
                        })
                    }
                }
            }
            all.addAll(examDeadlines(activity, services, today))
            if (all.isEmpty()) return
            // Dated items first, soonest on top; items without a date stay last.
            val open = all.sortedWith(compareBy<Deadline> { it.due == null }.thenBy { it.due }
                .thenBy { it.time ?: java.time.LocalTime.MAX })
            sectionLink(activity, content, R.string.deadlines_upcoming) { activity.openTasks(TasksUiState.FILTER_ALL) }
            val box = UiHelper.card(activity, content)
            open.take(3).forEachIndexed { index, deadline ->
                if (index > 0) UiHelper.trayDivider(activity, box)
                val due = deadline.due
                val item = inflate(activity, R.layout.item_home_deadline, box)
                item.findViewById<TextView>(R.id.home_deadline_title).text = deadline.title
                item.findViewById<TextView>(R.id.home_deadline_due).apply {
                    if (due == null) {
                        setText(R.string.tasks_undated)
                    } else {
                        val days = java.time.temporal.ChronoUnit.DAYS.between(today, due).toInt()
                        val countdown = when {
                            days < 0 -> activity.resources.getQuantityString(R.plurals.deadline_overdue_days, -days, -days)
                            days == 0 -> activity.getString(R.string.tasks_chip_today)
                            days == 1 -> activity.getString(R.string.deadline_tomorrow)
                            else -> activity.resources.getQuantityString(R.plurals.deadline_in_days, days, days)
                        }
                        val date = listOfNotNull(due.format(DUE_DATE), deadline.time?.toString()).joinToString(" ")
                        text = activity.getString(R.string.deadline_line, countdown, date)
                        when {
                            days < 0 -> setTone(Tone.ERROR)
                            days <= 2 -> setTone(Tone.WARNING)
                        }
                    }
                }
                item.setOnClickListener { deadline.open() }
                box.addView(item)
            }
            val openTasks = UiHelper.button(activity, activity.getString(R.string.home_open_tasks), { activity.openTasks(TasksUiState.FILTER_ALL) }, false)
            box.addView(openTasks)
            (openTasks.layoutParams as? LinearLayout.LayoutParams)?.topMargin = UiHelper.dp(activity, 8)
        }
    }
}
