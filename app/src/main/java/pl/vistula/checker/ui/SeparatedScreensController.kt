package pl.vistula.checker.ui

import android.content.Context
import android.widget.LinearLayout
import androidx.core.view.isEmpty
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.DemoStudentServices
import pl.vistula.checker.LecturerWriteActions
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.ToolServiceData
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.AccountRole
import pl.vistula.checker.core.CampusAffiliation
import pl.vistula.checker.core.LecturerServices
import pl.vistula.checker.core.StudentServices

/**
 * Dedicated single-purpose Android screen controllers for each separated card in More.
 * Each screen refreshes only its own USOS service(s) and displays clear scope prompts.
 */
object SeparatedScreensController {
    private fun rowBox(activity: MainActivity): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(UiHelper.dp(activity, 16), UiHelper.dp(activity, 12), UiHelper.dp(activity, 16), UiHelper.dp(activity, 12))
    }

    private fun status(
        activity: MainActivity,
        content: LinearLayout,
        services: JSONObject,
        key: String,
        requiredScope: String? = null,
        onRetry: Runnable
    ) {
        val entry = services.optJSONObject(key) ?: JSONObject()
        ApiStatusUi.renderServiceStatus(activity, content, entry, requiredScope, onRetry)
    }

    private fun requireLecturer(activity: MainActivity, content: LinearLayout, state: JSONObject, titleRes: Int): Boolean {
        if (AccountRole.lecturer(state)) return true
        ToolScreenUi.header(activity, content, titleRes, null)
        val box = UiHelper.section(activity, content)
        UiHelper.add(activity, box, activity.getString(titleRes), 17, Tone.INK, true)
        UiHelper.note(activity, box, activity.getString(R.string.lecturer_role_required), Tone.MUTED)
        box.addView(UiHelper.button(activity, activity.getString(R.string.nav_home), { activity.navigate(Tabs.HOME) }, true))
        return false
    }

    fun renderRegistrations(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("registrations", "tokenRegistrations") }
        ToolScreenUi.header(activity, content, R.string.registrations_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.registrations_desc), Tone.MUTED)
        status(activity, content, services, "registrations", "studies", refresh)
        val regData = services.optJSONObject("registrations")?.optJSONObject("data")
        val regs = regData?.optJSONArray("registrations") ?: JSONArray()
        val cart = regData?.optJSONArray("cart") ?: JSONArray()
        if (regs.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.registrations_heading))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until regs.length()) {
                val r = regs.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                val desc = StudentServices.localized(r.opt("description"), lang).ifEmpty { StudentServices.text(r, "id") }
                UiHelper.add(activity, box, desc, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(r, "status"), Tone.MUTED)
                val id = StudentServices.text(r, "id")
                if (id.isNotEmpty()) {
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        fun showRounds(rounds: JSONArray) {
                            val lines = (0 until rounds.length()).mapNotNull { idx ->
                                val round = rounds.optJSONObject(idx) ?: return@mapNotNull null
                                listOf(
                                    StudentServices.localized(round.opt("name"), lang),
                                    StudentServices.text(round, "status"),
                                    LecturerServices.lessonSpan(StudentServices.text(round, "start_date"), StudentServices.text(round, "end_date"), lang)
                                ).filter { it.isNotEmpty() }.joinToString(" · ")
                            }
                            MaterialAlertDialogBuilder(activity).setTitle(desc)
                                .setMessage(lines.ifEmpty { listOf(activity.getString(R.string.registration_rounds_empty)) }.joinToString("\n\n"))
                                .setPositiveButton(android.R.string.ok, null).show()
                        }
                        if (activity.isDemo()) showRounds(DemoStudentServices.demoRegistrationRounds(id))
                        else activity.universityRead({ client -> ToolServiceData.fetchRegistrationRounds(client, id) }, ::showRounds)
                    }
                }
                tray.addView(box)
            }
        }
        if (cart.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.registrations_cart_heading))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until cart.length()) {
                val item = cart.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                UiHelper.add(activity, box, StudentServices.localized(item.opt("course_name"), lang).ifEmpty { StudentServices.text(item, "course_id") }, 15, Tone.INK, true)
                UiHelper.note(activity, box, listOf(StudentServices.text(item, "term_id"), StudentServices.text(item, "user_registration_status")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
                tray.addView(box)
            }
        }
        UiHelper.sectionLabel(activity, content, activity.getString(R.string.token_registrations_title))
        status(activity, content, services, "tokenRegistrations", "studies", refresh)
        val tokens = services.optJSONObject("tokenRegistrations")?.optJSONObject("data")?.optJSONArray("registrations") ?: JSONArray()
        if (tokens.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.token_registrations_empty), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until tokens.length()) {
                val item = tokens.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                val title = StudentServices.localized(item.opt("description"), lang).ifEmpty { StudentServices.text(item, "id") }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(item, "status"), Tone.MUTED)
                val id = StudentServices.text(item, "id")
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.token_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        if (activity.isDemo()) LecturerScreenController.showTokenDetails(activity, title, DemoStudentServices.demoTokenRegistrationDetails(id), lang)
                        else activity.universityRead({ client -> ToolServiceData.fetchTokenRegistrationDetails(client, id) }) { data ->
                            LecturerScreenController.showTokenDetails(activity, title, data, lang)
                        }
                    }
                }
                tray.addView(box)
            }
        }
    }

    fun renderExams(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("exams") }
        ToolScreenUi.header(activity, content, R.string.exams_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.exams_desc), Tone.MUTED)
        status(activity, content, services, "exams", "studies", refresh)
        val exams = services.optJSONObject("exams")?.optJSONObject("data")?.optJSONArray("exams") ?: JSONArray()
        if (exams.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.services_not_loaded), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until exams.length()) {
            val e = exams.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            val title = StudentServices.localized(e.opt("course_name"), lang).ifEmpty { StudentServices.text(e, "id") }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            UiHelper.note(activity, box, StudentServices.text(e, "term_id"), Tone.MUTED)
            val id = StudentServices.text(e, "id")
            if (id.isNotEmpty()) {
                UiHelper.note(activity, box, activity.getString(R.string.exam_details_hint), Tone.MUTED)
                box.isClickable = true
                box.isFocusable = true
                box.setOnClickListener {
                    if (activity.isDemo()) LecturerScreenController.showExamDetails(activity, title, DemoStudentServices.demoExamDetails(id), lang)
                    else activity.universityRead({ client -> ToolServiceData.fetchExamDetails(client, id) }) { data ->
                        LecturerScreenController.showExamDetails(activity, title, data, lang)
                    }
                }
            }
            tray.addView(box)
        }
    }

    fun renderProgrammes(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("programmes") }
        ToolScreenUi.header(activity, content, R.string.programmes_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.programmes_desc), Tone.MUTED)
        status(activity, content, services, "programmes", "studies", refresh)
        val data = services.optJSONObject("programmes")?.optJSONObject("data")
            ?: services.optJSONObject("academicCalendar")?.optJSONObject("data")
        val programmes = data?.optJSONArray("programmes") ?: JSONArray()
        val usedEcts = data?.optString("usedEcts").orEmpty()
        val primaryGroups = data?.optJSONArray("primaryGroups") ?: JSONArray()
        val customGroups = data?.optJSONArray("customGroups") ?: JSONArray()
        if (usedEcts.isNotEmpty()) {
            val ectsCard = UiHelper.section(activity, content)
            UiHelper.add(activity, ectsCard, "ECTS: $usedEcts", 17, Tone.INK, true)
        }
        if (programmes.length() > 0) {
            UiHelper.sectionLabel(activity, content, activity.getString(R.string.programmes_title))
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until programmes.length()) {
                val p = programmes.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                val id = StudentServices.text(p, "programme_id")
                val title = StudentServices.localized(p.opt("programme_name"), lang).ifEmpty { id }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, listOf(StudentServices.text(p, "status"), StudentServices.text(p, "admission_date")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.programme_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        val spId = StudentServices.text(p, "id")
                        val choices = if (spId.isNotEmpty()) {
                            arrayOf(activity.getString(R.string.programme_details_action), activity.getString(R.string.programme_stages_action))
                        } else arrayOf(activity.getString(R.string.programme_details_action))
                        MaterialAlertDialogBuilder(activity).setTitle(title).setItems(choices) { _, selected ->
                            if (selected == 0) {
                                if (activity.isDemo()) LecturerScreenController.showProgrammeDetails(activity, title, DemoStudentServices.demoProgrammeDetails(id), lang)
                                else activity.universityRead({ client -> ToolServiceData.fetchProgrammeDetails(client, id) }) { detail ->
                                    LecturerScreenController.showProgrammeDetails(activity, title, detail, lang)
                                }
                            } else {
                                if (activity.isDemo()) LecturerScreenController.showProgrammeStages(activity, title, DemoStudentServices.demoStudentProgrammeStages(), lang)
                                else activity.universityRead({ client -> ToolServiceData.fetchStudentProgrammeStages(client, spId) }) { detail ->
                                    LecturerScreenController.showProgrammeStages(activity, title, detail, lang)
                                }
                            }
                        }.setNegativeButton(android.R.string.cancel, null).show()
                    }
                }
                tray.addView(box)
            }
        }
        if (primaryGroups.length() > 0 || customGroups.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            var idx = 0
            for (i in 0 until primaryGroups.length()) {
                val g = primaryGroups.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                UiHelper.add(activity, box, StudentServices.localized(g.opt("description"), lang).ifEmpty { StudentServices.text(g, "number") }, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(g, "term_id"), Tone.MUTED)
                tray.addView(box)
            }
            for (i in 0 until customGroups.length()) {
                val g = customGroups.optJSONObject(i) ?: continue
                if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                UiHelper.add(activity, box, StudentServices.text(g, "name").ifEmpty { StudentServices.text(g, "id") }, 15, Tone.INK, true)
                tray.addView(box)
            }
        }
    }

    fun renderTheses(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("theses") }
        ToolScreenUi.header(activity, content, R.string.theses_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.theses_desc), Tone.MUTED)
        status(activity, content, services, "theses", null, refresh)
        val theses = services.optJSONObject("theses")?.optJSONObject("data")?.optJSONArray("theses") ?: JSONArray()
        if (theses.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.services_not_loaded), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until theses.length()) {
            val t = theses.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            val id = StudentServices.text(t, "id")
            val title = StudentServices.localized(t.opt("title") ?: t.opt("titles"), lang).ifEmpty { id }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            UiHelper.note(activity, box, listOf(StudentServices.text(t, "type"), StudentServices.text(t, "status")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
            if (id.isNotEmpty()) {
                UiHelper.note(activity, box, activity.getString(R.string.theses_details_hint), Tone.MUTED)
                box.isClickable = true
                box.isFocusable = true
                box.setOnClickListener {
                    if (activity.isDemo()) LecturerScreenController.showThesisDetails(activity, title, DemoStudentServices.demoThesisDetail(id), lang)
                    else activity.universityRead({ client -> ToolServiceData.fetchThesisDetail(client, id) }) { detail ->
                        LecturerScreenController.showThesisDetails(activity, title, detail, lang)
                    }
                }
            }
            tray.addView(box)
        }
    }

    fun renderUsosmail(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val refresh = Runnable { activity.refreshStudentServices("usosmail") }
        ToolScreenUi.header(activity, content, R.string.usosmail_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.usosmail_desc), Tone.MUTED)
        status(activity, content, services, "usosmail", "mailclient", refresh)
        val account = activity.serviceAccountState()
        if (!activity.isDemo() && (!activity.connected() || !StudentServices.hasScope(account.optString("scopes"), "mailclient"))) {
            if (account.optString("scopes").isBlank()) content.addView(UiHelper.actionRow(activity, activity.getString(R.string.api_status_manage_scopes)) {
                activity.openAccountSection("settings.access")
            })
            return
        }
        val data = services.optJSONObject("usosmail")?.optJSONObject("data")
            ?: services.optJSONObject("communications")?.optJSONObject("data")
        MailScreen(activity, account).render(content, data)
    }

    fun renderSurveys(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("surveys") }
        ToolScreenUi.header(activity, content, R.string.surveys_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.surveys_desc), Tone.MUTED)
        status(activity, content, services, "surveys", "surveys_filling", refresh)
        val surveys = (services.optJSONObject("surveys")?.optJSONObject("data")
            ?: services.optJSONObject("communications")?.optJSONObject("data"))
            ?.optJSONArray("surveys") ?: JSONArray()
        if (surveys.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.services_not_loaded), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until surveys.length()) {
            val s = surveys.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            val id = StudentServices.text(s, "id")
            val title = StudentServices.localized(s.opt("name"), lang).ifEmpty { id }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            val stateLabel = when {
                s.optBoolean("did_i_fill_out") -> activity.getString(R.string.survey_completed)
                s.has("can_i_fill_out") && !s.optBoolean("can_i_fill_out") -> activity.getString(R.string.survey_unavailable)
                s.has("can_i_fill_out") -> activity.getString(R.string.survey_to_fill)
                else -> ""
            }
            UiHelper.note(activity, box, listOf(stateLabel, StudentServices.text(s, "end_date")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
            if (id.isNotEmpty()) {
                UiHelper.note(activity, box, activity.getString(R.string.survey_details_hint), Tone.MUTED)
                box.isClickable = true
                box.isFocusable = true
                box.setOnClickListener {
                    if (activity.isDemo()) LecturerScreenController.showSurveyDetails(activity, title, DemoStudentServices.demoSurveyDetail(id), lang)
                    else activity.universityRead({ client -> ToolServiceData.fetchSurveyDetail(client, id) }) { data ->
                        LecturerScreenController.showSurveyDetails(activity, title, data, lang)
                    }
                }
            }
            tray.addView(box)
        }
    }

    fun showNotice(activity: MainActivity, notice: pl.vistula.checker.core.UsosNotices.Item) {
        MaterialAlertDialogBuilder(activity).setTitle(notice.title)
            .setMessage(listOf(notice.date, notice.body).filter { it.isNotBlank() }.joinToString("\n\n"))
            .setNegativeButton(R.string.btn_close, null)
            .setPositiveButton(if (notice.read) R.string.notice_mark_new else R.string.notice_mark_read) { _, _ ->
                activity.markNotices(setOf(notice.key), !notice.read)
            }.show()
    }

    fun renderStatements(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val refresh = Runnable { activity.refreshStudentServices("statements", "usosmail") }
        val state = activity.noticeState(services)
        val rows = pl.vistula.checker.core.UsosNotices.list(state, Language.currentLocale(activity).language, activity.isDemo())
        ToolScreenUi.header(activity, content, R.string.statements_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
            if (rows.any { !it.read }) ToolScreenUi.action(menu, R.string.notice_mark_all) {
                activity.markNotices(rows.map { it.key }.toSet(), true)
            }
            ToolScreenUi.action(menu, R.string.notifications_center_settings) { activity.openAccountSection("settings.notifications") }
        }
        status(activity, content, services, "statements", null, refresh)
        val failed = pl.vistula.checker.core.UsosNotices.failedMail(state)
        content.addView(UiHelper.actionRow(activity, if (failed > 0) activity.getString(R.string.mail_fail_count, failed)
            else activity.getString(R.string.usosmail_title)) {
            if (failed > 0) activity.openFailedMail() else activity.navigate(Tabs.USOSMAIL)
        })
        if (rows.isEmpty()) {
            val loaded = services.optJSONObject("statements")?.has("data") == true
            UiHelper.note(activity, content, activity.getString(if (loaded) R.string.notice_empty else R.string.services_not_loaded), Tone.MUTED)
            return
        }
        val query = UiHelper.searchField(activity, content, activity.getString(R.string.notice_search), "", null, null)
        val unread = android.widget.CheckBox(activity).apply {
            text = activity.getString(R.string.notice_unread, rows.count { !it.read })
            minimumHeight = UiHelper.dp(activity, 48)
        }
        content.addView(unread)
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)
        fun populate() {
            list.removeAllViews()
            for (notice in rows) {
                if (unread.isChecked && notice.read) continue
                if (!pl.vistula.checker.core.StudentSearch.matches(query.text.toString(), notice.title, notice.body, notice.date)) continue
                val card = UiHelper.card(activity, list)
                UiHelper.add(activity, card, notice.title, 16, if (notice.read) Tone.MUTED else Tone.INK, !notice.read)
                val label = activity.getString(if (notice.read) R.string.notice_read else R.string.notice_new)
                UiHelper.note(activity, card, listOf(label, notice.date).filter { it.isNotBlank() }.joinToString(" · "), Tone.MUTED)
                if (notice.body.isNotBlank()) UiHelper.note(activity, card, notice.body.take(140), Tone.MUTED)
                card.isFocusable = true
                card.setOnClickListener {
                    showNotice(activity, notice)
                }
            }
            if (list.isEmpty()) UiHelper.note(activity, list, activity.getString(R.string.news_no_match_title), Tone.MUTED)
        }
        UiHelper.watchSearch(query) { populate() }
        unread.setOnCheckedChangeListener { _, _ -> populate() }
        populate()
    }

    fun renderPlacementTests(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("placementTests") }
        ToolScreenUi.header(activity, content, R.string.placement_tests_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.placement_tests_desc), Tone.MUTED)
        status(activity, content, services, "placementTests", "placement_tests", refresh)
        val tests = (services.optJSONObject("placementTests")?.optJSONObject("data")
            ?: services.optJSONObject("placementAndSlips")?.optJSONObject("data"))
            ?.optJSONArray("placementTests") ?: JSONArray()
        if (tests.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.services_not_loaded), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until tests.length()) {
            val pt = tests.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            UiHelper.add(activity, box, StudentServices.localized(pt.opt("name"), lang).ifEmpty { StudentServices.text(pt, "id") }, 15, Tone.INK, true)
            val score = listOfNotNull(
                StudentServices.text(pt, "score").ifEmpty { StudentServices.text(pt, "points") }.takeIf { it.isNotEmpty() },
                StudentServices.text(pt, "max_score").takeIf { it.isNotEmpty() }?.let { "/ $it" },
                StudentServices.localized(pt.opt("level"), lang).takeIf { it.isNotEmpty() }
            ).joinToString(" ")
            if (score.isNotEmpty()) UiHelper.note(activity, box, score, Tone.MUTED)
            tray.addView(box)
        }
    }

    fun renderSlips(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("slips") }
        ToolScreenUi.header(activity, content, R.string.slips_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.slips_desc), Tone.MUTED)
        status(activity, content, services, "slips", "slips", refresh)
        val slips = (services.optJSONObject("slips")?.optJSONObject("data")
            ?: services.optJSONObject("placementAndSlips")?.optJSONObject("data"))
            ?.optJSONArray("slipsToAnswer") ?: JSONArray()
        if (slips.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.services_not_loaded), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until slips.length()) {
            val sl = slips.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            UiHelper.add(activity, box, StudentServices.localized(sl.opt("question"), lang).ifEmpty { StudentServices.text(sl, "id") }, 15, Tone.INK, true)
            tray.addView(box)
        }
    }

    fun renderAcademicCalendar(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("academicCalendar") }
        ToolScreenUi.header(activity, content, R.string.academic_calendar_card_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.academic_calendar_card_desc), Tone.MUTED)
        status(activity, content, services, "academicCalendar", null, refresh)
        val events = services.optJSONObject("academicCalendar")?.optJSONObject("data")?.optJSONArray("events") ?: JSONArray()
        if (events.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                val id = StudentServices.text(ev, "id")
                val title = StudentServices.localized(ev.opt("name"), lang).ifEmpty { id }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(ev, "start_date"), Tone.MUTED)
                if (id.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.calendar_event_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener { LecturerScreenController.showCalendarEvent(activity, id, title, lang) }
                }
                tray.addView(box)
            }
        }
        UiHelper.sectionLabel(activity, content, activity.getString(R.string.calendar_range_title))
        val calendarCard = UiHelper.card(activity, content)
        val today = LocalDate.now(UsosClient.ZONE)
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
                LecturerScreenController.showCalendarResults(activity, calendarResults, DemoStudentServices.demoCalendarSearch(start, end), lang)
            } else {
                val faculty = CampusAffiliation.selected(activity.serviceAccountState())
                if (faculty.isEmpty()) calendarEnd.error = activity.getString(R.string.calendar_select_campus)
                else activity.universityRead({ client ->
                    val result = ToolServiceData.searchCalendar(client, faculty, start, end)
                    check(activity.currentServiceCampus() == faculty)
                    result
                }) { result ->
                    if (calendarResults.isAttachedToWindow) LecturerScreenController.showCalendarResults(activity, calendarResults, result, lang)
                }
            }
        }, false))
        calendarCard.addView(calendarResults)
    }

    fun renderCampusDirectory(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("campusDirectory") }
        ToolScreenUi.header(activity, content, R.string.campus_directory_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.campus_directory_desc), Tone.MUTED)
        status(activity, content, services, "campusDirectory", null, refresh)
        val buildings = (services.optJSONObject("campusDirectory")?.optJSONObject("data")
            ?: services.optJSONObject("campusGuide")?.optJSONObject("data"))
            ?.optJSONArray("buildings") ?: JSONArray()
        if (buildings.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until buildings.length()) {
                val b = buildings.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                val bName = StudentServices.localized(b.opt("name"), lang).ifEmpty { StudentServices.text(b, "id") }
                UiHelper.add(activity, box, bName, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(b, "postal_address"), Tone.MUTED)
                val buildingId = StudentServices.text(b, "id")
                if (buildingId.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.campus_building_rooms_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        fun showRooms(rooms: JSONArray) {
                            if (rooms.length() == 0) {
                                MaterialAlertDialogBuilder(activity).setTitle(bName).setMessage(R.string.campus_rooms_empty).setPositiveButton(android.R.string.ok, null).show()
                                return
                            }
                            val ids = (0 until rooms.length()).map { StudentServices.text(rooms.optJSONObject(it), "id") }
                            val labels = (0 until rooms.length()).map { StudentServices.text(rooms.optJSONObject(it), "number").ifEmpty { ids[it] } }.toTypedArray()
                            MaterialAlertDialogBuilder(activity)
                                .setTitle(if (rooms.length() == 100) "$bName · ${activity.getString(R.string.campus_rooms_limited)}" else bName)
                                .setItems(labels) { _, index -> LecturerScreenController.showRoomSchedule(activity, ids[index], lang) }
                                .setNegativeButton(android.R.string.cancel, null).show()
                        }
                        if (activity.isDemo()) showRooms(DemoStudentServices.demoBuildingRooms(buildingId))
                        else activity.universityRead({ client -> ToolServiceData.fetchBuildingRooms(client, buildingId) }, ::showRooms)
                    }
                }
                tray.addView(box)
            }
        }
        val searchCard = UiHelper.card(activity, content)
        val courseQuery = UiHelper.searchField(activity, searchCard, activity.getString(R.string.campus_course_search_hint), "", activity.getString(R.string.campus_course_search_hint), null)
        val courseResults = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        searchCard.addView(UiHelper.button(activity, activity.getString(R.string.staff_search_button), {
            val query = courseQuery.text.toString().trim()
            if (query.length !in 2..80) courseQuery.error = activity.getString(R.string.staff_search_invalid)
            else if (activity.isDemo()) LecturerScreenController.showCourseResults(activity, courseResults, DemoStudentServices.demoCourseSearch(query), lang)
            else activity.universityRead({ client -> ToolServiceData.searchCourses(client, query, lang) }) { result ->
                if (courseResults.isAttachedToWindow) LecturerScreenController.showCourseResults(activity, courseResults, result, lang)
            }
        }, false))
        searchCard.addView(courseResults)
        val roomQuery = UiHelper.searchField(activity, searchCard, activity.getString(R.string.campus_room_id_hint), "", activity.getString(R.string.campus_room_id_hint), null)
        searchCard.addView(UiHelper.button(activity, activity.getString(R.string.campus_room_schedule), {
            val id = roomQuery.text.toString().trim()
            if (!id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) roomQuery.error = activity.getString(R.string.campus_room_id_invalid)
            else LecturerScreenController.showRoomSchedule(activity, id, lang)
        }, false))
    }

    fun renderGuideAndDorms(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("guideAndDorms") }
        ToolScreenUi.header(activity, content, R.string.guide_dorms_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.guide_dorms_desc), Tone.MUTED)
        status(activity, content, services, "guideAndDorms", null, refresh)
        val data = services.optJSONObject("guideAndDorms")?.optJSONObject("data")
            ?: services.optJSONObject("campusGuide")?.optJSONObject("data")
        val dorms = data?.optJSONArray("dormitories") ?: JSONArray()
        val periods = data?.optJSONArray("allocationPeriods") ?: JSONArray()
        val chapters = data?.optJSONArray("guideChapters") ?: JSONArray()
        if (dorms.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until dorms.length()) {
                val d = dorms.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                val dormId = StudentServices.text(d, "id")
                val title = StudentServices.localized(d.opt("name"), lang).ifEmpty { dormId }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.text(d, "address"), Tone.MUTED)
                if (dormId.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.dormitory_details_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        if (activity.isDemo()) LecturerScreenController.showDormitoryDetails(activity, title, DemoStudentServices.demoDormitoryDetail(dormId), lang)
                        else activity.universityRead({ client -> ToolServiceData.fetchDormitoryDetail(client, dormId) }) { detail ->
                            LecturerScreenController.showDormitoryDetails(activity, title, detail, lang)
                        }
                    }
                }
                tray.addView(box)
            }
        }
        if (periods.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until periods.length()) {
                val ap = periods.optJSONObject(i) ?: continue
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val box = rowBox(activity)
                val apId = StudentServices.text(ap, "id")
                val title = StudentServices.localized(ap.opt("name") ?: ap.opt("status_name"), lang).ifEmpty { apId }
                UiHelper.add(activity, box, title, 15, Tone.INK, true)
                if (apId.isNotEmpty()) {
                    UiHelper.note(activity, box, activity.getString(R.string.allocation_period_hint), Tone.MUTED)
                    box.isClickable = true
                    box.isFocusable = true
                    box.setOnClickListener {
                        if (activity.isDemo()) LecturerScreenController.showAllocationPeriodDetails(activity, title, DemoStudentServices.demoAllocationPeriodDetail(apId), lang)
                        else activity.universityRead({ client -> ToolServiceData.fetchAllocationPeriodDetail(client, apId) }) { detail ->
                            LecturerScreenController.showAllocationPeriodDetails(activity, title, detail, lang)
                        }
                    }
                }
                tray.addView(box)
            }
        }
        if (chapters.length() > 0) {
            val tray = UiHelper.tray(activity, content)
            var idx = 0
            for (i in 0 until chapters.length()) {
                val ch = chapters.optJSONObject(i) ?: continue
                val chTitle = StudentServices.localized(ch.opt("title"), lang).ifEmpty { StudentServices.text(ch, "id") }
                val pages = ch.optJSONArray("pages") ?: JSONArray()
                for (j in 0 until pages.length()) {
                    val pg = pages.optJSONObject(j) ?: continue
                    if (idx++ > 0) UiHelper.trayDivider(activity, tray)
                    val box = rowBox(activity)
                    val pgId = StudentServices.text(pg, "id")
                    val pgTitle = StudentServices.localized(pg.opt("title"), lang).ifEmpty { pgId }
                    UiHelper.add(activity, box, pgTitle, 15, Tone.INK, true)
                    UiHelper.note(activity, box, activity.getString(R.string.guide_chapter_title, chTitle), Tone.MUTED)
                    if (pgId.isNotEmpty()) {
                        UiHelper.note(activity, box, activity.getString(R.string.guide_page_hint), Tone.MUTED)
                        box.isClickable = true
                        box.isFocusable = true
                        box.setOnClickListener {
                            if (activity.isDemo()) LecturerScreenController.showGuidePageDetails(activity, pgTitle, DemoStudentServices.demoGuidePage(pgId), lang)
                            else activity.universityRead({ client -> ToolServiceData.fetchGuidePage(client, pgId, lang) }) { detail ->
                                LecturerScreenController.showGuidePageDetails(activity, pgTitle, detail, lang)
                            }
                        }
                    }
                    tray.addView(box)
                }
            }
        }
    }

    fun renderMobility(activity: MainActivity, content: LinearLayout, services: JSONObject) {
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("mobility") }
        ToolScreenUi.header(activity, content, R.string.mobility_card_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.mobility_card_desc), Tone.MUTED)
        status(activity, content, services, "mobility", null, refresh)
        val data = services.optJSONObject("mobility")?.optJSONObject("data")
        val studentMobs = data?.optJSONArray("studentMobilities") ?: JSONArray()
        val coordMobs = data?.optJSONArray("coordinatedMobilities") ?: JSONArray()
        if (studentMobs.length() == 0 && coordMobs.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.services_not_loaded), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        var idx = 0
        for (i in 0 until studentMobs.length()) {
            val m = studentMobs.optJSONObject(i) ?: continue
            if (idx++ > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            UiHelper.add(activity, box, StudentServices.localized(m.opt("receiving_institution"), lang).ifEmpty { StudentServices.text(m, "id") }, 15, Tone.INK, true)
            UiHelper.note(activity, box, listOf(StudentServices.text(m, "role"), StudentServices.text(m, "state"), StudentServices.text(m, "term")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
            tray.addView(box)
        }
        for (i in 0 until coordMobs.length()) {
            val m = coordMobs.optJSONObject(i) ?: continue
            if (idx++ > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            UiHelper.add(activity, box, StudentServices.localized(m.opt("receiving_institution"), lang).ifEmpty { StudentServices.text(m, "id") }, 15, Tone.INK, true)
            UiHelper.note(activity, box, listOf(StudentServices.text(m, "state"), StudentServices.text(m, "term")).filter { it.isNotEmpty() }.joinToString(" · "), Tone.MUTED)
            tray.addView(box)
        }
    }

    fun renderLecturerCourses(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
        if (!requireLecturer(activity, content, state, R.string.lecturer_courses_title)) return
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("teaching") }
        ToolScreenUi.header(activity, content, R.string.lecturer_courses_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        UiHelper.note(activity, content, activity.getString(R.string.lecturer_courses_desc), Tone.MUTED)
        content.addView(UiHelper.button(activity, activity.getString(R.string.lecturer_schedule), { activity.navigate(Tabs.SCHEDULE) }, true))
        val teachingEntry = services.optJSONObject("teaching") ?: JSONObject()
        status(activity, content, services, "teaching", null, refresh)
        val courses = teachingEntry.optJSONObject("data")?.optJSONArray("courses")
        if (courses == null || courses.length() == 0) {
            UiHelper.note(activity, content, activity.getString(if (teachingEntry.has("fetchedAt")) R.string.lecturer_empty else R.string.services_load_hint), Tone.MUTED)
        } else {
            val tray = UiHelper.tray(activity, content)
            for (i in 0 until courses.length()) {
                if (i > 0) UiHelper.trayDivider(activity, tray)
                val course = courses.getJSONObject(i)
                val box = rowBox(activity)
                UiHelper.add(activity, box, StudentServices.localized(course.opt("name"), lang), 16, Tone.INK, true)
                UiHelper.note(activity, box, StudentServices.localized(course.opt("term"), lang), Tone.MUTED)
                tray.addView(box)
            }
        }
        content.addView(UiHelper.actionRow(activity, activity.getString(R.string.lecturer_usosweb)) {
            UiHelper.browser(activity, "https://usosweb.vistula.edu.pl/kontroler.php?_action=dla_prac")
        })
    }

    fun renderLecturerGroups(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
        if (!requireLecturer(activity, content, state, R.string.lecturer_groups_title)) return
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("lecturerGroups") }
        ToolScreenUi.header(activity, content, R.string.lecturer_groups_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        status(activity, content, services, "lecturerGroups", null, refresh)
        val data = services.optJSONObject("lecturerGroups")?.optJSONObject("data")
        val groups = data?.optJSONArray("groups") ?: JSONArray()
        val coordinated = data?.optJSONArray("coordinated") ?: data?.optJSONArray("coordinatedCourses") ?: JSONArray()
        if (groups.length() == 0 && coordinated.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_groups_empty), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        var idx = 0
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            if (idx++ > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            val title = StudentServices.localized(g.opt("course_name"), lang).ifEmpty { StudentServices.text(g, "course_id") }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            val sub = listOfNotNull(
                StudentServices.localized(g.opt("class_type"), lang).takeIf { it.isNotEmpty() },
                StudentServices.text(g, "group_number").takeIf { it.isNotEmpty() }?.let { "#$it" },
                StudentServices.text(g, "term_id").takeIf { it.isNotEmpty() }
            ).joinToString(" · ")
            if (sub.isNotEmpty()) UiHelper.note(activity, box, sub, Tone.MUTED)
            val unitId = StudentServices.text(g, "course_unit_id")
            val groupNr = StudentServices.text(g, "group_number")
            if (unitId.isNotEmpty() && groupNr.isNotEmpty()) {
                UiHelper.note(activity, box, activity.getString(R.string.lecturer_group_click_hint), Tone.MUTED)
                box.isClickable = true
                box.isFocusable = true
                box.setOnClickListener {
                    if (activity.isDemo()) LecturerScreenController.showGroupDetails(activity, title, DemoStudentServices.demoGroupDetail(unitId, groupNr), lang)
                    else activity.universityRead({ client -> ToolServiceData.fetchGroupDetail(client, state, unitId, groupNr) }) { detail ->
                        LecturerScreenController.showGroupDetails(activity, title, detail, lang)
                    }
                }
            }
            tray.addView(box)
        }
        for (i in 0 until coordinated.length()) {
            val c = coordinated.optJSONObject(i) ?: continue
            if (idx++ > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            UiHelper.add(activity, box, StudentServices.localized(c.opt("course_name"), lang).ifEmpty { StudentServices.text(c, "course_id") }, 15, Tone.INK, true)
            UiHelper.note(activity, box, StudentServices.text(c, "term_id"), Tone.MUTED)
            tray.addView(box)
        }
    }

    fun renderLecturerTests(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
        if (!requireLecturer(activity, content, state, R.string.lecturer_tests_title)) return
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("lecturerTests") }
        ToolScreenUi.header(activity, content, R.string.lecturer_tests_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        status(activity, content, services, "lecturerTests", "crstests", refresh)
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
                val courseName = StudentServices.localized(tc.opt("course_name"), lang)
                val nodes = tc.optJSONArray("nodes") ?: JSONArray()
                for (j in 0 until nodes.length()) {
                    val n = nodes.optJSONObject(j) ?: continue
                    val nodeId = StudentServices.text(n, "id")
                    if (firstNodeId.isEmpty() && nodeId.isNotEmpty()) firstNodeId = nodeId
                    if (nodeIndex++ > 0) UiHelper.trayDivider(activity, tray)
                    val box = rowBox(activity)
                    val nodeName = StudentServices.localized(n.opt("name"), lang).ifEmpty { nodeId }
                    UiHelper.add(activity, box, "$nodeName (#$nodeId)", 15, Tone.INK, true)
                    UiHelper.note(activity, box, listOfNotNull(courseName.takeIf { it.isNotEmpty() }, StudentServices.text(n, "type").uppercase()).joinToString(" · "), Tone.MUTED)
                    if (nodeId.isNotEmpty()) {
                        UiHelper.note(activity, box, activity.getString(R.string.lecturer_node_click_hint), Tone.MUTED)
                        box.isClickable = true
                        box.isFocusable = true
                        box.setOnClickListener {
                            if (activity.isDemo()) LecturerScreenController.showNodeDetails(activity, nodeName, DemoStudentServices.demoNodeDetail(nodeId), lang)
                            else activity.universityRead({ client -> ToolServiceData.fetchNodeDetail(client, state, nodeId) }) { detail ->
                                LecturerScreenController.showNodeDetails(activity, nodeName, detail, lang)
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
                        }.show()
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
                        }.show()
                }
            }, false))
        }
    }

    fun renderLecturerMeetings(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
        if (!requireLecturer(activity, content, state, R.string.lecturer_meetings_title)) return
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("lecturerMeetings") }
        ToolScreenUi.header(activity, content, R.string.lecturer_meetings_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        status(activity, content, services, "lecturerMeetings", null, refresh)
        val meetings = services.optJSONObject("lecturerMeetings")?.optJSONObject("data")?.optJSONArray("meetings") ?: JSONArray()
        if (meetings.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_meetings_empty), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until meetings.length()) {
            val m = meetings.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            UiHelper.add(activity, box, StudentServices.localized(m.opt("name"), lang).ifEmpty { StudentServices.text(m, "id") }, 15, Tone.INK, true)
            val comment = StudentServices.localized(m.opt("comment"), lang)
            if (comment.isNotEmpty()) UiHelper.note(activity, box, comment, Tone.MUTED)
            val dates = m.optJSONArray("dates") ?: JSONArray()
            if (dates.length() > 0) {
                val slots = (0 until dates.length()).mapNotNull { dIdx ->
                    val d = dates.optJSONObject(dIdx) ?: return@mapNotNull null
                    val time = LecturerServices.lessonSpan(StudentServices.text(d, "start_time"), StudentServices.text(d, "end_time"), lang)
                    val seats = d.optInt("seats_limit", 0).takeIf { it > 0 }?.let { "Limit: $it" }.orEmpty()
                    listOf(time, seats).filter { it.isNotEmpty() }.joinToString(" · ")
                }.joinToString("\n")
                if (slots.isNotEmpty()) UiHelper.note(activity, box, slots, Tone.INK)
            }
            tray.addView(box)
        }
    }

    fun renderLecturerAttendance(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
        if (!requireLecturer(activity, content, state, R.string.lecturer_attendance_title)) return
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("lecturerAttendance") }
        ToolScreenUi.header(activity, content, R.string.lecturer_attendance_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        status(activity, content, services, "lecturerAttendance", "staff_perspective", refresh)
        val lists = services.optJSONObject("lecturerAttendance")?.optJSONObject("data")?.optJSONArray("lists") ?: JSONArray()
        if (lists.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_attendance_empty), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until lists.length()) {
            val l = lists.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            val title = StudentServices.localized(l.opt("course_name"), lang).ifEmpty { "#${StudentServices.text(l, "id")}" }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            val sub = listOfNotNull(
                StudentServices.text(l, "date").takeIf { it.isNotEmpty() },
                StudentServices.text(l, "group_number").takeIf { it.isNotEmpty() }?.let { "#$it" },
                StudentServices.text(l, "mode").takeIf { it.isNotEmpty() }
            ).joinToString(" · ")
            if (sub.isNotEmpty()) UiHelper.note(activity, box, sub, Tone.MUTED)
            val listId = StudentServices.text(l, "id")
            if (listId.isNotEmpty()) {
                UiHelper.note(activity, box, activity.getString(R.string.lecturer_attendance_click_hint), Tone.MUTED)
                box.isClickable = true
                box.isFocusable = true
                box.setOnClickListener {
                    if (activity.isDemo()) LecturerScreenController.showAttendanceDetails(activity, title, DemoStudentServices.demoAttendanceDetail(listId), lang)
                    else activity.universityRead({ client -> ToolServiceData.fetchAttendanceDetail(client, state, listId) }) { detail ->
                        LecturerScreenController.showAttendanceDetails(activity, title, detail, lang)
                    }
                }
            }
            tray.addView(box)
        }
    }

    fun renderLecturerSurveys(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
        if (!requireLecturer(activity, content, state, R.string.lecturer_surveys_title)) return
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("lecturerSurveys") }
        ToolScreenUi.header(activity, content, R.string.lecturer_surveys_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        status(activity, content, services, "lecturerSurveys", "surveys_reports", refresh)
        val surveys = (services.optJSONObject("lecturerSurveys")?.optJSONObject("data")
            ?: services.optJSONObject("lecturerReports")?.optJSONObject("data"))
            ?.optJSONArray("surveys") ?: JSONArray()
        if (surveys.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_reports_empty), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until surveys.length()) {
            val s = surveys.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            UiHelper.add(activity, box, StudentServices.localized(s.opt("name"), lang).ifEmpty { StudentServices.text(s, "id") }, 15, Tone.INK, true)
            UiHelper.note(activity, box, "${s.optInt("number_of_answers", 0)} · ${StudentServices.text(s, "start_date")}", Tone.MUTED)
            tray.addView(box)
        }
    }

    fun renderLecturerTheses(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
        if (!requireLecturer(activity, content, state, R.string.lecturer_theses_title)) return
        val lang = Language.currentLocale(activity).language
        val refresh = Runnable { activity.refreshStudentServices("lecturerTheses") }
        ToolScreenUi.header(activity, content, R.string.lecturer_theses_title) { menu ->
            ToolScreenUi.action(menu, R.string.btn_refresh) { refresh.run() }
        }
        status(activity, content, services, "lecturerTheses", "staff_perspective", refresh)
        val theses = (services.optJSONObject("lecturerTheses")?.optJSONObject("data")
            ?: services.optJSONObject("lecturerReports")?.optJSONObject("data"))
            ?.optJSONArray("signableTheses") ?: JSONArray()
        if (theses.length() == 0) {
            UiHelper.note(activity, content, activity.getString(R.string.lecturer_reports_empty), Tone.MUTED)
            return
        }
        val tray = UiHelper.tray(activity, content)
        for (i in 0 until theses.length()) {
            val t = theses.optJSONObject(i) ?: continue
            if (i > 0) UiHelper.trayDivider(activity, tray)
            val box = rowBox(activity)
            val title = StudentServices.localized(t.opt("title") ?: t.opt("titles"), lang).ifEmpty { StudentServices.text(t, "id") }
            UiHelper.add(activity, box, title, 15, Tone.INK, true)
            val sub = listOf(StudentServices.text(t, "type"), StudentServices.text(t, "status")).filter { it.isNotEmpty() }.joinToString(" · ")
            if (sub.isNotEmpty()) UiHelper.note(activity, box, sub, Tone.MUTED)
            tray.addView(box)
        }
    }
}
