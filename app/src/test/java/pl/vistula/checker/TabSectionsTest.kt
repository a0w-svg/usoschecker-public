package pl.vistula.checker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.vistula.checker.ui.TabSections
import pl.vistula.checker.ui.Tabs

class TabSectionsTest {
    @Test
    fun paymentsRefreshesPaymentsFirst() {
        assertEquals(listOf("payments", "remittances"), TabSections.forTab(Tabs.PAYMENTS, false))
    }

    @Test
    fun lecturerScreenOnlyRefreshesTeachingDataForLecturerAccounts() {
        assertTrue(TabSections.forTab(Tabs.LECTURER, false).isEmpty())
        assertEquals("teaching", TabSections.forTab(Tabs.LECTURER, true).first())
    }

    @Test
    fun screensWithoutRemoteSectionsRefreshNothing() {
        listOf(Tabs.HOME, Tabs.HISTORY, Tabs.GRADES, Tabs.ACCOUNT, Tabs.MORE, Tabs.TASKS).forEach {
            assertTrue(TabSections.forTab(it, true).isEmpty())
        }
    }

    @Test
    fun staffDirectoryAndNewsHaveTheirOwnSection() {
        assertEquals(listOf("staffDirectory"), TabSections.forTab(Tabs.STAFF_DIRECTORY, false))
        assertEquals(listOf("news"), TabSections.forTab(Tabs.NEWS, false))
    }

    @Test
    fun separatedTabsRefreshOnlyTheirOwnServices() {
        assertEquals(listOf("teaching"), TabSections.forTab(Tabs.LECTURER, true))
        assertEquals(listOf("lecturerGroups"), TabSections.forTab(Tabs.LECTURER_GROUPS, true))
        assertEquals(listOf("lecturerTests"), TabSections.forTab(Tabs.LECTURER_TESTS, true))
        assertEquals(listOf("lecturerMeetings"), TabSections.forTab(Tabs.LECTURER_MEETINGS, true))
        assertEquals(listOf("lecturerAttendance"), TabSections.forTab(Tabs.LECTURER_ATTENDANCE, true))
        assertEquals(listOf("lecturerSurveys"), TabSections.forTab(Tabs.LECTURER_SURVEYS, true))
        assertEquals(listOf("lecturerTheses"), TabSections.forTab(Tabs.LECTURER_THESES, true))
        assertEquals(listOf("registrations", "tokenRegistrations"), TabSections.forTab(Tabs.REGISTRATIONS, false))
        assertEquals(listOf("exams"), TabSections.forTab(Tabs.EXAMS, false))
        assertEquals(listOf("programmes"), TabSections.forTab(Tabs.PROGRAMMES, false))
        assertEquals(listOf("usosmail"), TabSections.forTab(Tabs.USOSMAIL, false))
        assertEquals(listOf("surveys"), TabSections.forTab(Tabs.SURVEYS, false))
        assertEquals(listOf("statements"), TabSections.forTab(Tabs.STATEMENTS, false))
        assertEquals(listOf("placementTests"), TabSections.forTab(Tabs.PLACEMENT_TESTS, false))
        assertEquals(listOf("slips"), TabSections.forTab(Tabs.SLIPS, false))
        assertEquals(listOf("academicCalendar"), TabSections.forTab(Tabs.ACADEMIC_CALENDAR, false))
        assertEquals(listOf("campusDirectory"), TabSections.forTab(Tabs.CAMPUS_DIRECTORY, false))
        assertEquals(listOf("guideAndDorms"), TabSections.forTab(Tabs.GUIDE_AND_DORMS, false))
        assertEquals(listOf("mobility"), TabSections.forTab(Tabs.MOBILITY, false))
    }
}
