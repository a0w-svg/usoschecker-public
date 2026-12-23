package pl.vistula.checker.core

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCenterTest {
    @Test fun cachedUsosNoticesAndFailedMailRespectScopesDemoAndReadState() {
        val notices = JSONObject()
            .put("notifications", JSONArray().put(JSONObject().put("id", "1").put("summary", "Event")))
            .put("statements", JSONArray().put(JSONObject().put("id", "1").put("subject", "Statement")))
        val messages = JSONArray().put(JSONObject().put("status", "sent")).put(JSONObject().put("status", "error"))
        val state = JSONObject().put("scopes", "events|mailclient").put("studentServices", JSONObject()
            .put("statements", JSONObject().put("data", notices))
            .put("usosmail", JSONObject().put("data", JSONObject().put("messages", messages))))
        fun feed() = NotificationCenter.build(state, null, "en", false)
        assertEquals(3, feed().badgeCount)
        assertEquals(1, feed().failedMail)
        val keys = feed().notices.map { it.key }.toSet()
        assertEquals(2, keys.size)
        UsosNotices.mark(state, keys, true)
        assertEquals(1, feed().badgeCount)
        assertTrue(feed().notices.isEmpty())
        assertTrue(!state.getJSONArray(UsosNotices.READ).toString().contains("Event"))
        UsosNotices.mark(state, keys, false)
        assertEquals(3, feed().badgeCount)
        assertTrue(NotificationCenter.build(state, null, "en", true).notices.isEmpty())
        state.put("scopes", "studies")
        assertEquals(1, feed().badgeCount)
        assertEquals("Statement", feed().notices.single().title)
    }

    @Test fun mutedDeadlinesStayOutOfTheBadgeAndTimedTasksShowTheirTime() {
        val today = LocalDate.of(2026, 12, 21)
        val rows = JSONArray()
            .put(JSONObject().put("title", "Muted").put("due", today.toString()).put("reminderEnabled", false))
            .put(JSONObject().put("title", "Essay").put("due", today.toString()).put("dueTime", "12:45"))
        val feed = NotificationCenter.build(JSONObject().put("tasks", rows), null, "en", false, today)
        assertEquals(1, feed.badgeCount)
        assertTrue(feed.alerts.single().subtitle.contains("12:45"))
    }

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
    fun readsRealServiceCacheShapesForPaymentsCardsNewsAndExams() {
        val today = LocalDate.of(2026, 12, 20)
        val payInfo = JSONObject()
            .put("settlementModelVersion", 1)
            .put("accounts", JSONArray())
            .put("installments", JSONArray().put(
                JSONObject()
                    .put("name", "Tuition #1")
                    .put("amount", 1500.0)
                    .put("currency", "PLN")
                    .put("deadline", "2026-12-22")
                    .put("status", "due")
            ))
        val services = JSONObject()
            .put("payments", JSONObject()
                .put("fetchedAt", 2000L)
                .put("data", JSONObject().put("en", payInfo).put("pl", payInfo)))
            .put("physicalCards", JSONObject()
                .put("data", JSONArray().put(
                    JSONObject().put("id", "c1").put("expiration_date", "2026-12-25")
                )))
            .put("mcard", JSONObject()
                .put("data", JSONObject().put("latest_order",
                    JSONObject().put("id", "m1").put("expiration_date", "2027-01-05")
                )))
            .put("exams", JSONObject()
                .put("data", JSONObject().put("exams", JSONArray().put(
                    JSONObject().put("course_name", JSONObject().put("en", "Algorithms")).put("registration_end", "2026-12-22")
                ))))
            .put("news", JSONObject()
                .put("data", JSONObject()
                    .put("en", JSONArray().put(
                        JSONObject().put("title", "Winter Break").put("date", "2026-12-18").put("source", "Vistula")
                    ))))
        val state = JSONObject().put("successAt", 1000L).put("studentServices", services)
        val feed = NotificationCenter.build(state, null, "en", demo = false, today = today)
        assertEquals(4, feed.alerts.size)
        assertTrue(feed.alerts.any { it.kind == "payment" && it.title == "Tuition #1" && it.destination == "payments" })
        assertTrue(feed.alerts.any { it.kind == "card" && it.title == "Student ID" && it.destination == "cards" })
        assertTrue(feed.alerts.any { it.kind == "card" && it.title == "Mobile student ID" && it.destination == "cards" })
        val examAlert = feed.alerts.first { it.kind == "exam" }
        assertEquals("Algorithms", examAlert.title)
        assertEquals("exams", examAlert.destination)
        assertEquals(1, feed.latestNews.size)
        assertEquals("Winter Break", feed.latestNews.first().title)
    }

    @Test
    fun reportsAllCaughtUpWhenEmpty() {
        val feed = NotificationCenter.build(JSONObject(), null, "pl", demo = false, today = LocalDate.of(2026, 12, 20))
        assertTrue(feed.isAllCaughtUp)
        assertEquals(0, feed.badgeCount)
    }
}
