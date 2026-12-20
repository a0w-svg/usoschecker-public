package pl.vistula.checker.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import java.util.Locale
import org.json.JSONObject
import pl.vistula.checker.Demo
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.Repository
import pl.vistula.checker.SyncWorker
import pl.vistula.checker.core.GradeSummary
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.ui.Language

class QuickStatusWidget : AppWidgetProvider() {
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

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (ACTION_REFRESH == intent.action) {
            SyncWorker.refreshFromWidget(context)
        }
    }

    companion object {
        const val ACTION_REFRESH: String = "pl.vistula.checker.widget.REFRESH_QUICK_STATUS"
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
                    pl.vistula.checker.Diagnostics.swallowed("QuickStatusWidget", e)
                    null
                }
            } else null
            return Triple(state, snapshot, storageError)
        }

        private fun updateBatch(context: Context, manager: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val (state, snapshot, storageError) = readStateAndSnapshot(context)
            for (id in ids) updateWidget(context, manager, id, state, snapshot, storageError)
        }

        @JvmStatic
        fun updateAll(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app) ?: return
            val component = ComponentName(app, QuickStatusWidget::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids != null && ids.isNotEmpty()) {
                WIDGET_IO.execute { updateBatch(app, manager, ids) }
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
            val views = RemoteViews(context.packageName, R.layout.widget_quick_status)

            // Click whole widget -> open Start (tab 0)
            val openHome = Intent(context, MainActivity::class.java)
                .putExtra("tab", 0)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val piHome = PendingIntent.getActivity(
                context,
                201,
                openHome,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_status_root, piHome)

            // Click grades box -> open Oceny (tab 2)
            val openGrades = Intent(context, MainActivity::class.java)
                .putExtra("tab", 2)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val piGrades = PendingIntent.getActivity(
                context,
                202,
                openGrades,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_grades_box, piGrades)

            // Click payments box -> open Płatności (tab 8)
            val openPayments = Intent(context, MainActivity::class.java)
                .putExtra("tab", 8)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val piPayments = PendingIntent.getActivity(
                context,
                203,
                openPayments,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_payments_box, piPayments)

            // Click refresh
            val refreshIntent = Intent(context, QuickStatusWidget::class.java).setAction(ACTION_REFRESH)
            val refreshPi = PendingIntent.getBroadcast(
                context,
                204,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_status_refresh, refreshPi)

            val widgetLocale: Locale = Language.currentLocale(context)
            val textContext = Language.localizedContext(context)
            val token = state.optString("token")
            if (storageError || token.isEmpty()) {
                views.setTextViewText(R.id.widget_status_name, textContext.getString(R.string.widget_status_brand))
                views.setTextViewText(R.id.widget_status_album, textContext.getString(if (storageError) R.string.widget_storage_error else R.string.widget_connect_prompt))
                views.setTextViewText(R.id.widget_status_grade_value, "—")
                views.setTextViewText(R.id.widget_status_grade_sub, "")
                views.setTextViewText(R.id.widget_status_payment_value, "—")
                views.setTextViewText(R.id.widget_status_payment_sub, "")
                manager.updateAppWidget(appWidgetId, views)
                return
            }

            val demo = token == "demo"
            val user = state.optString("user", if (demo) "Jan Kowalski" else "Student USOS")
            views.setTextViewText(R.id.widget_status_name, user)
            val album = state.optString("studentNumber", if (demo) "34589" else "")
            val program = state.optString("programme", state.optString("program", if (demo) "Finanse i Rachunkowość" else ""))
            views.setTextViewText(
                R.id.widget_status_album,
                (if (album.isNotEmpty()) textContext.getString(R.string.cards_student_number, album) else "") +
                    (if (program.isNotEmpty()) (if (album.isNotEmpty()) " · " else "") + program else "")
            )

            // Grade calculation
            if (snapshot != null && snapshot.records.isNotEmpty()) {
                val summary = GradeSummary.of(snapshot.records.values)
                if (!summary.ectsAverage.isNaN()) {
                    views.setTextViewText(R.id.widget_status_grade_value, String.format(widgetLocale, "%.2f", summary.ectsAverage))
                    val sub = if (summary.ectsAverage >= 4.50) {
                        textContext.getString(R.string.widget_grade_sub_stipend, summary.totalEcts)
                    } else {
                        textContext.getString(R.string.widget_grade_sub_weighted, summary.totalEcts)
                    }
                    views.setTextViewText(R.id.widget_status_grade_sub, sub)
                } else if (!summary.average.isNaN()) {
                    views.setTextViewText(R.id.widget_status_grade_value, String.format(widgetLocale, "%.2f", summary.average))
                    views.setTextViewText(R.id.widget_status_grade_sub, textContext.getString(R.string.widget_grade_sub_simple))
                } else {
                    views.setTextViewText(R.id.widget_status_grade_value, "—")
                    views.setTextViewText(R.id.widget_status_grade_sub, textContext.getString(R.string.widget_grade_sub_none))
                }
            } else {
                views.setTextViewText(R.id.widget_status_grade_value, "—")
                views.setTextViewText(R.id.widget_status_grade_sub, textContext.getString(R.string.widget_grade_sub_none))
            }

            // Payments
            val payEntry = state.optJSONObject("studentServices")?.optJSONObject("payments") ?: org.json.JSONObject()
            val p = pl.vistula.checker.PaymentSource(state, payEntry, widgetLocale.language).payments ?: snapshot?.payments
            if (p != null) {
                views.setTextViewText(R.id.widget_status_payment_value, if (p.scopeMissing || p.hasUnknownSettlement()) "—" else pl.vistula.checker.core.PaymentAmounts.unpaid(p, widgetLocale.language))
                when {
                    p.scopeMissing -> views.setTextViewText(R.id.widget_status_payment_sub, textContext.getString(R.string.widget_payment_unavailable))
                    p.hasOverdue() -> views.setTextViewText(R.id.widget_status_payment_sub, textContext.getString(R.string.widget_payment_overdue))
                    p.hasUnknownSettlement() -> views.setTextViewText(R.id.widget_status_payment_sub, textContext.getString(R.string.payment_status_unknown))
                    !p.hasUnpaid() -> views.setTextViewText(R.id.widget_status_payment_sub, textContext.getString(R.string.widget_payment_none))
                    else -> views.setTextViewText(R.id.widget_status_payment_sub, textContext.getString(R.string.widget_payment_to_pay))
                }
            } else {
                views.setTextViewText(R.id.widget_status_payment_value, "—")
                views.setTextViewText(R.id.widget_status_payment_sub, textContext.getString(R.string.widget_payment_unavailable))
            }

            manager.updateAppWidget(appWidgetId, views)
        }
    }
}

