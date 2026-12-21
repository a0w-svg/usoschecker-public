package pl.vistula.checker.ui

/** Student-service sections that must be fresh before a screen is shown. */
object TabSections {
    private val ACADEMIC_EXTRAS = listOf(
        "registrations", "tokenRegistrations", "exams", "academicCalendar", "mobility",
        "placementAndSlips", "campusGuide", "communications", "theses"
    )

    /** Sections to refresh when opening [tab]; the first one is the screen's primary section. */
    @JvmStatic
    fun forTab(tab: Int, lecturerAccount: Boolean): List<String> = when (tab) {
        Tabs.PAYMENTS -> listOf("payments", "remittances")
        Tabs.NEWS -> listOf("news")
        Tabs.CARDS -> listOf("cards")
        Tabs.DOCUMENTS -> listOf("documents")
        Tabs.LECTURER -> if (lecturerAccount) listOf("teaching") else emptyList()
        Tabs.LECTURER_GROUPS -> if (lecturerAccount) listOf("lecturerGroups") else emptyList()
        Tabs.LECTURER_TESTS -> if (lecturerAccount) listOf("lecturerTests") else emptyList()
        Tabs.LECTURER_MEETINGS -> if (lecturerAccount) listOf("lecturerMeetings") else emptyList()
        Tabs.LECTURER_ATTENDANCE -> if (lecturerAccount) listOf("lecturerAttendance") else emptyList()
        Tabs.LECTURER_SURVEYS -> if (lecturerAccount) listOf("lecturerSurveys") else emptyList()
        Tabs.LECTURER_THESES -> if (lecturerAccount) listOf("lecturerTheses") else emptyList()
        Tabs.REGISTRATIONS -> listOf("registrations", "tokenRegistrations")
        Tabs.EXAMS -> listOf("exams")
        Tabs.PROGRAMMES -> listOf("programmes")
        Tabs.THESES -> listOf("theses")
        Tabs.USOSMAIL -> listOf("usosmail")
        Tabs.SURVEYS -> listOf("surveys")
        Tabs.STATEMENTS -> listOf("statements")
        Tabs.PLACEMENT_TESTS -> listOf("placementTests")
        Tabs.SLIPS -> listOf("slips")
        Tabs.ACADEMIC_CALENDAR -> listOf("academicCalendar")
        Tabs.CAMPUS_DIRECTORY -> listOf("campusDirectory")
        Tabs.GUIDE_AND_DORMS -> listOf("guideAndDorms")
        Tabs.MOBILITY -> listOf("mobility")
        Tabs.ACADEMIC_EXTRAS -> ACADEMIC_EXTRAS
        Tabs.STAFF_DIRECTORY -> listOf("staffDirectory")
        else -> emptyList()
    }
}
