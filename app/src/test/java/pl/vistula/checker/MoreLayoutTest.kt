package pl.vistula.checker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.vistula.checker.core.AccountRole
import pl.vistula.checker.ui.MoreScreenController
import pl.vistula.checker.ui.Tabs

class MoreLayoutTest {
    private fun destinations(mode: AccountRole.Mode) =
        MoreScreenController.layout(mode).flatMap { group -> group.entries.map { it.destination } }

    @Test
    fun noDestinationIsListedTwiceInAnyMode() {
        AccountRole.Mode.values().forEach { mode ->
            val all = destinations(mode)
            assertEquals("duplicate tool in $mode: $all", all.size, all.toSet().size)
        }
    }

    @Test
    fun everyGroupHasAtLeastOneEntry() {
        AccountRole.Mode.values().forEach { mode ->
            MoreScreenController.layout(mode).forEach { assertTrue(it.entries.isNotEmpty()) }
        }
    }

    @Test
    fun studentSeesStudyToolsButNotLecturerWorkspace() {
        val student = destinations(AccountRole.Mode.STUDENT)
        assertTrue(student.containsAll(listOf(
            Tabs.CARDS, Tabs.DOCUMENTS, Tabs.PAYMENTS, Tabs.REGISTRATIONS, Tabs.EXAMS,
            Tabs.PROGRAMMES, Tabs.THESES, Tabs.USOSMAIL, Tabs.SURVEYS, Tabs.STATEMENTS,
            Tabs.PLACEMENT_TESTS, Tabs.SLIPS, Tabs.GPA_SIMULATOR, Tabs.TASKS
        )))
        assertFalse(student.contains(Tabs.LECTURER))
        assertFalse(student.contains(Tabs.LECTURER_GROUPS))
        assertFalse(student.contains(Tabs.LECTURER_ATTENDANCE))
    }

    @Test
    fun lecturerOnlyAccountHasNoStudentStudiesOrGpaSimulator() {
        val lecturer = destinations(AccountRole.Mode.LECTURER)
        assertTrue(lecturer.containsAll(listOf(
            Tabs.LECTURER, Tabs.LECTURER_GROUPS, Tabs.LECTURER_TESTS,
            Tabs.LECTURER_MEETINGS, Tabs.LECTURER_ATTENDANCE, Tabs.LECTURER_SURVEYS,
            Tabs.LECTURER_THESES, Tabs.USOSMAIL, Tabs.STATEMENTS, Tabs.ACADEMIC_CALENDAR
        )))
        assertFalse(lecturer.contains(Tabs.CARDS))
        assertFalse(lecturer.contains(Tabs.PAYMENTS))
        assertFalse(lecturer.contains(Tabs.GPA_SIMULATOR))
        assertFalse(lecturer.contains(Tabs.REGISTRATIONS))
        assertFalse(lecturer.contains(Tabs.EXAMS))
    }

    @Test
    fun accountWithBothRolesGetsEveryToolOnce() {
        val both = destinations(AccountRole.Mode.BOTH)
        assertTrue(both.containsAll(destinations(AccountRole.Mode.STUDENT)))
        assertTrue(both.containsAll(destinations(AccountRole.Mode.LECTURER)))
    }

    @Test
    fun mailclientCardIsProperlyGatedByMailclientScope() {
        val mailEntry = MoreScreenController.layout(AccountRole.Mode.STUDENT)
            .flatMap { it.entries }
            .first { it.destination == Tabs.USOSMAIL }
        assertEquals("mailclient", mailEntry.requiredScope)
    }
}
