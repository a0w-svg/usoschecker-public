package pl.vistula.checker

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import pl.vistula.checker.core.PaymentInfo

@RunWith(AndroidJUnit4::class)
class DeadlineNotificationTest {
    @Test fun bothKindsArePrivateDeduplicatedAndIndependentlyDisabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        Assume.assumeTrue(context.packageName.endsWith(".qa"))
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences(StudentPrefs.NAME, Context.MODE_PRIVATE)
        val today = LocalDate.of(2026, 12, 30)
        val payment = PaymentInfo.Installment("fee", "Tuition", 200.0, "PLN", "2027-01-02", "due", "")
        val tasks = JSONArray().put(JSONObject().put("title", "Essay").put("due", "2026-12-31"))
        val state = JSONObject().put("token", "fixture").put("tasks", tasks)
            .put("snapshot", JSONObject().put("payments", PaymentInfo(emptyList(), listOf(payment)).json()))
        val kinds = DeadlineReminders.Kind.entries
        val previous = prefs.all
        fun awaitIds(vararg ids: Int) {
            repeat(100) {
                val active = manager.activeNotifications.map { it.id }.filter { id -> kinds.any { it.id == id } }
                if (active.toSet() == ids.toSet()) return
                Thread.sleep(30)
            }
            fail("Unexpected set of deadline notifications")
        }
        try {
            kinds.forEach { prefs.edit().putBoolean(it.key, true).remove(it.key + ".last").commit() }
            DeadlineReminders.deliver(context, state, today)
            awaitIds(3002, 3006)
            val posted = manager.activeNotifications.associateBy { it.id }
            for ((id, title) in mapOf(3002 to "Essay", 3006 to "Tuition")) {
                val n = posted.getValue(id).notification
                assertTrue(n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().contains(title))
                assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
                assertFalse(n.publicVersion.extras.toString().contains(title))
                assertNotNull(n.contentIntent)
            }
            assertNotEquals(posted.getValue(3002).notification.contentIntent, posted.getValue(3006).notification.contentIntent)
            manager.cancel(3002)
            awaitIds(3006)
            DeadlineReminders.deliver(context, state, today)
            Thread.sleep(250)
            awaitIds(3006)
            prefs.edit().putBoolean(DeadlineReminders.Kind.PAYMENTS.key, false).commit()
            DeadlineReminders.deliver(context, state, today.plusDays(1))
            awaitIds(3002)
            tasks.getJSONObject(0).put("done", true)
            DeadlineReminders.deliver(context, state, today.plusDays(1))
            awaitIds()
        } finally {
            for (kind in kinds) {
                manager.cancel(kind.id)
                val editor = prefs.edit().remove(kind.key).remove(kind.key + ".last")
                (previous[kind.key] as? Boolean)?.let { editor.putBoolean(kind.key, it) }
                editor.putString(kind.key + ".last", previous[kind.key + ".last"] as? String).commit()
            }
        }
    }
}
