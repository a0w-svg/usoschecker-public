package pl.vistula.checker

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.rules.ActivityScenarioRule
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.vistula.checker.ui.UiHelper

@RunWith(AndroidJUnit4::class)
class HomeDashboardRegressionTest {
    @JvmField @Rule val rule = ActivityScenarioRule(MainActivity::class.java)
    private fun main(action: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }
    @Before fun ready() {
        assertTrue(rule.activity.packageName.endsWith(".qa"))
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            var busy = true
            main { busy = rule.activity.findViewById<View>(R.id.progress_text).visibility != View.GONE }
            if (!busy) break
            Thread.sleep(50)
        }
        main { rule.activity.setDemo(true); rule.activity.navigate(0) }
    }
    @Test fun mailSearchAndDemoReadingWorkWithoutLiveCredentials() {
        main { rule.activity.navigate(pl.vistula.checker.ui.Tabs.USOSMAIL) }
        val subject = DemoStudentServices.demoMailMessage("msg-1").getString("subject")
        fun find(text: String): TextView? {
            val result = ArrayList<View>()
            rule.activity.window.decorView.findViewsWithText(result, text, View.FIND_VIEWS_WITH_TEXT)
            return result.filterIsInstance<TextView>().firstOrNull { it.text.toString() == text }
        }
        main {
            assertNotNull(find(subject))
            val search = rule.activity.findViewById<android.widget.EditText>(R.id.field_input)
            search.setText("zzzzzz")
            assertNull(find(subject))
            search.setText("laboratoryjnej")
            assertNotNull(find(subject))
            (find(subject)!!.parent as View).performClick()
        }
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(
            rule.activity.getString(R.string.mail_recipients, 24)
        )).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
            .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
    }

    @Test fun demoNotificationsRememberLocalReadStateAcrossNavigation() {
        val a = rule.activity
        val services = DemoStudentServices.data()
        main {
            a.navigate(pl.vistula.checker.ui.Tabs.STATEMENTS)
            val rows = pl.vistula.checker.core.UsosNotices.list(a.noticeState(services), "en", true)
            assertEquals(2, rows.size)
            a.markNotices(rows.map { it.key }.toSet(), true)
            a.navigate(pl.vistula.checker.ui.Tabs.HOME)
            a.navigate(pl.vistula.checker.ui.Tabs.STATEMENTS)
            assertTrue(pl.vistula.checker.core.UsosNotices.list(a.noticeState(services), "en", true).all { it.read })
        }
    }

    @Test fun changesStayBehindHistoryIconAfterSync() {
        main {
            val activity = rule.activity
            activity.sync()
            activity.navigate(0)
            val history = activity.display().getJSONArray("history")
            assertTrue(history.length() > 0)
            assertNull(activity.findViewById<View>(R.id.history_chip_0))
            val icon = activity.findViewById<View>(R.id.nav_item_history)
            assertTrue(icon.performClick())
            assertTrue(icon.isSelected)
            assertEquals(activity.getString(R.string.history_chip_all, history.length()),
                activity.findViewById<TextView>(R.id.history_chip_0).text.toString())
        }
    }
    @Test fun dayShortcutClearsOldFiltersAndOpensDayMode() {
        main {
            rule.activity.setCalendarQuery("missing-course")
            rule.activity.setCalendarMode("week")
            assertTrue(rule.activity.findViewById<View>(R.id.home_open_schedule).performClick())
            assertEquals("", rule.activity.getCalendarQuery())
            assertEquals("day", rule.activity.getCalendarMode())
            assertTrue(rule.activity.findViewById<View>(R.id.nav_item_plan).isSelected)
        }
    }
    @Test fun bellOpensNotificationsCenter() {
        main {
            val a = rule.activity
            val bell = a.findViewById<TextView>(R.id.home_platon_bell)
            assertTrue(bell.contentDescription.contains(a.getString(R.string.notifications_center_title)))
            assertTrue(bell.performClick())
        }
    }

    @Test fun notificationCardsScrollWithoutHidingCloseButton() {
        lateinit var dialog: com.google.android.material.bottomsheet.BottomSheetDialog
        main {
            val messages = JSONArray()
            repeat(10) { messages.put(JSONObject().put("unread", true).put("subject", "Message $it ".repeat(20))) }
            val feed = pl.vistula.checker.core.NotificationCenter.build(
                JSONObject().put("platonMessages", messages), null, "en", false
            )
            dialog = pl.vistula.checker.ui.NotificationsCenterSheet.show(rule.activity, feed)
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        main {
            try {
                val sheet = dialog.findViewById<ViewGroup>(com.google.android.material.R.id.design_bottom_sheet)!!
                val root = sheet.getChildAt(0) as ViewGroup
                val list = root.getChildAt(1)
                val close = root.getChildAt(2)
                assertEquals(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED, dialog.behavior.state)
                assertTrue(list.height > 0 && list.canScrollVertically(1))
                val headings = ArrayList<View>()
                root.findViewsWithText(headings, rule.activity.getString(R.string.statements_title), View.FIND_VIEWS_WITH_TEXT)
                val heading = headings.single()
                val section = heading.parent as ViewGroup
                assertTrue(heading.width >= section.width / 2)
                assertTrue(section.getChildAt(1).width in 1 until section.width)
                assertTrue(close.bottom <= sheet.height)
                assertTrue(close.performClick())
            } finally {
                dialog.dismiss()
            }
        }
    }

    @Test fun onlyRealUnreadMessagesShowACountOnTheNewsBell() {
        main {
            val a = rule.activity
            val rows = JSONArray().put(JSONObject().put("unread", false))
            val state = JSONObject().put("platonMessages", rows)
            fun dashboard(demo: Boolean) = LinearLayout(a).also {
                pl.vistula.checker.ui.HomeScreenController.render(a, it, a.display(), state, demo, null) {}
            }
            val read = dashboard(false).findViewById<TextView>(R.id.home_platon_bell)
            assertTrue(read.text.isEmpty())
            assertTrue(read.contentDescription.contains(a.getString(R.string.tasks_platon_messages_menu)))
            repeat(2) { rows.put(JSONObject().put("unread", true)) }
            val demoBell = dashboard(true).findViewById<TextView>(R.id.home_platon_bell)
            assertTrue(demoBell.text.isEmpty())
            assertTrue(demoBell.contentDescription.contains(a.getString(R.string.notifications_center_title)))
            val content = dashboard(false)
            val bell = content.findViewById<TextView>(R.id.home_platon_bell)
            assertSame(content.findViewById<View>(R.id.home_open_schedule).parent, bell.parent)
            assertEquals(2, (bell.parent as ViewGroup).childCount)
            assertTrue(content.getChildAt(1) is LinearLayout)
            assertEquals("2", bell.text.toString())
            assertTrue(bell.contentDescription.contains(a.getString(R.string.home_platon_unread, 2)))
            assertTrue(bell.contentDescription.contains(a.getString(R.string.tool_news_title)))
            assertTrue(bell.hasOnClickListeners())
            assertNull(content.findViewById<View>(R.id.home_open_grades))
            assertNull(content.findViewById<View>(R.id.home_open_tasks))
            assertNull(content.findViewById<View>(R.id.home_open_news))
        }
    }
    @Test fun dashboardPreviewNeverWritesTheLiveAccount() {
        val original = Repository(rule.activity).read().toString()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        main {
            if (rule.activity.resources.configuration.fontScale > 1.3f) {
                val nav = rule.activity.findViewById<View>(R.id.bottom_navigation)
                assertTrue("Large-text tabs must scroll instead of squeezing labels", nav.parent is android.widget.HorizontalScrollView)
                assertTrue("Large-text labels need more space than the viewport", nav.width > (nav.parent as View).width)
                fun verifyLabels(view: View) {
                    if (view is TextView && view.isShown && view.text.isNotEmpty()) {
                        assertEquals("Full navigation labels stay on one line", 1, view.lineCount)
                        assertEquals("Navigation labels must not be ellipsized", 0, view.layout.getEllipsisCount(0))
                    }
                    if (view is ViewGroup) for (index in 0 until view.childCount) verifyLabels(view.getChildAt(index))
                }
                verifyLabels(nav)
            }
        }
        instrumentation.uiAutomation.waitForIdle(300, 3000)
        val shot = instrumentation.uiAutomation.takeScreenshot()
        val file = File(rule.activity.getExternalFilesDir(null), "dashboard.png")
        try { FileOutputStream(file).use { assertTrue(shot.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { shot.recycle() }
        instrumentation.uiAutomation.executeShellCommand("cp ${file.absolutePath} /data/local/tmp/usos-home-dashboard.png").use {
            FileInputStream(it.fileDescriptor).use { input -> while (input.read() != -1) { } }
        }
        main { assertTrue(rule.activity.findViewById<View>(R.id.home_open_schedule).performClick()) }
        assertEquals(original, Repository(rule.activity).read().toString())
    }
    @Test fun installmentPreviewIncludesParentCurrencyWhenPlanHasNoUnit() {
        main {
            val a = rule.activity
            a.setDemo(false)
            val language = a.resources.configuration.locales[0].language
            val plan = JSONObject().put("id", "fixture-plan").put("installments",
                JSONArray().put(JSONObject().put("amount", 1250).put("payment_date", "2027-01-15")))
            val payment = JSONObject().put("currency", "PLN").put("description", "Czesne")
                .put("plans", JSONArray().put(plan))
            val data = JSONObject().put(language, pl.vistula.checker.core.PaymentInfo(emptyList(), emptyList()).json())
                .put("details", JSONArray().put(payment))
            val state = JSONObject().put("studentServices", JSONObject().put("payments", JSONObject().put("data", data)))
            val content = LinearLayout(a)
            pl.vistula.checker.ui.PaymentsScreenController.render(a, content, JSONObject(), state, false, null) {}
            val expected = pl.vistula.checker.core.PaymentAmounts.format(1250, "PLN", language)
            fun includes(view: View): Boolean = (view is TextView && view.text.contains(expected)) ||
                (view is ViewGroup && (0 until view.childCount).any { includes(view.getChildAt(it)) })
            assertTrue("Installment must include its currency: $expected", includes(content))
        }
    }

    @Test fun concurrentClassesRemainVisibleInTheNewFocusLayout() {
        main {
            val now = java.time.ZonedDateTime.now(pl.vistula.checker.UsosClient.ZONE)
            val format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            val snapshot = pl.vistula.checker.core.Snapshot(now.toLocalDate().toString(), now.toLocalDate().plusDays(2).toString())
            repeat(2) { index -> snapshot.add(pl.vistula.checker.core.Record(
                "focus-$index", "plan", "Concurrent class $index", "", "", now.toLocalDate().toString(), "",
                now.minusMinutes(10).format(format), now.plusMinutes(50).format(format))) }
            val content = LinearLayout(rule.activity)
            pl.vistula.checker.ui.HomeScreenController.render(rule.activity, content,
                JSONObject().put("snapshot", snapshot.json()), JSONObject(), false, null) { }
            fun texts(view: View): List<String> = (if (view is TextView) listOf(view.text.toString()) else emptyList()) +
                (if (view is ViewGroup) (0 until view.childCount).flatMap { texts(view.getChildAt(it)) } else emptyList())
            assertTrue(texts(content).containsAll(listOf("Concurrent class 0", "Concurrent class 1")))
        }
    }

    @Test fun tentativeClassHasAnHonestLabelInsteadOfACountdown() {
        main {
            val now = java.time.ZonedDateTime.now(pl.vistula.checker.UsosClient.ZONE)
            val format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            val snapshot = pl.vistula.checker.core.Snapshot(now.toLocalDate().toString(), now.toLocalDate().plusDays(3).toString())
            snapshot.add(pl.vistula.checker.core.Record("tentative", "plan", "Tentative fixture", "", "", now.toLocalDate().toString(), "",
                now.minusMinutes(5).format(format), now.plusMinutes(90).format(format), Double.NaN, JSONObject().put("frequency", "other")))
            val content = LinearLayout(rule.activity)
            pl.vistula.checker.ui.HomeScreenController.render(rule.activity, content,
                JSONObject().put("snapshot", snapshot.json()), JSONObject(), false, null) { }
            fun has(view: View): Boolean = (view is TextView && view.text.contains(rule.activity.getString(R.string.design_tentative))) ||
                (view is ViewGroup && (0 until view.childCount).any { has(view.getChildAt(it)) })
            assertNull(content.findViewById<View>(R.id.home_hero))
            assertTrue(has(content))
        }
    }

    @Test fun homeLessonRowWrapsLongTitleAtLargeFontWithoutClippingDetails() {
        main {
            val config = Configuration(rule.activity.resources.configuration)
            config.fontScale = 2f
            val context = ContextThemeWrapper(rule.activity.createConfigurationContext(config), R.style.AppTheme)
            val row = LayoutInflater.from(context).inflate(R.layout.item_home_lesson, null)
            val title = row.findViewById<TextView>(R.id.home_lesson_title)
            val schedule = row.findViewById<TextView>(R.id.home_lesson_time)
            title.text = "Zaawansowane projektowanie zintegrowanych systemów informatycznych " +
                "z laboratorium międzywydziałowym"
            schedule.text = "poniedziałek, 19 października · 09:00 · Sala 315"
            val width = UiHelper.dp(context, 280)
            row.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)

            assertTrue("A long lesson name must wrap at large font sizes", title.lineCount > 1)
            assertTrue("The lesson row must retain a touch target", row.measuredHeight >= UiHelper.dp(context, 48))
            assertTrue("Lesson title and schedule must not overlap", title.bottom <= schedule.top || schedule.bottom <= title.top)
            for (textView in listOf(title, schedule)) {
                assertTrue("Lesson text must remain inside the row", textView.bottom <= row.measuredHeight)
                for (line in 0 until textView.lineCount) {
                    assertEquals("Lesson text must not be ellipsized", 0, textView.layout.getEllipsisCount(line))
                    assertTrue(
                        "Lesson text must not be horizontally clipped",
                        textView.layout.getLineRight(line) <= textView.width - textView.totalPaddingRight + 1
                    )
                }
            }
        }
    }
}
