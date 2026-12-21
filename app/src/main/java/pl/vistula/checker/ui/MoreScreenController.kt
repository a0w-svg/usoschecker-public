package pl.vistula.checker.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.core.AccountRole
import pl.vistula.checker.core.StudentServices

/** Grouped tools directory, with every functionality on its own card, role-aware groups, and scope hints. */
class MoreScreenController private constructor() {
    /** One row of the tools directory: string resources for its title and description, [Tabs] id, and optional OAuth scope. */
    data class Entry(val title: Int, val description: Int, val destination: Int, val requiredScope: String? = null)

    /** A titled section of the tools directory. */
    data class Group(val title: Int, val entries: List<Entry>)

    companion object {
        /**
         * The tools directory for [mode]. Pure data, so the layout can be unit-tested without Android views.
         * Every destination appears at most once.
         */
        @JvmStatic
        fun layout(mode: AccountRole.Mode): List<Group> = buildList {
            add(Group(R.string.design_updates, listOf(Entry(R.string.history_title, R.string.design_history_description, Tabs.HISTORY))))
            if (mode != AccountRole.Mode.LECTURER) {
                add(
                    Group(
                        R.string.section_studies, listOf(
                            Entry(R.string.cards_title, R.string.cards_description, Tabs.CARDS, "cards"),
                            Entry(R.string.documents_title, R.string.documents_description, Tabs.DOCUMENTS, "adm_documents"),
                            Entry(R.string.tool_payments_title, R.string.tool_payments_desc, Tabs.PAYMENTS, "payments"),
                            Entry(R.string.registrations_title, R.string.registrations_desc, Tabs.REGISTRATIONS, "studies"),
                            Entry(R.string.exams_title, R.string.exams_desc, Tabs.EXAMS, "studies"),
                            Entry(R.string.programmes_title, R.string.programmes_desc, Tabs.PROGRAMMES, "studies"),
                            Entry(R.string.theses_title, R.string.theses_desc, Tabs.THESES),
                            Entry(R.string.tool_attendance_title, R.string.tool_attendance_desc, Tabs.ATTENDANCE),
                            Entry(R.string.tool_tasks_title, R.string.tool_tasks_desc, Tabs.TASKS)
                        )
                    )
                )
            }
            add(
                Group(
                    R.string.section_messages_forms, buildList {
                        add(Entry(R.string.usosmail_title, R.string.usosmail_desc, Tabs.USOSMAIL, "mailclient"))
                        if (mode != AccountRole.Mode.LECTURER) {
                            add(Entry(R.string.surveys_title, R.string.surveys_desc, Tabs.SURVEYS, "surveys_filling"))
                        }
                        add(Entry(R.string.statements_title, R.string.statements_desc, Tabs.STATEMENTS))
                        if (mode != AccountRole.Mode.LECTURER) {
                            add(Entry(R.string.placement_tests_title, R.string.placement_tests_desc, Tabs.PLACEMENT_TESTS, "placement_tests"))
                            add(Entry(R.string.slips_title, R.string.slips_desc, Tabs.SLIPS, "slips"))
                        }
                    }
                )
            )
            if (mode != AccountRole.Mode.STUDENT) {
                add(
                    Group(
                        R.string.section_lecturer, buildList {
                            add(Entry(R.string.lecturer_courses_title, R.string.lecturer_courses_desc, Tabs.LECTURER))
                            add(Entry(R.string.lecturer_groups_title, R.string.lecturer_groups_desc, Tabs.LECTURER_GROUPS))
                            add(Entry(R.string.lecturer_tests_title, R.string.lecturer_tests_desc, Tabs.LECTURER_TESTS, "crstests"))
                            add(Entry(R.string.lecturer_meetings_title, R.string.lecturer_meetings_desc, Tabs.LECTURER_MEETINGS))
                            add(Entry(R.string.lecturer_attendance_title, R.string.lecturer_attendance_desc, Tabs.LECTURER_ATTENDANCE, "staff_perspective"))
                            add(Entry(R.string.lecturer_surveys_title, R.string.lecturer_surveys_desc, Tabs.LECTURER_SURVEYS, "surveys_reports"))
                            add(Entry(R.string.lecturer_theses_title, R.string.lecturer_theses_desc, Tabs.LECTURER_THESES, "staff_perspective"))
                            if (mode == AccountRole.Mode.LECTURER) {
                                add(Entry(R.string.tool_tasks_title, R.string.tool_tasks_desc, Tabs.TASKS))
                            }
                        }
                    )
                )
            }
            add(
                Group(
                    R.string.section_university, listOf(
                        Entry(R.string.tool_news_title, R.string.tool_news_desc, Tabs.NEWS),
                        Entry(R.string.academic_calendar_card_title, R.string.academic_calendar_card_desc, Tabs.ACADEMIC_CALENDAR),
                        Entry(R.string.tool_campus_title, R.string.tool_campus_desc, Tabs.CAMPUS_GUIDE),
                        Entry(R.string.staff_directory_title, R.string.staff_directory_desc, Tabs.STAFF_DIRECTORY),
                        Entry(R.string.campus_directory_title, R.string.campus_directory_desc, Tabs.CAMPUS_DIRECTORY),
                        Entry(R.string.guide_dorms_title, R.string.guide_dorms_desc, Tabs.GUIDE_AND_DORMS),
                        Entry(R.string.mobility_card_title, R.string.mobility_card_desc, Tabs.MOBILITY)
                    )
                )
            )
            add(
                Group(
                    R.string.section_app, buildList {
                        add(Entry(R.string.tool_account_title, R.string.tool_account_desc, Tabs.ACCOUNT))
                        if (mode != AccountRole.Mode.LECTURER) {
                            add(Entry(R.string.tool_gpa_title, R.string.tool_gpa_desc, Tabs.GPA_SIMULATOR))
                        }
                        add(Entry(R.string.tool_api_title, R.string.tool_api_desc, Tabs.API))
                    }
                )
            )
        }

        @JvmStatic
        fun render(activity: MainActivity, content: LinearLayout) {
            val inflater = LayoutInflater.from(activity)
            val accountState = activity.serviceAccountState()
            val showMissingScopes = !activity.isDemo() && activity.connected()
            val grantedScopes = accountState.optString("scopes")
            for (group in layout(AccountRole.mode(accountState))) {
                val section = inflater.inflate(R.layout.view_more_group, content, false)
                section.findViewById<TextView>(R.id.more_group_title).text = activity.getString(group.title)
                val entries = section.findViewById<LinearLayout>(R.id.more_group_entries)
                group.entries.forEachIndexed { index, entry ->
                    val row = inflater.inflate(R.layout.item_more_entry, entries, false)
                    val title = activity.getString(entry.title)
                    val baseDesc = activity.getString(entry.description)
                    val missingScope = entry.requiredScope?.takeIf {
                        showMissingScopes && !StudentServices.hasScope(grantedScopes, it)
                    }
                    val description = if (missingScope != null) {
                        "$baseDesc · ${activity.getString(R.string.more_requires_scope, missingScope)}"
                    } else baseDesc
                    row.findViewById<TextView>(R.id.more_entry_title).text = title
                    row.findViewById<TextView>(R.id.more_entry_description).text = description
                    row.findViewById<TextView>(R.id.more_entry_badge).text = title.take(1).uppercase()
                    // The divider separates rows, so the first row has none.
                    if (index == 0) row.findViewById<View>(R.id.more_entry_divider).visibility = View.GONE
                    row.findViewById<View>(R.id.more_entry_root).apply {
                        contentDescription = "$title. $description"
                        setOnClickListener { activity.navigate(entry.destination) }
                    }
                    entries.addView(row)
                }
                content.addView(section)
            }
        }
    }
}
