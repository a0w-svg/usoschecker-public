package pl.vistula.checker.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject
import pl.vistula.checker.Demo
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.Repository
import pl.vistula.checker.SyncWorker
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.AcademicTerm
import pl.vistula.checker.core.GradeSemesters
import pl.vistula.checker.core.LessonTime
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.core.WidgetTickPlanner
import pl.vistula.checker.ui.Language

class TodayScheduleWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        val ids = appWidgetIds.copyOf()
        val work = Runnable {
            try {
                updateBatch(app, appWidgetManager, ids)
            } finally {
                pending?.finish()
            }
        }
        if (pending != null) WIDGET_IO.execute(work) else work.run()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelNextTick(context.applicationContext)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> SyncWorker.refreshFromWidget(context)
            ACTION_TICK -> {
                val pending = goAsync()
                val app = context.applicationContext
                val work = Runnable {
                    try {
                        val manager = AppWidgetManager.getInstance(app)
                        val ids = manager?.getAppWidgetIds(ComponentName(app, TodayScheduleWidget::class.java))
                        if (manager != null && ids != null && ids.isNotEmpty()) {
                            updateBatch(app, manager, ids)
                        } else {
                            cancelNextTick(app)
                        }
                    } finally {
                        pending?.finish()
                    }
                }
                if (pending != null) WIDGET_IO.execute(work) else work.run()
            }
        }
    }

    companion object {
        const val ACTION_REFRESH: String = "pl.vistula.checker.widget.REFRESH_TODAY_SCHEDULE"
        const val ACTION_TICK: String = "pl.vistula.checker.widget.TICK_TODAY_SCHEDULE"
        private const val TICK_REQUEST_CODE = 103
        private val WIDGET_IO = java.util.concurrent.Executors.newSingleThreadExecutor()

        private fun readStateAndSnapshot(context: Context): Triple<JSONObject, Snapshot?, Boolean> {
            var storageError = false
            val state: JSONObject = try {
                Repository(context).read()
            } catch (_: pl.vistula.checker.VaultUnreadableException) {
                storageError = true
                JSONObject()
            } catch (_: Exception) {
                storageError = true
                JSONObject()
            }
            val raw = state.optJSONObject("snapshot")
            val snapshot = if (!storageError && raw != null) {
                try {
                    Snapshot.from(raw)
                } catch (e: Exception) {
                    pl.vistula.checker.Diagnostics.swallowed("TodayScheduleWidget", e)
                    null
                }
            } else null
            return Triple(state, snapshot, storageError)
        }

        private fun tickIntent(context: Context): PendingIntent {
            val intent = Intent(context, TodayScheduleWidget::class.java).setAction(ACTION_TICK)
            return PendingIntent.getBroadcast(
                context,
                TICK_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        @JvmStatic
        fun scheduleNextTick(context: Context, snapshot: Snapshot? = null) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, TodayScheduleWidget::class.java))
            if (ids == null || ids.isEmpty()) {
                cancelNextTick(context)
                return
            }
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val effectiveSnapshot = snapshot ?: readStateAndSnapshot(context).second
            val boundary = WidgetTickPlanner.nextBoundary(effectiveSnapshot, Instant.now(), UsosClient.ZONE) ?: return
            try {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC, boundary.toEpochMilli(), tickIntent(context))
            } catch (e: Exception) {
                pl.vistula.checker.Diagnostics.swallowed("TodayScheduleWidget/tick", e)
            }
        }

        @JvmStatic
        fun cancelNextTick(context: Context) {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            try {
                alarm.cancel(tickIntent(context))
            } catch (_: Exception) {
            }
        }

        private fun updateBatch(context: Context, manager: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val (state, snapshot, storageError) = readStateAndSnapshot(context)
            for (id in ids) updateWidget(context, manager, id, state, snapshot, storageError)
            scheduleNextTick(context, snapshot)
        }

        @JvmStatic
        fun updateAll(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app) ?: return
            val component = ComponentName(app, TodayScheduleWidget::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids != null && ids.isNotEmpty()) {
                WIDGET_IO.execute { updateBatch(app, manager, ids) }
            } else {
                cancelNextTick(app)
            }
        }

        @JvmStatic
        fun updateWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val (state, snapshot, storageError) = readStateAndSnapshot(context)
            updateWidget(context, manager, appWidgetId, state, snapshot, storageError)
        }

        private fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            state: JSONObject,
            snapshot: Snapshot?,
            storageError: Boolean
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_today_schedule)

            // Click root -> open timetable in MainActivity (tab 5)
            val openApp = Intent(context, MainActivity::class.java)
                .putExtra("tab", 5)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(
                context,
                101,
                openApp,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)

            // Click refresh button -> broadcast ACTION_REFRESH
            val refreshIntent = Intent(context, TodayScheduleWidget::class.java).setAction(ACTION_REFRESH)
            val refreshPi = PendingIntent.getBroadcast(
                context,
                102,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh_button, refreshPi)

            val textContext = Language.localizedContext(context)
            val today = LocalDate.now(UsosClient.ZONE)
            val widgetLocale: Locale = Language.currentLocale(context)
            views.setTextViewText(R.id.widget_date_text, today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", widgetLocale)))
            val token = state.optString("token")
            val demo = token == "demo"
            if (storageError || token.isEmpty()) {
                views.setTextViewText(R.id.widget_term_text, textContext.getString(R.string.app_full_university_name))
                views.setViewVisibility(R.id.widget_lesson_card, View.VISIBLE)
                views.setViewVisibility(R.id.widget_empty_text, View.GONE)
                views.setTextViewText(R.id.widget_lesson_status, "")
                views.setTextViewText(R.id.widget_lesson_time, "—")
                views.setTextViewText(R.id.widget_lesson_title, textContext.getString(if (storageError) R.string.widget_storage_error else R.string.widget_connect_prompt))
                views.setTextViewText(R.id.widget_lesson_room, "")
                views.setTextViewText(R.id.widget_lesson_extra, "")
                manager.updateAppWidget(appWidgetId, views)
                return
            }

            // Academic term info
            if (snapshot != null && snapshot.terms.isNotEmpty()) {
                var active: AcademicTerm? = null
                for (t in snapshot.terms.values) {
                    if (t.isCurrent(today)) {
                        active = t
                        break
                    }
                }
                if (active != null) {
                    views.setTextViewText(R.id.widget_term_text, active.name)
                } else {
                    val latestId = GradeSemesters.ordered(snapshot, today).firstOrNull()
                    val latest = latestId?.let { snapshot.terms[it] } ?: snapshot.terms.values.last()
                    views.setTextViewText(R.id.widget_term_text, latest.name)
                }
            } else {
                views.setTextViewText(R.id.widget_term_text, textContext.getString(R.string.app_full_university_name))
            }

            if (snapshot == null || snapshot.records.isEmpty()) {
                views.setViewVisibility(R.id.widget_lesson_card, View.GONE)
                views.setViewVisibility(R.id.widget_empty_text, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_empty_text,
                    if (demo) textContext.getString(R.string.widget_empty_demo) else textContext.getString(R.string.widget_empty_connect)
                )
                manager.updateAppWidget(appWidgetId, views)
                return
            }

            val now = Instant.now()
            val todayLessons = ArrayList<LessonTime>()
            var current: LessonTime? = null
            var next: LessonTime? = null

            for (r in snapshot.records.values) {
                if (r.kind != "plan") continue
                val lt = runCatching { LessonTime.of(r) }.getOrNull() ?: continue
                if (lt.intersects(today)) {
                    todayLessons.add(lt)
                    if (!lt.tentative() && lt.contains(now)) {
                        current = lt
                    } else if (!lt.tentative() && lt.start.toInstant().isAfter(now) && (next == null || lt.start.isBefore(next.start))) {
                        next = lt
                    }
                }
            }

            var highlight = current ?: next
            var isFutureUpcoming = false
            if (highlight == null && todayLessons.isNotEmpty()) {
                todayLessons.sortBy { it.start }
                highlight = todayLessons[todayLessons.size - 1]
            } else if (highlight == null) {
                var nearestFuture: LessonTime? = null
                for (r in snapshot.records.values) {
                    if (r.kind != "plan") continue
                    val lt = runCatching { LessonTime.of(r) }.getOrNull() ?: continue
                    if (!lt.tentative() && lt.start.toInstant().isAfter(now)) {
                        if (nearestFuture == null || lt.start.isBefore(nearestFuture.start)) {
                            nearestFuture = lt
                        }
                    }
                }
                if (nearestFuture != null) {
                    highlight = nearestFuture
                    isFutureUpcoming = true
                }
            }

            if (highlight != null) {
                views.setViewVisibility(R.id.widget_lesson_card, View.VISIBLE)
                views.setViewVisibility(R.id.widget_empty_text, View.GONE)

                val isCurrent = !highlight.tentative() && highlight.contains(now)
                if (isFutureUpcoming) {
                    val dayStr = highlight.start.toLocalDate()
                        .format(DateTimeFormatter.ofPattern("EEE, d.MM", widgetLocale))
                        .uppercase(widgetLocale)
                    views.setTextViewText(R.id.widget_lesson_status, textContext.getString(R.string.widget_status_next, dayStr))
                } else {
                    views.setTextViewText(
                        R.id.widget_lesson_status,
                        if (isCurrent) {
                            textContext.getString(R.string.widget_status_ongoing)
                        } else if (highlight.start.toInstant().isAfter(now)) {
                            textContext.getString(R.string.widget_status_upcoming_today)
                        } else {
                            textContext.getString(R.string.widget_status_ended_today)
                        }
                    )
                }

                val timeStr = highlight.start.toLocalTime().toString().substring(0, 5) +
                    " – " +
                    highlight.end.toLocalTime().toString().substring(0, 5)
                views.setTextViewText(R.id.widget_lesson_time, timeStr)
                views.setTextViewText(R.id.widget_lesson_title, highlight.record.title)

                val room = highlight.record.optMeta("room")
                val building = highlight.record.optMeta("building")
                var location = (if (room.isNotEmpty()) textContext.getString(R.string.lesson_room_label, room) else "") +
                    (if (building.isNotEmpty()) (if (room.isNotEmpty()) " · " else "") + building else "")
                if (location.isEmpty()) location = "Vistula"
                views.setTextViewText(R.id.widget_lesson_room, location)

                val lecturers = highlight.record.optMeta("lecturers")
                if (isFutureUpcoming) {
                    views.setTextViewText(
                        R.id.widget_lesson_extra,
                        lecturers.ifEmpty { textContext.getString(R.string.widget_extra_day_off) }
                    )
                } else {
                    views.setTextViewText(
                        R.id.widget_lesson_extra,
                        lecturers.ifEmpty { textContext.getString(R.string.widget_extra_today_classes, todayLessons.size) }
                    )
                }
            } else {
                views.setViewVisibility(R.id.widget_lesson_card, View.GONE)
                views.setViewVisibility(R.id.widget_empty_text, View.VISIBLE)
                views.setTextViewText(R.id.widget_empty_text, textContext.getString(R.string.widget_empty_no_more))
            }

            manager.updateAppWidget(appWidgetId, views)
        }
    }
}

