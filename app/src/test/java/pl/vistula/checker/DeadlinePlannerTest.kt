package pl.vistula.checker

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import pl.vistula.checker.core.PaymentInfo

class DeadlinePlannerTest {
    private val today = LocalDate.of(2026, 12, 30)
    private fun installment(id: String, days: Long, status: String = "due", amount: Double = 20.0, paid: String = "") =
        PaymentInfo.Installment(id, id, amount, "PLN", today.plusDays(days).toString(), status, paid)

    private fun state(vararg items: PaymentInfo.Installment) = JSONObject()
        .put("token", "fixture").put("scopes", "grades|payments").put("successAt", 100)
        .put("snapshot", JSONObject().put("payments", PaymentInfo(emptyList(), items.toList()).json()))

    @Test fun remindersRespectIndividualOptOutAndShowEarliestTimeFirst() {
        val tasks = JSONArray()
        for (time in listOf("", "17:15", "08:00", "06:00")) {
            tasks.put(JSONObject().put("due", today.toString()).put("dueTime", time)
                .put("reminderEnabled", time != "06:00"))
        }
        assertEquals(listOf("08:00", "17:15", null), DeadlinePlanner.tasks(tasks, today).map { it.time?.toString() })
    }

    @Test fun openTasksIncludeOverdueAndThreeDaysAheadAcrossNewYear() {
        val tasks = JSONArray().put("invalid")
        for (day in -1L..4L) tasks.put(JSONObject().put("due", today.plusDays(day)).put("title", "Task $day"))
        tasks.put(JSONObject().put("due", today).put("done", true))
        tasks.put(JSONObject().put("due", "invalid"))
        assertEquals(listOf(0L, 1L, 2L, 3L, -1L), DeadlinePlanner.tasks(tasks, today).map { it.days })
    }

    @Test fun paymentsExcludeSettledCancelledZeroMalformedAndOutsideWindow() {
        val state = state(installment("future", 4), installment("past", -1), installment("today", 0),
            installment("paid", 2, "paid"), installment("cancelled", 1, "cancelled"),
            installment("zero", 1, amount = 0.0), installment("settled", 2, paid = "2026-12-29"),
            installment("plan:rata:1", 3, "scheduled"), installment("bad", 1))
        state.getJSONObject("snapshot").getJSONObject("payments").getJSONArray("installments")
            .getJSONObject(8).put("deadline", "invalid")
        val results = DeadlinePlanner.payments(state, "en", today)
        assertEquals(listOf("today", "plan:rata:1"), results.map { it.installment.id })
        assertTrue(results.last().installment.isSettlementUnknown())
        assertTrue(DeadlinePlanner.payments(state.put("scopes", "grades"), "en", today).isEmpty())
    }

    @Test fun newerPaymentRefreshSupersedesSnapshotAndOlderOneDoesNot() {
        val state = state(installment("fee", 1))
        val settled = PaymentInfo(emptyList(), listOf(installment("fee", 1, "paid"))).json()
        val entry = JSONObject().put("fetchedAt", 101).put("data", JSONObject().put("en", settled))
        state.put("studentServices", JSONObject().put("payments", entry))
        assertTrue(DeadlinePlanner.payments(state, "en", today).isEmpty())
        entry.put("fetchedAt", 99)
        assertEquals(1, DeadlinePlanner.payments(state, "en", today).size)
    }
}
