package pl.vistula.checker.ui

import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.LecturerWriteActions
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.ToolServiceData
import pl.vistula.checker.UsosClient
import pl.vistula.checker.DemoStudentServices
import pl.vistula.checker.core.AccountRole
import pl.vistula.checker.core.CampusAffiliation
import pl.vistula.checker.core.LecturerServices
import pl.vistula.checker.core.StudentServices

object LecturerScreenController {
    private var extrasFilter: String = "all"
    fun render(activity: MainActivity, content: LinearLayout, state: JSONObject, servicesOverride: JSONObject? = null) {
                if (!AccountRole.lecturer(state)) {
            ToolScreenUi.header(activity, content, R.string.lecturer_title, null)
            val box = UiHelper.section(activity, content)
            UiHelper.add(activity, box, activity.getString(R.string.lecturer_title), 17, Tone.INK, true)
            UiHelper.note(activity, box, activity.getString(R.string.lecturer_role_required), Tone.MUTED)
            box.addView(UiHelper.button(activity, activity.getString(R.string.nav_home), { activity.navigate(0) }, true))
            return
        }
        val language = Language.currentLocale(activity).language
        val services = servicesOverride ?: state.optJSONObject("studentServices") ?: JSONObject()
        ToolScreenUi.header(activity, content, R.string.lecturer_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) {
                activity.refreshStudentServices("teaching", "lecturerGroups", "lecturerTests", "lecturerMeetings", "lecturerAttendance", "lecturerReports")
            }
        }
        UiHelper.note(activity, content, activity.getString(R.string.lecturer_description), Tone.MUTED)
        content.addView(UiHelper.button(activity, activity.getString(R.string.lecturer_schedule), { activity.navigate(5) }, true))

        // 1. Conducted Courses
        val teachingEntry = services.optJSONObject("teaching") ?: JSONObject()
        StudentCardsController.status(activity, content, teachingEntry)
        val courses = teachingEntry.optJSONObject("data")?.optJSONArray("courses")
        if (courses == null || courses.length() == 0) {
            UiHelper.note(activity, content, activity.getString(if (teachingEntry.has("fetchedAt")) R.string.lecturer_empty else R.string.services_load_hint), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until courses.length()) {
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val course = courses.getJSONObject(i)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                UiHelper.add(activity, box, StudentServices.localized(course.opt("name"), language), 16, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.localized(course.opt("term"), language), Tone.MUTED)
                tray.addView(box)
            }
        }

