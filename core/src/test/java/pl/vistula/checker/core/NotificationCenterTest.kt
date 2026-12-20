package pl.vistula.checker.core

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCenterTest {
    @Test
    fun aggregatesPlatonAlertsChangesAndNewsAndSuppressesDemoUnread() {
        val today = LocalDate.of(2026, 12, 20)
        val state = JSONObject()
            .put("platonMessages", JSONArray()
                .put(JSONObject().put("id", "1").put("sender", "Prof").put("subject", "Lab").put("date", "2026-12-20").put("unread", true))
                .put(JSONObject().put("id", "2").put("sender", "Dean").put("subject", "Info").put("date", "2026-12-19").put("unread", true))
                .put(JSONObject().put("id", "3").put("sender", "Old").put("subject", "Done").put("date", "2026-12-01").put("unread", false))
            )
            .put("tasks", JSONArray()
                .put(JSONObject().put("id", "t1").put("title", "Essay").put("due", "2026-12-21").put("done", false))
                .put(JSONObject().put("id", "t2").put("title", "Later").put("due", "2027-01-10").put("done", false))
            )
            .put("history", JSONArray()
                .put(JSONObject().put("kind", "ocena").put("action", "Dodano").put("title", "Math").put("after", "5.0").put("at", 1000L))
            )

        val live = NotificationCenter.build(state, null, "en", demo = false, today = today)
        assertEquals(2, live.unreadPlatonCount)
        assertEquals(3, live.totalPlatonCount)
        assertEquals(1, live.alerts.size)
        assertEquals("task", live.alerts.first().kind)
        assertEquals("Due tomorrow", live.alerts.first().subtitle)
        assertEquals(1, live.recentChanges.size)
        assertEquals(3, live.badgeCount)

        val demo = NotificationCenter.build(state, null, "en", demo = true, today = today)
        assertEquals(0, demo.unreadPlatonCount)
        assertEquals(0, demo.totalPlatonCount)
        assertEquals(0, demo.badgeCount)
    }

    @Test
    fun reportsAllCaughtUpWhenEmpty() {
        val feed = NotificationCenter.build(JSONObject(), null, "pl", demo = false, today = LocalDate.of(2026, 12, 20))
        assertTrue(feed.isAllCaughtUp)
        assertEquals(0, feed.badgeCount)
    }
}
