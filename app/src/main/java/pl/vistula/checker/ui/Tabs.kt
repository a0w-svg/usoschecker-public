package pl.vistula.checker.ui

/**
 * Screen ids understood by [pl.vistula.checker.MainActivity.navigate].
 *
 * The numeric values are stored in saved instance state and in launcher shortcuts / widget intents,
 * so existing values must never change; only append new ones.
 */
object Tabs {
    const val HOME = 0
    const val HISTORY = 1
    const val GRADES = 2
    const val API = 3
    const val ACCOUNT = 4
    const val SCHEDULE = 5
    const val MORE = 6
    const val TASKS = 7
    const val PAYMENTS = 8
    const val GPA_SIMULATOR = 9
    const val CAMPUS_GUIDE = 10
    const val NEWS = 11
    const val ATTENDANCE = 12
    const val CARDS = 13
    const val DOCUMENTS = 14
    const val LECTURER = 15
    const val ACADEMIC_EXTRAS = 16
    const val STAFF_DIRECTORY = 17
    const val REGISTRATIONS = 18
    const val EXAMS = 19
    const val PROGRAMMES = 20
    const val THESES = 21
    const val USOSMAIL = 22
    const val SURVEYS = 23
    const val STATEMENTS = 24
    const val PLACEMENT_TESTS = 25
    const val SLIPS = 26
    const val LECTURER_GROUPS = 27
    const val LECTURER_TESTS = 28
    const val LECTURER_MEETINGS = 29
    const val LECTURER_ATTENDANCE = 30
    const val LECTURER_SURVEYS = 31
    const val LECTURER_THESES = 32
    const val ACADEMIC_CALENDAR = 33
    const val CAMPUS_DIRECTORY = 34
    const val GUIDE_AND_DORMS = 35
    const val MOBILITY = 36

    /**
     * Maps a tab id received from another app (the launcher activity is exported) to a known screen,
     * falling back to [HOME] so a crafted intent cannot request a nonexistent screen.
     */
    @JvmStatic
    fun fromExternal(value: Int): Int = if (value in HOME..MOBILITY) value else HOME
}
