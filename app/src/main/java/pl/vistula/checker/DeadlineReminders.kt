package pl.vistula.checker

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.json.JSONObject
import pl.vistula.checker.core.ApiLanguage
import pl.vistula.checker.core.PaymentAmounts
import pl.vistula.checker.ui.Language
import pl.vistula.checker.ui.Tabs

internal object DeadlineReminders {
    enum class Kind(val key: String, val id: Int, val tab: Int, val title: Int) {
        TASKS("taskDeadlines", 3002, Tabs.TASKS, R.string.notification_tasks_title),
        PAYMENTS("paymentDeadlines", 3006, Tabs.PAYMENTS, R.string.notification_payments_title)
    }

    fun check(context: Context) {
        synchronized(Repository.LOCK) {
            if (!ClassReminderReceiver.canNotify(context)) return
            val state = Repository(context).read()
            deliver(context, state, LocalDate.now(UsosClient.ZONE))
        }
    }

    internal fun deliver(context: Context, state: JSONObject, today: LocalDate) {
        val prefs = context.getSharedPreferences(StudentPrefs.NAME, Context.MODE_PRIVATE)
        val text = Language.localizedContext(context)
        val language = ApiLanguage.normalize(Language.currentLocale(context).language)
        val manager = NotificationManagerCompat.from(context)
        NotificationHelper.createChannels(context)
        if (!ClassReminderReceiver.canNotify(context)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        for (kind in Kind.entries) {
            val lines = if (!prefs.getBoolean(kind.key, true)) emptyList() else when (kind) {
                Kind.TASKS -> taskLines(text, DeadlinePlanner.tasks(state.optJSONArray("tasks"), today))
                Kind.PAYMENTS -> DeadlinePlanner.payments(state, language, today).map { payment ->
                    val item = payment.installment
                    val amount = PaymentAmounts.format(item.amount, item.currency, language)
                    val date = payment.date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                    listOf(date, amount, item.name, if (item.isSettlementUnknown()) text.getString(R.string.payment_status_unknown) else "")
                        .filter { it.isNotBlank() }.joinToString(" · ")
                }
            }
            val key = kind.key + ".last"
            val previous = prefs.getString(key, null)
            if (lines.isEmpty()) {
                manager.cancel(kind.id)
                if (previous != null) prefs.edit { remove(key) }
                continue
            }
            // Store only a fingerprint. Edits update the same notification silently during the day.
            val body = lines.joinToString("\n")
            val signature = UUID.nameUUIDFromBytes((state.optString("accountSession") + "\n" + body).toByteArray())
            val stamp = "$today/$signature"
            if (previous == stamp) continue
            val open = Intent(context, MainActivity::class.java).putExtra("tab", kind.tab)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending = PendingIntent.getActivity(context, kind.id, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val channel = NotificationHelper.CHANNEL_REMINDERS
            val notification = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(text.getString(kind.title))
                .setContentText(lines.first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(NotificationHelper.publicVersion(context, channel))
                .setContentIntent(pending)
                .setSilent(previous?.startsWith("$today/") == true)
                .setAutoCancel(true)
                .build()
            try {
                manager.notify(kind.id, notification)
                prefs.edit { putString(key, stamp) }
            } catch (_: SecurityException) {
                // Permission changed while building the notification. Retry on the next check.
            }
        }
    }

    private fun taskLines(text: Context, tasks: List<DeadlinePlanner.Task>): List<String> {
        if (tasks.isEmpty()) return emptyList()
        val counts = tasks.groupingBy { it.days.coerceAtLeast(-1) }.eachCount()
        val summary = buildList {
            counts[0L]?.let { add(text.getString(R.string.notification_tasks_today, it)) }
            counts[1L]?.let { add(text.getString(R.string.notification_tasks_tomorrow, it)) }
            for (day in 2..DeadlinePlanner.DAYS) {
                val count = counts[day.toLong()] ?: continue
                add(text.resources.getQuantityString(R.plurals.deadline_in_days, day, day) + ": " + count)
            }
            counts[-1L]?.let { add(text.getString(R.string.notification_tasks_overdue, it)) }
        }
        return listOf(summary.joinToString(" · ")) + tasks.take(5).map { task ->
            val days = task.days.toInt()
            val due = when {
                days < 0 -> text.resources.getQuantityString(R.plurals.deadline_overdue_days, -days, -days)
                days == 0 -> text.getString(R.string.tasks_chip_today)
                days == 1 -> text.getString(R.string.deadline_tomorrow)
                else -> text.resources.getQuantityString(R.plurals.deadline_in_days, days, days)
            }
            text.getString(R.string.deadline_line, task.time?.let { "$due · $it" } ?: due, task.title)
        }
    }
}
