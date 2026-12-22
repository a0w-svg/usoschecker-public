package pl.vistula.checker

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.core.PaymentInfo
import pl.vistula.checker.core.StudentServices
import pl.vistula.checker.core.TaskTools

/** The payments tab and reminders must agree after a payments-only refresh. */
internal class PaymentSource(display: JSONObject, entry: JSONObject, language: String) {
    private val snapshot = display.optJSONObject("snapshot")
    private val cached = entry.optJSONObject("data")?.optJSONObject(pl.vistula.checker.core.ApiLanguage.normalize(language))
    val useCache = cached != null && (snapshot == null || entry.optLong("fetchedAt") >= display.optLong("successAt"))
    val payments = (if (useCache) cached else snapshot?.optJSONObject("payments"))?.let { PaymentInfo.from(it) }
}

internal object DeadlinePlanner {
    const val DAYS = 3
    data class Task(val title: String, val days: Long, val time: java.time.LocalTime? = null)
    data class Payment(val installment: PaymentInfo.Installment, val date: LocalDate)

    fun tasks(rows: JSONArray?, today: LocalDate): List<Task> {
        if (rows == null) return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            if (row.optBoolean("done") || !row.optBoolean("reminderEnabled", true)) return@mapNotNull null
            val days = TaskTools.daysLeft(row, today) ?: return@mapNotNull null
            if (days > DAYS) return@mapNotNull null
            Task(row.optString("title"), days, TaskTools.dueTime(row))
        }.sortedWith(compareBy<Task> { it.days < 0 }.thenBy { it.days }.thenBy { it.time ?: java.time.LocalTime.MAX })
    }

    fun payments(state: JSONObject, language: String, today: LocalDate): List<Payment> {
        val scopes = state.optString("scopes")
        if (state.optString("token").isEmpty() || (scopes.isNotEmpty() && !StudentServices.hasScope(scopes, "payments"))) {
            return emptyList()
        }
        val entry = state.optJSONObject("studentServices")?.optJSONObject("payments") ?: JSONObject()
        val info = PaymentSource(state, entry, language).payments ?: return emptyList()
        if (info.scopeMissing) return emptyList()
        val end = today.plusDays(DAYS.toLong())
        return info.installments.mapNotNull { item ->
            if (item.isPaid() || item.isCancelled() || item.amount <= 0 || item.paymentDate.isNotBlank()) return@mapNotNull null
            val due = runCatching { LocalDate.parse(item.deadline.take(10)) }.getOrNull() ?: return@mapNotNull null
            if (due in today..end) Payment(item, due) else null
        }.sortedBy { it.date }
    }
}