        // 2. Class Groups & Coordinated Courses
        UiHelper.sectionLabel(activity, content, activity.getString(R.string.lecturer_groups_title))
        content.addView(UiHelper.button(activity, activity.getString(R.string.btn_refresh) + " · " + activity.getString(R.string.lecturer_groups_title), {
            activity.refreshStudentServices("lecturerGroups")
        }, false))
        val groupsData = services.optJSONObject("lecturerGroups")?.optJSONObject("data")
        val groups = groupsData?.optJSONArray("groups") ?: JSONArray()
        val coordinated = groupsData?.optJSONArray("coordinated") ?: groupsData?.optJSONArray("coordinatedCourses") ?: JSONArray()
        if (groups.length() == 0 && coordinated.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_groups_empty), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            var index = 0
            for (i in 0 until groups.length()) {
                val g = groups.optJSONObject(i) ?: continue
                if (index++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(g.opt("course_name"), language).ifEmpty { StudentServices.text(g, "course_id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                val sub = listOfNotNull(
                    StudentServices.localized(g.opt("class_type"), language).takeIf { it.isNotEmpty() },
                    StudentServices.text(g, "group_number").takeIf { it.isNotEmpty() }?.let { "#$it" },
                    StudentServices.text(g, "term_id").takeIf { it.isNotEmpty() }
                ).joinToString(" · ")
                if (sub.isNotEmpty()) UiHelper.note(activity, box, sub, Tone.MUTED)
                val unitId = StudentServices.text(g, "course_unit_id")
                val groupNr = StudentServices.text(g, "group_number")
                if (unitId.isNotEmpty() && groupNr.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    UiHelper.note(activity, box, activity.getString(R.string.lecturer_group_click_hint), Tone.MUTED)
                    box.setOnClickListener {
                        if (activity.isDemo()) {
                            showGroupDetails(activity, title, DemoStudentServices.demoGroupDetail(unitId, groupNr), language)
                        } else {
                            activity.universityRead({ client ->
                                ToolServiceData.fetchGroupDetail(client, state, unitId, groupNr)
                            }) { detail ->
                                showGroupDetails(activity, title, detail, language)
                            }
                        }
                    }
                }
                tray.addView(box)
            }
            for (i in 0 until coordinated.length()) {
                val c = coordinated.optJSONObject(i) ?: continue
                if (index++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(c.opt("course_name"), language).ifEmpty { StudentServices.text(c, "course_id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(c, "term_id"), Tone.MUTED)
                tray.addView(box)
            }
        }

        // 3. Course Tests & Experimental Grading
        UiHelper.sectionLabel(activity, content, activity.getString(R.string.lecturer_tests_title) + " · " + activity.getString(R.string.lecturer_experimental_badge))
        content.addView(UiHelper.button(activity, activity.getString(R.string.btn_refresh) + " · " + activity.getString(R.string.lecturer_tests_title), {
            activity.refreshStudentServices("lecturerTests")
        }, false))
        val testsData = services.optJSONObject("lecturerTests")?.optJSONObject("data")
        val testCourses = testsData?.optJSONArray("trees") ?: testsData?.optJSONArray("courses") ?: JSONArray()
        var firstNodeId = ""
        if (testCourses.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_tests_empty), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            var nodeIndex = 0
            for (i in 0 until testCourses.length()) {
                val tc = testCourses.optJSONObject(i) ?: continue
                val courseName = StudentServices.localized(tc.opt("course_name"), language)
                val nodes = tc.optJSONArray("nodes") ?: JSONArray()
                for (j in 0 until nodes.length()) {
                    val n = nodes.optJSONObject(j) ?: continue
                    val nodeId = StudentServices.text(n, "id")
                    if (firstNodeId.isEmpty() && nodeId.isNotEmpty()) firstNodeId = nodeId
                    if (nodeIndex++ > 0) UiHelper.trayDivider(activity, tray)
                    val box = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                    }
                    val nodeName = StudentServices.localized(n.opt("name"), language).ifEmpty { nodeId }
                    UiHelper.add(activity, box, "$nodeName (#$nodeId)", 15, Tone.INK, true)
                    val sub = listOfNotNull(
                        courseName.takeIf { it.isNotEmpty() },
                        StudentServices.text(n, "type").uppercase(),
                        if (n.optBoolean("visible_for_students", false)) "Visible" else "Hidden"
                    ).joinToString(" · ")
                    UiHelper.note(activity, box, sub, Tone.MUTED)
                    if (nodeId.isNotEmpty()) {
                        box.isClickable = true
                        box.isFocusable = true
                        UiHelper.note(activity, box, activity.getString(R.string.lecturer_node_click_hint), Tone.MUTED)
                        box.setOnClickListener {
                            if (activity.isDemo()) {
                                showNodeDetails(activity, nodeName, DemoStudentServices.demoNodeDetail(nodeId), language)
                            } else {
                                activity.universityRead({ client ->
                                    ToolServiceData.fetchNodeDetail(client, state, nodeId)
                                }) { detail ->
                                    showNodeDetails(activity, nodeName, detail, language)
                                }
                            }
                        }
                    }
                    tray.addView(box)
                }
            }
        }

        val prefs = activity.getSharedPreferences("student_tools", Context.MODE_PRIVATE)
        val expEnabled = prefs.getBoolean(LecturerWriteActions.PREF_EXPERIMENTAL_WRITES, true) &&
            prefs.getBoolean(LecturerWriteActions.PREF_EXPERIMENTAL_WRITES_ACK, false)
        val writeBox = UiHelper.section(activity, content)
        UiHelper.add(activity, writeBox, activity.getString(R.string.lecturer_experimental_setting), 15, Tone.INK, true)
        UiHelper.note(activity, writeBox, activity.getString(R.string.lecturer_experimental_notice_body), Tone.MUTED)
        if (expEnabled) {
            val nodeField = UiHelper.field(activity, writeBox, "Node ID", firstNodeId, false)
            val studentField = UiHelper.field(activity, writeBox, "Student ID", "", false)
            val valueField = UiHelper.field(activity, writeBox, "Points / Grade", "", false)
            val commentField = UiHelper.field(activity, writeBox, "Comment", "", false)
            writeBox.addView(UiHelper.button(activity, activity.getString(R.string.lecturer_write_points), {
                val nodeId = nodeField.text.toString().trim()
                val studentId = studentField.text.toString().trim()
                val value = valueField.text.toString().trim()
                val comment = commentField.text.toString().trim()
                if (nodeId.isNotEmpty() && studentId.isNotEmpty() && value.isNotEmpty()) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.lecturer_write_confirm_title)
                        .setMessage(activity.getString(R.string.lecturer_write_confirm_body, nodeId, studentId, value))
                        .setNegativeButton(R.string.btn_cancel, null)
                        .setPositiveButton(R.string.lecturer_write_points) { _, _ ->
                            activity.performLecturerWrite(true, nodeId, studentId, value, comment)
                        }
                        .show()
                }
            }, true))
            writeBox.addView(UiHelper.button(activity, activity.getString(R.string.lecturer_write_grade), {
                val nodeId = nodeField.text.toString().trim()
                val studentId = studentField.text.toString().trim()
                val value = valueField.text.toString().trim()
                val comment = commentField.text.toString().trim()
                if (nodeId.isNotEmpty() && studentId.isNotEmpty() && value.isNotEmpty()) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.lecturer_write_confirm_title)
                        .setMessage(activity.getString(R.string.lecturer_write_confirm_body, nodeId, studentId, value))
                        .setNegativeButton(R.string.btn_cancel, null)
                        .setPositiveButton(R.string.lecturer_write_grade) { _, _ ->
                            activity.performLecturerWrite(false, nodeId, studentId, value, comment)
                        }
                        .show()
                }
            }, false))
        }

        // 4. Consultations & Meetings
        UiHelper.sectionLabel(activity, content, activity.getString(R.string.lecturer_meetings_title))
        content.addView(UiHelper.button(activity, activity.getString(R.string.btn_refresh) + " · " + activity.getString(R.string.lecturer_meetings_title), {
            activity.refreshStudentServices("lecturerMeetings")
        }, false))
        val meetings = services.optJSONObject("lecturerMeetings")?.optJSONObject("data")?.optJSONArray("meetings") ?: JSONArray()
        if (meetings.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_meetings_empty), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until meetings.length()) {
                val m = meetings.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(m.opt("name"), language).ifEmpty { StudentServices.text(m, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                val comment = StudentServices.localized(m.opt("comment"), language)
                if (comment.isNotEmpty()) UiHelper.note(activity, box, comment, Tone.MUTED)
                val dates = m.optJSONArray("dates") ?: JSONArray()
                if (dates.length() > 0) {
                    val slots = (0 until dates.length()).mapNotNull { dIdx ->
                        val d = dates.optJSONObject(dIdx) ?: return@mapNotNull null
                        val time = LecturerServices.lessonSpan(StudentServices.text(d, "start_time"), StudentServices.text(d, "end_time"), language)
                        val seats = d.optInt("seats_limit", 0).takeIf { it > 0 }?.let { "Limit: $it" }.orEmpty()
                        listOf(time, seats).filter { it.isNotEmpty() }.joinToString(" · ")
                    }.joinToString("\n")
                    if (slots.isNotEmpty()) UiHelper.note(activity, box, slots, Tone.INK)
                }
                tray.addView(box)
            }
        }

        // 5. Attendance Lists
        UiHelper.sectionLabel(activity, content, activity.getString(R.string.lecturer_attendance_title))
        content.addView(UiHelper.button(activity, activity.getString(R.string.btn_refresh) + " · " + activity.getString(R.string.lecturer_attendance_title), {
            activity.refreshStudentServices("lecturerAttendance")
        }, false))
        val attLists = services.optJSONObject("lecturerAttendance")?.optJSONObject("data")?.optJSONArray("lists") ?: JSONArray()
        if (attLists.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_attendance_empty), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until attLists.length()) {
                val l = attLists.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(l.opt("course_name"), language).ifEmpty { "#${StudentServices.text(l, "id")}" }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                val sub = listOfNotNull(
                    StudentServices.text(l, "date").takeIf { it.isNotEmpty() },
                    StudentServices.text(l, "group_number").takeIf { it.isNotEmpty() }?.let { "#$it" },
                    StudentServices.text(l, "mode").takeIf { it.isNotEmpty() }
                ).joinToString(" · ")
                if (sub.isNotEmpty()) UiHelper.note(activity, box, sub, Tone.MUTED)
                val listId = StudentServices.text(l, "id")
                if (listId.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    UiHelper.note(activity, box, activity.getString(R.string.lecturer_attendance_click_hint), Tone.MUTED)
                    box.setOnClickListener {
                        if (activity.isDemo()) {
                            showAttendanceDetails(activity, title, DemoStudentServices.demoAttendanceDetail(listId), language)
                        } else {
                            activity.universityRead({ client ->
                                ToolServiceData.fetchAttendanceDetail(client, state, listId)
                            }) { detail ->
                                showAttendanceDetails(activity, title, detail, language)
                            }
                        }
                    }
                }
                tray.addView(box)
            }
        }

        // 6. Surveys & Signable Thesis Reports
        UiHelper.sectionLabel(activity, content, activity.getString(R.string.lecturer_reports_title))
        content.addView(UiHelper.button(activity, activity.getString(R.string.btn_refresh) + " · " + activity.getString(R.string.lecturer_reports_title), {
            activity.refreshStudentServices("lecturerReports")
        }, false))
        val repData = services.optJSONObject("lecturerReports")?.optJSONObject("data")
        val surveys = repData?.optJSONArray("surveys") ?: JSONArray()
        val theses = repData?.optJSONArray("signableTheses") ?: JSONArray()
        if (surveys.length() == 0 && theses.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_reports_empty), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            var idx = 0
            for (i in 0 until surveys.length()) {
                val s = surveys.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(s.opt("name"), language).ifEmpty { StudentServices.text(s, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, "${s.optInt("number_of_answers", 0)} · ${StudentServices.text(s, "start_date")}", Tone.MUTED)
                tray.addView(box)
            }
            for (i in 0 until theses.length()) {
                val t = theses.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val id = StudentServices.text(t, "id")
                val title = StudentServices.localized(t.opt("title") ?: t.opt("titles"), language).ifEmpty { id }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                val sub = listOf(StudentServices.text(t, "type"), StudentServices.text(t, "status"))
                    .filter { it.isNotEmpty() }
                    .joinToString(" · ")
                if (sub.isNotEmpty()) UiHelper.note(activity, box, sub, Tone.MUTED)
                if (id.isNotEmpty() || sub.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        val details = buildList {
                            val type = StudentServices.text(t, "type")
                            val status = StudentServices.text(t, "status")
                            if (type.isNotEmpty()) add(activity.getString(R.string.lecturer_dlg_type, type))
                            if (status.isNotEmpty()) add(activity.getString(R.string.lecturer_dlg_status, status))
                            add(activity.getString(R.string.lecturer_dlg_report_hint))
                        }.joinToString("\n\n")
                        MaterialAlertDialogBuilder(activity)
                            .setTitle(title)
                            .setMessage(details)
                            .setNegativeButton(activity.getString(R.string.lecturer_usosweb)) { _, _ ->
                                UiHelper.browser(activity, "https://usosweb.vistula.edu.pl/kontroler.php?_action=dla_prac")
                            }
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }
                tray.addView(box)
            }
        }

        content.addView(UiHelper.actionRow(activity, activity.getString(R.string.lecturer_usosweb), {
            UiHelper.browser(activity, "https://usosweb.vistula.edu.pl/kontroler.php?_action=dla_prac")
        }))
    }

    private fun renderSectionIssue(activity: MainActivity, content: LinearLayout, services: JSONObject, key: String, onRetry: Runnable) {
        val entry = services.optJSONObject(key) ?: return
        val summary = pl.vistula.checker.core.ApiStatusSummary.fromServiceEntry(entry)
        if (summary.level != pl.vistula.checker.core.ApiStatusSummary.Level.IDLE &&
            summary.level != pl.vistula.checker.core.ApiStatusSummary.Level.FRESH) {
            ApiStatusUi.renderServiceStatus(activity, content, entry, null, onRetry)
        }
    }

    fun renderAcademicExtras(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        UiHelper.clearPreservingBanner(content)
        val language = Language.currentLocale(activity).language
        val refreshExtras = Runnable {
            activity.refreshStudentServices("registrations", "tokenRegistrations", "exams", "academicCalendar", "mobility", "placementAndSlips", "campusGuide", "communications", "theses")
        }
        ToolScreenUi.header(activity, content, R.string.academic_extras_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refreshExtras.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.academic_extras_desc), Tone.MUTED)
        val statusEntry = listOf("academicCalendar", "registrations", "exams", "mobility", "placementAndSlips", "campusGuide", "communications", "theses")
            .mapNotNull { services.optJSONObject(it) }
            .maxByOrNull { it.optLong("attemptAt", it.optLong("fetchedAt", 0L)) } ?: JSONObject()
        StudentCardsController.status(activity, content, statusEntry, null, refreshExtras)
        content.addView(UiHelper.button(activity, activity.getString(R.string.btn_refresh), { refreshExtras.run() }, false))
        UiHelper.chips(
            activity,
            content,
            arrayOf("all", "studies", "campus", "comms"),
            arrayOf(
                activity.getString(R.string.extras_filter_all),
                activity.getString(R.string.extras_filter_studies),
                activity.getString(R.string.extras_filter_campus),
                activity.getString(R.string.extras_filter_comms)
            ),
            extrasFilter
        ) { selected ->
            extrasFilter = selected
            renderAcademicExtras(activity, content, services)
        }
        val showStudies = extrasFilter == "all" || extrasFilter == "studies"
        val showCampus = extrasFilter == "all" || extrasFilter == "campus"
        val showComms = extrasFilter == "all" || extrasFilter == "comms"
        val regs = services.optJSONObject("registrations")?.optJSONObject("data")?.optJSONArray("registrations") ?: JSONArray()
        val cart = services.optJSONObject("registrations")?.optJSONObject("data")?.optJSONArray("cart") ?: JSONArray()
        if (showStudies) {
            renderSectionIssue(activity, content, services, "registrations", refreshExtras)
        }
        if (showStudies && regs.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.registrations_heading))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until regs.length()) {
                val r = regs.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val desc = StudentServices.localized(r.opt("description"), language).ifEmpty { StudentServices.text(r, "id") }
                UiHelper.add(activity, box, desc, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(r, "status"), Tone.MUTED)
                val registrationId = StudentServices.text(r, "id")
                if (registrationId.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        fun showRounds(rounds: JSONArray) {
                            val lines = (0 until rounds.length()).mapNotNull { index ->
                                val round = rounds.optJSONObject(index) ?: return@mapNotNull null
                                listOf(
                                    StudentServices.localized(round.opt("name"), language),
                                    StudentServices.text(round, "status"),
                                    LecturerServices.lessonSpan(StudentServices.text(round, "start_date"), StudentServices.text(round, "end_date"), language)
                                ).filter { it.isNotEmpty() }.joinToString(" · ")
                            }
                            MaterialAlertDialogBuilder(activity).setTitle(desc)
                                .setMessage(lines.ifEmpty { listOf(activity.getString(R.string.registration_rounds_empty)) }.joinToString("\n\n"))
                                .setPositiveButton(android.R.string.ok, null).show()
                        }
                        if (activity.isDemo()) showRounds(DemoStudentServices.demoRegistrationRounds(registrationId))
                        else activity.universityRead({ client -> ToolServiceData.fetchRegistrationRounds(client, registrationId) }, ::showRounds)
                    }
                }
                tray.addView(box)
            }
        }
        if (showStudies && cart.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.registrations_cart_heading))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until cart.length()) {
                val item = cart.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                UiHelper.add(activity, box, StudentServices.localized(item.opt("course_name"), language).ifEmpty { StudentServices.text(item, "course_id") }, 15, Tone.INK, true)
                UiHelper.note(activity, box, listOf(StudentServices.text(item, "term_id"), StudentServices.text(item, "user_registration_status")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
                tray.addView(box)
            }
        }
        val tokenEntry = services.optJSONObject("tokenRegistrations")
        val tokens = tokenEntry?.optJSONObject("data")?.optJSONArray("registrations") ?: JSONArray()
        if (showStudies) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.token_registrations_title))
            if (tokenEntry != null) StudentCardsController.status(activity, content, tokenEntry, null, refreshExtras)
            if (tokens.length() == 0 && (tokenEntry?.optLong("fetchedAt", 0L) ?: 0L) > 0L) {
                UiHelper.note(activity, content, activity.getString(R.string.token_registrations_empty), Tone.MUTED)
            }
        }
        if (showStudies && tokens.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until tokens.length()) {
                val item = tokens.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(item.opt("description"), language).ifEmpty { StudentServices.text(item, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(item, "status"), Tone.MUTED)
                val id = StudentServices.text(item, "id")
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.token_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        if (activity.isDemo()) showTokenDetails(activity, title, DemoStudentServices.demoTokenRegistrationDetails(id), language)
                        else activity.universityRead({ client -> ToolServiceData.fetchTokenRegistrationDetails(client, id) }) { data ->
                            showTokenDetails(activity, title, data, language)
                        }
                    }
                }
                tray.addView(box)
            }
        }
        val exams = services.optJSONObject("exams")?.optJSONObject("data")?.optJSONArray("exams") ?: JSONArray()
        if (showStudies) {
            renderSectionIssue(activity, content, services, "exams", refreshExtras)
        }
        if (showStudies && exams.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.exams_heading))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until exams.length()) {
                val e = exams.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(e.opt("course_name"), language).ifEmpty { StudentServices.text(e, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(e, "term_id"), Tone.MUTED)
                val examId = StudentServices.text(e, "id")
                if (examId.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.exam_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        if (activity.isDemo()) showExamDetails(activity, title, DemoStudentServices.demoExamDetails(examId), language)
                        else activity.universityRead({ client -> ToolServiceData.fetchExamDetails(client, examId) }) { data ->
                            showExamDetails(activity, title, data, language)
                        }
                    }
                }
                tray.addView(box)
            }
        }
        val thesisEntry = services.optJSONObject("theses")
        val theses = thesisEntry?.optJSONObject("data")?.optJSONArray("theses") ?: JSONArray()
        if (showStudies) {
            renderSectionIssue(activity, content, services, "theses", refreshExtras)
        }
        if (showStudies && theses.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.theses_title))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until theses.length()) {
                val t = theses.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val thId = StudentServices.text(t, "id")
                val title = StudentServices.localized(t.opt("title") ?: t.opt("titles"), language).ifEmpty { thId }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, listOf(StudentServices.text(t, "type"), StudentServices.text(t, "status")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
                if (thId.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    UiHelper.note(activity, box, activity.getString(R.string.theses_details_hint), Tone.MUTED)
                    box.setOnClickListener {
                        if (activity.isDemo()) {
                            showThesisDetails(activity, title, DemoStudentServices.demoThesisDetail(thId), language)
                        } else {
                            activity.universityRead({ client ->
                                ToolServiceData.fetchThesisDetail(client, thId)
                            }) { detail ->
                                showThesisDetails(activity, title, detail, language)
                            }
                        }
                    }
                }
                tray.addView(box)
            }
        }
        val calData = services.optJSONObject("academicCalendar")?.optJSONObject("data")
        val programmes = calData?.optJSONArray("programmes") ?: JSONArray()
        val usedEcts = calData?.optString("usedEcts").orEmpty()
        val events = calData?.optJSONArray("events") ?: JSONArray()
        val primaryGroups = calData?.optJSONArray("primaryGroups") ?: JSONArray()
        if (showCampus) {
            renderSectionIssue(activity, content, services, "academicCalendar", refreshExtras)
        }
        if (showCampus && programmes.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.programmes_title))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until programmes.length()) {
                val programme = programmes.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val id = StudentServices.text(programme, "programme_id")
                val title = StudentServices.localized(programme.opt("programme_name"), language).ifEmpty { id }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, listOf(StudentServices.text(programme, "status"), StudentServices.text(programme, "admission_date")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.programme_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        val studentProgrammeId = StudentServices.text(programme, "id")
                        val choices = if (studentProgrammeId.isNotEmpty()) arrayOf(activity.getString(R.string.programme_details_action), activity.getString(R.string.programme_stages_action))
                            else arrayOf(activity.getString(R.string.programme_details_action))
                        MaterialAlertDialogBuilder(activity).setTitle(title).setItems(choices) { _, selected ->
                            if (selected == 0) {
                                if (activity.isDemo()) showProgrammeDetails(activity, title, DemoStudentServices.demoProgrammeDetails(id), language)
                                else activity.universityRead({ client -> ToolServiceData.fetchProgrammeDetails(client, id) }) { detail ->
                                    showProgrammeDetails(activity, title, detail, language)
                                }
                            } else {
                                if (activity.isDemo()) showProgrammeStages(activity, title, DemoStudentServices.demoStudentProgrammeStages(), language)
                                else activity.universityRead({ client -> ToolServiceData.fetchStudentProgrammeStages(client, studentProgrammeId) }) { detail ->
                                    showProgrammeStages(activity, title, detail, language)
                                }
                            }
                        }.setNegativeButton(android.R.string.cancel, null).show()
                    }
                }
                tray.addView(box)
            }
        }
        if (showCampus && (usedEcts.isNotEmpty() || events.length() > 0 || primaryGroups.length() > 0)) {
            val tray = UiHelper.tray(activity, content)
            var idx = 0
            if (usedEcts.isNotEmpty()) {
                idx++
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                UiHelper.add(activity, box, "ECTS: $usedEcts", 15, Tone.INK, true)
                tray.addView(box)
            }
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(ev.opt("name"), language).ifEmpty { StudentServices.text(ev, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(ev, "start_date"), Tone.MUTED)
                val id = StudentServices.text(ev, "id")
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.calendar_event_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener { showCalendarEvent(activity, id, title, language) }
                }
                tray.addView(box)
            }
            for (i in 0 until primaryGroups.length()) {
                val g = primaryGroups.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(g.opt("description"), language).ifEmpty { StudentServices.text(g, "number") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(g, "term_id"), Tone.MUTED)
                tray.addView(box)
            }
        }
        if (showCampus) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.calendar_range_title))
            val calendarCard = UiHelper.card(activity, content)
            val today = java.time.LocalDate.now(UsosClient.ZONE)
            val calendarStart = UiHelper.field(activity, calendarCard, activity.getString(R.string.calendar_range_start), today.toString(), false)
            val calendarEnd = UiHelper.field(activity, calendarCard, activity.getString(R.string.calendar_range_end), today.plusDays(28).toString(), false)
            val calendarResults = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            calendarCard.addView(UiHelper.button(activity, activity.getString(R.string.calendar_range_search), {
                val start = calendarStart.text.toString().trim()
                val end = calendarEnd.text.toString().trim()
                calendarEnd.error = null
                if (!ToolServiceData.validCalendarRange(start, end)) {
                    calendarEnd.error = activity.getString(R.string.calendar_range_invalid)
                } else if (activity.isDemo()) {
                    showCalendarResults(activity, calendarResults, DemoStudentServices.demoCalendarSearch(start, end), language)
                } else {
                    val faculty = CampusAffiliation.selected(activity.serviceAccountState())
                    if (faculty.isEmpty()) calendarEnd.error = activity.getString(R.string.calendar_select_campus)
                    else activity.universityRead({ client ->
                        val result = ToolServiceData.searchCalendar(client, faculty, start, end)
                        check(activity.currentServiceCampus() == faculty)
                        result
                    }) { result ->
                        if (calendarResults.isAttachedToWindow) showCalendarResults(activity, calendarResults, result, language)
                    }
                }
            }, false))
            calendarCard.addView(calendarResults)
        }
        val mobData = services.optJSONObject("mobility")?.optJSONObject("data")
        val studentMobs = mobData?.optJSONArray("studentMobilities") ?: JSONArray()
        if (showComms) {
            renderSectionIssue(activity, content, services, "mobility", refreshExtras)
        }
        if (showComms && studentMobs.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.mobility_title))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until studentMobs.length()) {
                val m = studentMobs.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(m.opt("institution"), language).ifEmpty { StudentServices.text(m, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.localized(m.opt("programme"), language), Tone.MUTED)
                tray.addView(box)
            }
        }
        val guideData = services.optJSONObject("campusGuide")?.optJSONObject("data")
        val dorms = guideData?.optJSONArray("dormitories") ?: JSONArray()
        val buildings = guideData?.optJSONArray("buildings") ?: JSONArray()
        if (showCampus) {
            renderSectionIssue(activity, content, services, "campusGuide", refreshExtras)
        }
        if (showCampus && (dorms.length() > 0 || buildings.length() > 0)) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.campus_guide_title))
            val tray = UiHelper.tray(activity, content)
            var idx = 0
            for (i in 0 until dorms.length()) {
                val d = dorms.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(d.opt("name"), language).ifEmpty { StudentServices.text(d, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.localized(d.opt("short_name"), language).ifEmpty { StudentServices.text(d, "address") }, Tone.MUTED)
                val dormId = StudentServices.text(d, "id")
                if (dormId.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    UiHelper.note(activity, box, activity.getString(R.string.dormitory_details_hint), Tone.MUTED)
                    box.setOnClickListener {
                        if (activity.isDemo()) {
                            showDormitoryDetails(activity, title, DemoStudentServices.demoDormitoryDetail(dormId), language)
                        } else {
                            activity.universityRead({ client ->
                                ToolServiceData.fetchDormitoryDetail(client, dormId)
                            }) { detail ->
                                showDormitoryDetails(activity, title, detail, language)
                            }
                        }
                    }
                }
                tray.addView(box)
            }
            for (i in 0 until buildings.length()) {
                val b = buildings.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(b.opt("name"), language).ifEmpty { StudentServices.text(b, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(b, "postal_address"), Tone.MUTED)
                val buildingId = StudentServices.text(b, "id")
                if (buildingId.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    UiHelper.note(activity, box, activity.getString(R.string.campus_building_rooms_hint), Tone.MUTED)
                    box.setOnClickListener {
                        fun showRooms(rooms: JSONArray) {
                            if (rooms.length() == 0) {
                                MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(R.string.campus_rooms_empty).setPositiveButton(android.R.string.ok, null).show()
                            } else {
                                val labels = (0 until rooms.length()).map { index ->
                                    val room = rooms.getJSONObject(index)
                                    StudentServices.text(room, "number").ifEmpty { StudentServices.text(room, "id") }
                                }.toTypedArray()
                                val dialog = MaterialAlertDialogBuilder(activity).setTitle(title).setItems(labels) { _, index ->
                                    val roomId = StudentServices.text(rooms.optJSONObject(index), "id")
                                    if (roomId.isNotEmpty()) showRoomSchedule(activity, roomId, language)
                                }.setNegativeButton(android.R.string.cancel, null)
                                if (rooms.length() == 100) dialog.setTitle("$title · ${activity.getString(R.string.campus_rooms_limited)}")
                                dialog.show()
                            }
                        }
                        if (activity.isDemo()) showRooms(DemoStudentServices.demoBuildingRooms(buildingId))
                        else activity.universityRead({ client -> ToolServiceData.fetchBuildingRooms(client, buildingId) }, ::showRooms)
                    }
                }
                tray.addView(box)
            }
        }
        val periods = guideData?.optJSONArray("allocationPeriods") ?: JSONArray()
        if (showCampus && periods.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until periods.length()) {
                val ap = periods.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val apId = StudentServices.text(ap, "id")
                val title = StudentServices.localized(ap.opt("name") ?: ap.opt("status_name"), language).ifEmpty { apId }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                val desc = StudentServices.localized(ap.opt("description") ?: ap.opt("status_desc"), language)
                if (desc.isNotEmpty()) UiHelper.note(activity, box, desc, Tone.MUTED)
                if (apId.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    UiHelper.note(activity, box, activity.getString(R.string.allocation_period_hint), Tone.MUTED)
                    box.setOnClickListener {
                        if (activity.isDemo()) {
                            showAllocationPeriodDetails(activity, title, DemoStudentServices.demoAllocationPeriodDetail(apId), language)
                        } else {
                            activity.universityRead({ client ->
                                ToolServiceData.fetchAllocationPeriodDetail(client, apId)
                            }) { detail ->
                                showAllocationPeriodDetails(activity, title, detail, language)
                            }
                        }
                    }
                }
                tray.addView(box)
            }
        }
        val chapters = guideData?.optJSONArray("guideChapters") ?: JSONArray()
        if (showCampus && chapters.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            var cIdx = 0
            for (i in 0 until chapters.length()) {
                val ch = chapters.optJSONObject(i) ?: continue
                val chTitle = StudentServices.localized(ch.opt("title"), language).ifEmpty { StudentServices.text(ch, "id") }
                val pages = ch.optJSONArray("pages") ?: JSONArray()
                for (j in 0 until pages.length()) {
                    val pg = pages.optJSONObject(j) ?: continue
                    if (cIdx++ > 0) UiHelper.trayDivider(activity, tray)
                    val box = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                    }
                    val pgId = StudentServices.text(pg, "id")
                    val pgTitle = StudentServices.localized(pg.opt("title"), language).ifEmpty { pgId }
                    UiHelper.add(activity, box, pgTitle, 15, Tone.INK, true)
                    UiHelper.note(activity, box, activity.getString(R.string.guide_chapter_title, chTitle), Tone.MUTED)
                    if (pgId.isNotEmpty()) {
                        box.isClickable = true
                        box.isFocusable = true
                        UiHelper.note(activity, box, activity.getString(R.string.guide_page_hint), Tone.MUTED)
                        box.setOnClickListener {
                            if (activity.isDemo()) {
                                showGuidePageDetails(activity, pgTitle, DemoStudentServices.demoGuidePage(pgId), language)
                            } else {
                                activity.universityRead({ client ->
                                    ToolServiceData.fetchGuidePage(client, pgId, language)
                                }) { detail ->
                                    showGuidePageDetails(activity, pgTitle, detail, language)
                                }
                            }
                        }
                    }
                    tray.addView(box)
                }
            }
        }
        if (showCampus) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.campus_guide_title))
            val searchCard = UiHelper.card(activity, content)
            val courseQuery = UiHelper.searchField(activity, searchCard, activity.getString(R.string.campus_course_search_hint), "", activity.getString(R.string.campus_course_search_hint), null)
            val courseResults = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            searchCard.addView(UiHelper.button(activity, activity.getString(R.string.staff_search_button), {
                val query = courseQuery.text.toString().trim()
                if (query.length !in 2..80) courseQuery.error = activity.getString(R.string.staff_search_invalid)
                else if (activity.isDemo()) showCourseResults(activity, courseResults, DemoStudentServices.demoCourseSearch(query), language)
                else activity.universityRead({ client -> ToolServiceData.searchCourses(client, query, language) }) { result ->
                    if (courseResults.isAttachedToWindow) showCourseResults(activity, courseResults, result, language)
                }
            }, false))
            searchCard.addView(courseResults)
            val roomQuery = UiHelper.searchField(activity, searchCard, activity.getString(R.string.campus_room_id_hint), "", activity.getString(R.string.campus_room_id_hint), null)
            searchCard.addView(UiHelper.button(activity, activity.getString(R.string.campus_room_schedule), {
                val id = roomQuery.text.toString().trim()
                if (!id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) roomQuery.error = activity.getString(R.string.campus_room_id_invalid)
                else showRoomSchedule(activity, id, language)
            }, false))
        }
        val commData = services.optJSONObject("communications")?.optJSONObject("data")
        val statements = commData?.optJSONArray("statements") ?: JSONArray()
        val notifications = commData?.optJSONArray("notifications") ?: JSONArray()
        val surveys = commData?.optJSONArray("surveys") ?: JSONArray()
        val messages = commData?.optJSONArray("messages") ?: JSONArray()
        if (showComms) {
            renderSectionIssue(activity, content, services, "communications", refreshExtras)
        }
        if (showComms && (statements.length() > 0 || notifications.length() > 0 || surveys.length() > 0 || messages.length() > 0)) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.communications_title))
            val tray = UiHelper.tray(activity, content)
            var idx = 0
            for (i in 0 until statements.length()) {
                val s = statements.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                UiHelper.add(activity, box, StudentServices.text(s, "subject"), 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(s, "content"), Tone.MUTED)
                tray.addView(box)
            }
            for (i in 0 until surveys.length()) {
                val s = surveys.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val id = StudentServices.text(s, "id")
                val title = StudentServices.localized(s.opt("name"), language).ifEmpty { id }
                UiHelper.add(activity, box, activity.getString(R.string.survey_item_title, title), 15, Tone.INK, true)
                val status = when {
                    s.optBoolean("did_i_fill_out") -> activity.getString(R.string.survey_completed)
                    s.has("can_i_fill_out") && !s.optBoolean("can_i_fill_out") -> activity.getString(R.string.survey_unavailable)
                    s.has("can_i_fill_out") -> activity.getString(R.string.survey_to_fill)
                    else -> ""
                }
                UiHelper.note(activity, box, listOf(status, StudentServices.text(s, "end_date")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.survey_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        if (activity.isDemo()) showSurveyDetails(activity, title, DemoStudentServices.demoSurveyDetail(id), language)
                        else activity.universityRead({ client -> ToolServiceData.fetchSurveyDetail(client, id) }) { data ->
                            showSurveyDetails(activity, title, data, language)
                        }
                    }
                }
                tray.addView(box)
            }
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val id = StudentServices.text(m, "id")
                val title = StudentServices.text(m, "subject").ifEmpty { id }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, listOf(StudentServices.text(m, "status"), StudentServices.text(m, "date")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.mail_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        if (activity.isDemo()) showMailMessage(activity, title, DemoStudentServices.demoMailMessage(id))
                        else activity.universityRead({ client -> ToolServiceData.fetchMailMessage(client, id) }) { data ->
                            showMailMessage(activity, title, data)
                        }
                    }
                }
                tray.addView(box)
            }
            for (i in 0 until notifications.length()) {
                val n = notifications.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                UiHelper.add(activity, box, StudentServices.localized(n.opt("summary"), language).ifEmpty { StudentServices.text(n, "type") }, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(n, "created"), Tone.MUTED)
                tray.addView(box)
            }
        }
        val plcData = services.optJSONObject("placementAndSlips")?.optJSONObject("data")
        val plcTests = plcData?.optJSONArray("placementTests") ?: JSONArray()
        val slips = plcData?.optJSONArray("slipsToAnswer") ?: JSONArray()
        if (showStudies) {
            renderSectionIssue(activity, content, services, "placementAndSlips", refreshExtras)
        }
        if (showStudies && (plcTests.length() > 0 || slips.length() > 0)) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.placement_slips_title))
            val tray = UiHelper.tray(activity, content)
            var idx = 0
            for (i in 0 until plcTests.length()) {
                val pt = plcTests.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                val title = StudentServices.localized(pt.opt("name"), language).ifEmpty { StudentServices.text(pt, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                val score = listOfNotNull(
                    StudentServices.text(pt, "score").ifEmpty { StudentServices.text(pt, "points") }.takeIf { it.isNotEmpty() },
                    StudentServices.text(pt, "max_score").takeIf { it.isNotEmpty() }?.let { "/ $it" },
                    StudentServices.localized(pt.opt("level"), language).takeIf { it.isNotEmpty() }
                ).joinToString(" ")
                if (score.isNotEmpty()) UiHelper.note(activity, box, score, Tone.MUTED)
                tray.addView(box)
            }
            for (i in 0 until slips.length()) {
                val sl = slips.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
                }
                UiHelper.add(activity, box, StudentServices.localized(sl.opt("question"), language).ifEmpty { StudentServices.text(sl, "id") }, 15, Tone.INK, true)
                tray.addView(box)
            }
        }
        val anyRendered = (showStudies && (regs.length() > 0 || cart.length() > 0 || tokens.length() > 0 || exams.length() > 0 || theses.length() > 0 || programmes.length() > 0 || usedEcts.isNotEmpty() || events.length() > 0 ||
            primaryGroups.length() > 0 || studentMobs.length() > 0 || plcTests.length() > 0 || slips.length() > 0)) ||
            (showCampus && (dorms.length() > 0 || buildings.length() > 0 || periods.length() > 0 || chapters.length() > 0)) ||
            (showComms && (statements.length() > 0 || notifications.length() > 0 || surveys.length() > 0 || messages.length() > 0))
        if (!anyRendered) {
            UiHelper.note(activity, content, activity.getString(if (statusEntry.has("fetchedAt")) R.string.lecturer_empty else R.string.services_load_hint), Tone.MUTED)
        }
    }

    internal fun showCourseResults(activity: MainActivity, content: LinearLayout, data: JSONObject, language: String) {
        content.removeAllViews()
        val rows = data.optJSONArray("courses") ?: JSONArray()
        if (rows.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.campus_courses_empty), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until rows.length()) {
            val course = rows.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
            }
            val title = StudentServices.localized(course.opt("name"), language).ifEmpty { StudentServices.text(course, "match") }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            val ects = StudentServices.text(course, "ects").takeIf { it.isNotEmpty() }?.let { activity.getString(R.string.campus_ects_approx, it) }.orEmpty()
            UiHelper.note(activity, box, listOf(StudentServices.text(course, "id"), ects).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
            val courseId = StudentServices.text(course, "id")
            if (courseId.isNotEmpty()) {
                UiHelper.note(activity, box, activity.getString(R.string.course_details_hint), Tone.MUTED)
                box.isClickable = true
                box.isFocusable = true
                box.setOnClickListener {
                    if (activity.isDemo()) showCourseDetails(activity, title, DemoStudentServices.demoCourseDetails(courseId), language)
                    else activity.universityRead({ client -> ToolServiceData.fetchCourseDetails(client, courseId) }) { result ->
                        showCourseDetails(activity, title, result, language)
                    }
                }
            }
            tray.addView(box)
        }
        if (data.optBoolean("hasMore")) UiHelper.note(activity, content, activity.getString(R.string.staff_search_more), Tone.MUTED)
    }

    private fun showCourseDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val parts = mutableListOf<String>()
        StudentServices.text(data, "lang_id").takeIf { it.isNotBlank() }?.let { parts.add(activity.getString(R.string.course_language, it)) }
        StudentServices.text(data, "ects").takeIf { it.isNotBlank() }?.let { parts.add(activity.getString(R.string.campus_ects_approx, it)) }
        for ((key, label) in listOf("description" to R.string.course_description, "learning_outcomes" to R.string.course_learning_outcomes, "assessment_criteria" to R.string.course_assessment)) {
            val text = ToolServiceData.courseText(data.opt(key), language)
            if (text.isNotBlank()) parts.add(activity.getString(label) + "\n" + text)
        }
        if (parts.isEmpty()) parts.add(activity.getString(R.string.course_details_empty))
        MaterialAlertDialogBuilder(activity)
            .setTitle(StudentServices.localized(data.opt("name"), language).ifEmpty { fallback })
            .setMessage(parts.joinToString("\n\n"))
            .setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showProgrammeDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val fields = listOf("faculty_name" to R.string.programme_faculty, "mode_of_studies" to R.string.programme_mode,
            "level_of_studies" to R.string.programme_level, "duration" to R.string.programme_duration,
            "professional_status" to R.string.programme_qualifications)
        val lines = fields.mapNotNull { (key, label) ->
            ToolServiceData.courseText(data.opt(key), language).takeIf { it.isNotBlank() }?.let { activity.getString(label) + ": " + it }
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(StudentServices.localized(data.opt("name"), language).ifEmpty { fallback })
            .setMessage(lines.ifEmpty { listOf(activity.getString(R.string.programme_details_empty)) }.joinToString("\n\n"))
            .setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showProgrammeStages(activity: MainActivity, title: String, data: JSONObject, language: String) {
        val stages = data.optJSONArray("stages") ?: JSONArray()
        if (!data.optBoolean("stages_available") || stages.length() == 0) {
            val message = if (!data.optBoolean("stages_available") || data.optBoolean("stages_unrecognized")) R.string.programme_stages_unavailable else R.string.programme_stages_empty
            MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val ids = (0 until stages.length()).map { StudentServices.text(stages.optJSONObject(it), "id") }.toTypedArray()
        val heading = if (data.optBoolean("stages_truncated") || data.optBoolean("stages_unrecognized"))
            "$title · ${activity.getString(R.string.programme_stages_partial)}" else title
        MaterialAlertDialogBuilder(activity).setTitle(heading).setItems(ids) { _, index ->
            val id = ids[index]
            fun show(stage: JSONObject) {
                val name = StudentServices.localized(stage.opt("name"), language).ifEmpty { id }
                MaterialAlertDialogBuilder(activity).setTitle(id).setMessage(name).setPositiveButton(android.R.string.ok, null).show()
            }
            if (activity.isDemo()) show(DemoStudentServices.demoStudyStage(id))
            else activity.universityRead({ client -> ToolServiceData.fetchStudyStage(client, id) }, ::show)
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    internal fun showTokenDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        StudentServices.localized(data.opt("message"), language).takeIf { it.isNotBlank() }?.let { lines.add(it) }
        val rounds = data.optJSONArray("rounds") ?: JSONArray()
        if (!data.optBoolean("rounds_available")) lines.add(activity.getString(R.string.token_rounds_unavailable))
        else if (rounds.length() == 0) lines.add(activity.getString(R.string.registration_rounds_empty))
        for (i in 0 until rounds.length()) {
            val round = rounds.optJSONObject(i) ?: continue
            val parts = mutableListOf<String>()
            StudentServices.localized(round.opt("name"), language).ifEmpty { StudentServices.text(round, "id") }.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            val start = StudentServices.text(round, "start_date")
            val end = StudentServices.text(round, "end_date")
            if (start.isNotEmpty() || end.isNotEmpty()) parts.add("${start.ifEmpty { "—" }} – ${end.ifEmpty { "—" }}")
            if (round.has("selection_limit")) parts.add(activity.getString(R.string.token_selection_limit, round.optInt("selection_limit")))
            if (round.optBoolean("is_prioritized")) parts.add(activity.getString(R.string.token_prioritized))
            if (round.optBoolean("is_only_entitled")) parts.add(activity.getString(R.string.token_entitled_only))
            if (parts.isNotEmpty()) lines.add(parts.joinToString(" · "))
        }
        if (data.optBoolean("rounds_truncated")) lines.add(activity.getString(R.string.token_rounds_limited))
        MaterialAlertDialogBuilder(activity).setTitle(StudentServices.localized(data.opt("description"), language).ifEmpty { fallback })
            .setMessage(lines.joinToString("\n\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showRoomSchedule(activity: MainActivity, roomId: String, language: String) {
        fun show(data: JSONObject) {
            val lessons = data.optJSONArray("lessons") ?: JSONArray()
            val rows = (0 until lessons.length()).mapNotNull { index ->
                val lesson = lessons.optJSONObject(index) ?: return@mapNotNull null
                val title = StudentServices.localized(lesson.opt("name"), language)
                val classType = StudentServices.localized(lesson.opt("classtype_name"), language)
                    .takeIf { it.isNotEmpty() && !title.contains(it, ignoreCase = true) }
                listOfNotNull(
                    LecturerServices.lessonSpan(StudentServices.text(lesson, "start_time"), StudentServices.text(lesson, "end_time"), language).takeIf { it.isNotEmpty() },
                    title.takeIf { it.isNotEmpty() },
                    classType
                ).joinToString(" · ")
            }
            MaterialAlertDialogBuilder(activity).setTitle(activity.getString(R.string.campus_room_title, StudentServices.text(data, "number").ifEmpty { roomId }))
                .setMessage(rows.ifEmpty { listOf(activity.getString(R.string.campus_room_schedule_empty)) }.joinToString("\n\n"))
                .setPositiveButton(android.R.string.ok, null).show()
        }
        if (activity.isDemo()) show(DemoStudentServices.demoRoomSchedule(roomId))
        else activity.universityRead({ client -> ToolServiceData.fetchRoomSchedule(client, roomId, java.time.LocalDate.now(UsosClient.ZONE).toString()) }, ::show)
    }

    internal fun showCalendarResults(activity: MainActivity, content: LinearLayout, data: JSONObject, language: String) {
        content.removeAllViews()
        val events = data.optJSONArray("events") ?: JSONArray()
        if (events.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.calendar_events_empty), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
            }
            val id = StudentServices.text(event, "id")
            val title = StudentServices.localized(event.opt("name"), language).ifEmpty { id }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            UiHelper.note(activity, box, listOf(StudentServices.text(event, "start_date"), StudentServices.text(event, "end_date")).filter { it.isNotEmpty() }.joinToString(" – "), Tone.MUTED)
            if (id.isNotEmpty()) {
                UiHelper.note(activity, box, activity.getString(R.string.calendar_event_hint), Tone.MUTED)
                box.isClickable = true; box.isFocusable = true
                box.setOnClickListener { showCalendarEvent(activity, id, title, language) }
            }
            tray.addView(box)
        }
        if (data.optBoolean("truncated")) UiHelper.note(activity, content, activity.getString(R.string.calendar_events_limited), Tone.MUTED)
    }

    internal fun showCalendarEvent(activity: MainActivity, id: String, fallback: String, language: String) {
        fun show(event: JSONObject) {
            val lines = mutableListOf<String>()
            val dates = listOf(StudentServices.text(event, "start_date"), StudentServices.text(event, "end_date")).filter { it.isNotEmpty() }
            if (dates.isNotEmpty()) lines.add(dates.joinToString(" – "))
            StudentServices.localized(event.opt("faculty_name"), language).takeIf { it.isNotBlank() }?.let { lines.add(activity.getString(R.string.calendar_event_faculty, it)) }
            StudentServices.text(event, "type").takeIf { it.isNotBlank() }?.let { lines.add(activity.getString(R.string.calendar_event_type, it)) }
            if (event.has("is_day_off")) lines.add(activity.getString(if (event.optBoolean("is_day_off")) R.string.calendar_day_off else R.string.calendar_not_day_off))
            if (lines.isEmpty()) lines.add(activity.getString(R.string.calendar_event_empty))
            MaterialAlertDialogBuilder(activity).setTitle(StudentServices.localized(event.opt("name"), language).ifEmpty { fallback })
                .setMessage(lines.joinToString("\n\n")).setPositiveButton(android.R.string.ok, null).show()
        }
        if (activity.isDemo()) show(DemoStudentServices.demoCalendarEvent(id))
        else activity.universityRead({ client -> ToolServiceData.fetchCalendarEvent(client, id) }, ::show)
    }

    internal fun showSurveyDetails(activity: MainActivity, fallbackTitle: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        StudentServices.text(data, "headline").takeIf { it.isNotBlank() }?.let { lines.add(it) }
        listOf(
            StudentServices.localized(data.opt("course_name"), language), StudentServices.text(data, "lecturer"),
            StudentServices.localized(data.opt("faculty_name"), language),
            listOf(StudentServices.text(data, "start_date"), StudentServices.text(data, "end_date")).filter { it.isNotEmpty() }.joinToString(" – ")
        ).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { lines.add(it.joinToString(" · ")) }
        if (data.has("filled_out_count") && data.has("entitled_count")) {
            lines.add(activity.getString(R.string.survey_responses, data.optInt("filled_out_count"), data.optInt("entitled_count")))
        }
        val questions = data.optJSONArray("questions") ?: JSONArray()
        if (questions.length() == 0) lines.add(activity.getString(R.string.survey_questions_empty))
        for (i in 0 until questions.length()) {
            val q = questions.optJSONObject(i) ?: continue
            val answers = q.optJSONArray("answers") ?: JSONArray()
            val answerText = (0 until answers.length()).joinToString("\n") { "• " + answers.optString(it) }
            lines.add(listOf("${StudentServices.text(q, "number")} ${StudentServices.text(q, "text")}".trim(), answerText).filter { it.isNotEmpty() }.joinToString("\n"))
        }
        if (data.optBoolean("questions_truncated")) lines.add(activity.getString(R.string.survey_questions_limited))
        val title = StudentServices.localized(data.opt("name"), language).ifEmpty { fallbackTitle }
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(lines.joinToString("\n\n"))
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.survey_open_usosweb) { _, _ ->
                UiHelper.browser(activity, "https://usosweb.vistula.edu.pl/")
            }.show()
    }

    internal fun showMailMessage(activity: MainActivity, fallbackTitle: String, data: JSONObject) {
        val lines = mutableListOf<String>()
        val meta = listOf(StudentServices.text(data, "status"), StudentServices.text(data, "date"),
            if (data.has("recipients_count")) activity.getString(R.string.mail_recipients, data.optInt("recipients_count")) else "")
            .filter { it.isNotEmpty() }.joinToString(" · ")
        if (meta.isNotEmpty()) lines.add(meta)
        lines.add(StudentServices.text(data, "content").ifEmpty { activity.getString(R.string.mail_content_empty) })
        if (data.optBoolean("content_truncated")) lines.add(activity.getString(R.string.mail_content_limited))
        val attachments = data.optJSONArray("attachments") ?: JSONArray()
        val names = (0 until attachments.length()).mapNotNull { index ->
            val a = attachments.optJSONObject(index) ?: return@mapNotNull null
            val size = if (a.has("size")) "${(a.optInt("size") + 1023) / 1024} KB" else ""
            listOf(StudentServices.text(a, "filename").ifEmpty { StudentServices.text(a, "id") }, size).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        if (names.isNotEmpty()) lines.add(activity.getString(R.string.mail_attachments) + "\n" + names.joinToString("\n") { "📎 $it" })
        val openable = (0 until attachments.length()).mapNotNull { attachments.optJSONObject(it) }
            .filter { StudentServices.text(it, "url").isNotEmpty() }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(StudentServices.text(data, "subject").ifEmpty { fallbackTitle })
            .setMessage(lines.joinToString("\n\n"))
            .setPositiveButton(android.R.string.ok, null)
        if (openable.isNotEmpty()) {
            dialog.setNeutralButton(R.string.mail_attachment_open) { _, _ ->
                val labels = openable.map { StudentServices.text(it, "filename").ifEmpty { StudentServices.text(it, "id") } }.toTypedArray()
                MaterialAlertDialogBuilder(activity).setTitle(R.string.mail_attachments).setItems(labels) { _, index ->
                    UiHelper.browser(activity, StudentServices.text(openable[index], "url"))
                }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }
        dialog.show()
    }

    internal fun showExamDetails(activity: MainActivity, fallbackTitle: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        StudentServices.localized(data.opt("description"), language).takeIf { it.isNotBlank() }?.let { lines.add(it) }
        val start = StudentServices.text(data, "registration_start")
        val end = StudentServices.text(data, "registration_end")
        if (start.isNotEmpty() || end.isNotEmpty()) lines.add(activity.getString(R.string.exam_registration_window, start.ifEmpty { "—" }, end.ifEmpty { "—" }))
        val groups = data.optJSONArray("groups") ?: JSONArray()
        if (groups.length() == 0) lines.add(activity.getString(R.string.exam_groups_empty))
        for (i in 0 until groups.length()) {
            val group = groups.optJSONObject(i) ?: continue
            val parts = listOf(
                StudentServices.text(group, "number").takeIf { it.isNotEmpty() }?.let { activity.getString(R.string.exam_group_number, it) }.orEmpty(),
                LecturerServices.lessonSpan(StudentServices.text(group, "exam_start"), StudentServices.text(group, "exam_end"), language),
                StudentServices.text(group, "room_number").takeIf { it.isNotEmpty() }?.let { activity.getString(R.string.campus_room_title, it) }.orEmpty()
            ).filter { it.isNotEmpty() }
            if (parts.isNotEmpty()) lines.add(parts.joinToString(" · "))
        }
        if (data.optBoolean("groups_truncated")) lines.add(activity.getString(R.string.exam_groups_limited))
        val title = StudentServices.localized(data.opt("name"), language).ifEmpty { fallbackTitle }
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(lines.joinToString("\n\n"))
            .setPositiveButton(android.R.string.ok, null).show()
    }

    fun showStaffScheduleDialog(activity: MainActivity, fullName: String, profile: JSONObject, lessons: JSONArray, language: String) {
        val lines = mutableListOf<String>()
        StudentServices.text(profile, "room").takeIf { it.isNotEmpty() }?.let { lines.add(activity.getString(R.string.staff_office, it)) }
        StudentServices.localized(profile.opt("office_hours"), language).takeIf { it.isNotEmpty() }?.let { lines.add(it) }
        lines.add(activity.getString(R.string.staff_schedule_title))
        if (lessons.length() == 0) lines.add(activity.getString(R.string.staff_schedule_empty))
        for (n in 0 until lessons.length()) {
            val lesson = lessons.optJSONObject(n) ?: continue
            val title = StudentServices.localized(lesson.opt("name"), language)
            val classType = StudentServices.localized(lesson.opt("classtype_name"), language)
                .takeIf { it.isNotEmpty() && !title.contains(it, ignoreCase = true) }
            lines.add(listOfNotNull(
                LecturerServices.lessonSpan(StudentServices.text(lesson, "start_time"), StudentServices.text(lesson, "end_time"), language).takeIf { it.isNotEmpty() },
                title.takeIf { it.isNotEmpty() },
                classType,
                StudentServices.text(lesson, "room_number").takeIf { it.isNotEmpty() }
            ).joinToString(" · "))
        }
        MaterialAlertDialogBuilder(activity).setTitle(fullName).setMessage(lines.joinToString("\n\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showGroupDetails(activity: MainActivity, title: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        val participants = data.optJSONArray("participants") ?: JSONArray()
        val lecturers = data.optJSONArray("lecturers") ?: JSONArray()
        if (lecturers.length() > 0) {
            lines.add(activity.getString(R.string.lecturer_dlg_lecturers))
            for (i in 0 until lecturers.length()) {
                val l = lecturers.optJSONObject(i) ?: continue
                lines.add("• " + listOf(StudentServices.text(l, "first_name"), StudentServices.text(l, "last_name")).filter { it.isNotBlank() }.joinToString(" "))
            }
        }
        lines.add(activity.getString(R.string.lecturer_dlg_participants, data.optInt("participantsTotal", participants.length())))
        if (participants.length() == 0) lines.add(activity.getString(R.string.lecturer_dlg_no_participants))
        for (i in 0 until participants.length()) {
            val p = participants.optJSONObject(i) ?: continue
            val name = listOf(StudentServices.text(p, "first_name"), StudentServices.text(p, "last_name")).filter { it.isNotBlank() }.joinToString(" ")
            val num = StudentServices.text(p, "student_number").takeIf { it.isNotEmpty() }?.let { "($it)" }.orEmpty()
            lines.add("• $name $num".trim())
        }
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(lines.joinToString("\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showNodeDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        val name = StudentServices.localized(data.opt("name"), language).ifEmpty { fallback }
        val type = StudentServices.text(data, "type")
        if (type.isNotEmpty()) lines.add(activity.getString(R.string.lecturer_dlg_type, type))
        val desc = StudentServices.localized(data.opt("description"), language)
        if (desc.isNotEmpty()) lines.add(desc)
        if (data.has("points_min") || data.has("points_max")) {
            lines.add(activity.getString(R.string.lecturer_dlg_points, data.optDouble("points_min", 0.0).toString(), data.optDouble("points_max", 0.0).toString()))
        }
        val hist = data.optJSONArray("histogram") ?: JSONArray()
        if (hist.length() > 0) {
            lines.add("\n" + activity.getString(R.string.lecturer_dlg_distribution))
            for (i in 0 until hist.length()) {
                val h = hist.optJSONObject(i) ?: continue
                lines.add("${StudentServices.text(h, "label")}: ${h.optInt("count", 0)}")
            }
        }
        MaterialAlertDialogBuilder(activity).setTitle(name).setMessage(lines.joinToString("\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showAttendanceDetails(activity: MainActivity, title: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        val entries = data.optJSONArray("entries") ?: JSONArray()
        lines.add(activity.getString(R.string.lecturer_dlg_attendance_header, StudentServices.text(data, "date"), StudentServices.text(data, "mode")))
        lines.add("\n" + activity.getString(R.string.lecturer_dlg_students, data.optInt("entriesTotal", entries.length())))
        if (entries.length() == 0) lines.add(activity.getString(R.string.lecturer_dlg_no_entries))
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val name = listOf(StudentServices.text(e, "first_name"), StudentServices.text(e, "last_name")).filter { it.isNotBlank() }.joinToString(" ")
            val num = StudentServices.text(e, "student_number").takeIf { it.isNotEmpty() }?.let { "($it)" }.orEmpty()
            val mode = StudentServices.text(e, "attendance_mode")
            val comment = StudentServices.text(e, "comment").takeIf { it.isNotEmpty() }?.let { " - $it" }.orEmpty()
            lines.add("• $name $num: $mode$comment")
        }
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(lines.joinToString("\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showThesisDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        val title = StudentServices.localized(data.opt("title") ?: data.opt("titles"), language).ifEmpty { fallback }
        val type = StudentServices.text(data, "type")
        if (type.isNotEmpty()) lines.add(activity.getString(R.string.lecturer_dlg_type, type))
        val status = StudentServices.text(data, "status")
        if (status.isNotEmpty()) lines.add(activity.getString(R.string.lecturer_dlg_status, status))
        val sups = data.optJSONArray("supervisors") ?: JSONArray()
        if (sups.length() > 0) {
            val names = (0 until sups.length()).map { sups.optString(it) }.filter { it.isNotBlank() }.joinToString(", ")
            lines.add(activity.getString(R.string.thesis_supervisors, names))
        }
        val authors = data.optJSONArray("authors") ?: JSONArray()
        if (authors.length() > 0) {
            val names = (0 until authors.length()).map { authors.optString(it) }.filter { it.isNotBlank() }.joinToString(", ")
            lines.add(activity.getString(R.string.thesis_authors, names))
        }
        val fac = StudentServices.localized(data.opt("faculty_name"), language)
        if (fac.isNotEmpty()) lines.add(activity.getString(R.string.payments_faculty, fac))
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(lines.joinToString("\n\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showDormitoryDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        val name = StudentServices.localized(data.opt("name"), language).ifEmpty { fallback }
        val shortName = StudentServices.localized(data.opt("short_name"), language)
        if (shortName.isNotEmpty()) lines.add(activity.getString(R.string.lecturer_dlg_short_name, shortName))
        val addr = StudentServices.text(data, "address")
        if (addr.isNotEmpty()) lines.add(activity.getString(R.string.lecturer_dlg_address, addr))
        val desc = StudentServices.localized(data.opt("description"), language)
        if (desc.isNotEmpty()) lines.add(activity.getString(R.string.lecturer_dlg_description, desc))
        MaterialAlertDialogBuilder(activity).setTitle(name).setMessage(lines.ifEmpty { listOf(activity.getString(R.string.lecturer_dlg_no_extra)) }.joinToString("\n\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showAllocationPeriodDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        val name = StudentServices.localized(data.opt("status_name"), language).ifEmpty { fallback }
        val desc = StudentServices.localized(data.opt("status_desc"), language)
        if (desc.isNotEmpty()) lines.add(desc)
        val start = StudentServices.text(data, "start_date")
        val end = StudentServices.text(data, "end_date")
        if (start.isNotEmpty() || end.isNotEmpty()) lines.add(activity.getString(R.string.lecturer_dlg_term, start, end))
        MaterialAlertDialogBuilder(activity).setTitle(name).setMessage(lines.joinToString("\n\n")).setPositiveButton(android.R.string.ok, null).show()
    }

    internal fun showGuidePageDetails(activity: MainActivity, fallback: String, data: JSONObject, language: String) {
        val lines = mutableListOf<String>()
        val title = StudentServices.localized(data.opt("title"), language).ifEmpty { fallback }
        val entries = data.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val eTitle = StudentServices.localized(e.opt("title"), language)
            val eContent = StudentServices.text(e, "content")
            if (eTitle.isNotEmpty()) lines.add("• $eTitle")
            if (eContent.isNotEmpty()) lines.add(eContent)
            lines.add("")
        }
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(lines.ifEmpty { listOf(activity.getString(R.string.lecturer_dlg_no_content)) }.joinToString("\n")).setPositiveButton(android.R.string.ok, null).show()
    }

}
