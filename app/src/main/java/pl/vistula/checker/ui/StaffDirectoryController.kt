package pl.vistula.checker.ui

import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.DemoStudentServices
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.ToolServiceData
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.StudentServices

/** Staff directory screen: teacher search and the schedule of a chosen teacher. Layout lives in `screen_staff_directory.xml`. */
class StaffDirectoryController private constructor() {
    companion object {
        private const val MIN_QUERY = 2
        private const val MAX_QUERY = 80
        private var currentQuery: String = ""
        private var currentResults: JSONObject? = null
        private var currentSession: String = ""

        @JvmStatic
        fun clearSessionCache() {
            currentQuery = ""
            currentResults = null
            currentSession = ""
        }

        @JvmStatic
        fun render(activity: MainActivity, content: LinearLayout, services: JSONObject) {
            val language = Language.currentLocale(activity).language
            val session = if (activity.isDemo()) "demo" else activity.serviceAccountState().optString("accountSession")
            if (session != currentSession) {
                currentSession = session
                currentQuery = ""
                currentResults = null
            }

            ToolScreenUi.header(activity, content, R.string.staff_directory_title) { menu ->
                ToolScreenUi.action(menu, R.string.btn_refresh) {
                    currentResults = null
                    currentQuery = ""
                    activity.refreshStudentServices("staffDirectory")
                }
            }
            val screen = LayoutInflater.from(activity).inflate(R.layout.screen_staff_directory, content, false)
            content.addView(screen)

            val entry = services.optJSONObject("staffDirectory") ?: JSONObject()
            StudentCardsController.status(activity, screen.findViewById(R.id.staff_status), entry)

            val layout = screen.findViewById<TextInputLayout>(R.id.staff_search_layout)
            val input = screen.findViewById<TextInputEditText>(R.id.staff_search_input)
            val button = screen.findViewById<View>(R.id.staff_search_button)
            val results = Results(
                screen.findViewById(R.id.staff_results_card),
                screen.findViewById(R.id.staff_results),
                screen.findViewById(R.id.staff_empty),
                screen.findViewById(R.id.staff_more)
            )

            if (currentQuery.isNotEmpty() && input.text?.toString().orEmpty() != currentQuery) {
                input.setText(currentQuery)
                input.setSelection(currentQuery.length)
            }

            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val value = s?.toString()?.trim().orEmpty()
                    currentQuery = value
                    if (layout.error != null && (value.isEmpty() || value.length in MIN_QUERY..MAX_QUERY)) {
                        layout.error = null
                    }
                    if (value.isEmpty() && currentResults != null) {
                        currentResults = null
                        showResults(activity, results, entry.optJSONObject("data") ?: JSONObject(), language)
                    }
                }
                override fun afterTextChanged(s: Editable?) {}
            })

            fun search() {
                val value = input.text?.toString()?.trim().orEmpty()
                if (value.isEmpty()) {
                    layout.error = null
                    currentQuery = ""
                    currentResults = null
                    showResults(activity, results, entry.optJSONObject("data") ?: JSONObject(), language)
                    return
                }
                if (value.length !in MIN_QUERY..MAX_QUERY) {
                    layout.error = activity.getString(R.string.staff_search_invalid)
                    return
                }
                layout.error = null
                currentQuery = value
                activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
                if (activity.isDemo()) {
                    val demoData = DemoStudentServices.demoStaffDirectory(value)
                    currentResults = demoData
                    showResults(activity, results, demoData, language)
                    return
                }
                val requestSession = currentSession
                activity.universityRead({ client -> ToolServiceData.searchTeachers(client, value) }) { data ->
                    if (requestSession == currentSession && value == currentQuery) {
                        currentResults = data
                        if (screen.isAttachedToWindow) showResults(activity, results, data, language)
                    }
                }
            }
            button.setOnClickListener { search() }
            input.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE) {
                    search()
                    true
                } else false
            }
            showResults(activity, results, currentResults ?: entry.optJSONObject("data") ?: JSONObject(), language)
        }

        private class Results(val card: View, val list: LinearLayout, val empty: TextView, val more: TextView)

        private fun showResults(activity: MainActivity, results: Results, data: JSONObject, language: String) {
            results.list.removeAllViews()
            val staff = data.optJSONArray("users") ?: JSONArray()
            val any = staff.length() > 0
            results.card.visibility = if (any) View.VISIBLE else View.GONE
            results.empty.visibility = if (any) View.GONE else View.VISIBLE
            results.more.visibility = if (any && data.optBoolean("hasMore")) View.VISIBLE else View.GONE
            val inflater = LayoutInflater.from(activity)
            var shown = 0
            for (i in 0 until staff.length()) {
                val member = staff.optJSONObject(i) ?: continue
                val row = inflater.inflate(R.layout.item_staff_member, results.list, false)
                bindMember(activity, row, member, language)
                // The divider belongs between rows, so the first row hides its own.
                if (shown == 0) row.findViewById<View>(R.id.staff_divider).visibility = View.GONE
                results.list.addView(row)
                shown++
            }
        }

        private fun bindMember(activity: MainActivity, row: View, member: JSONObject, language: String) {
            val fullName = listOf(
                StudentServices.text(member, "title_before"),
                StudentServices.text(member, "first_name"),
                StudentServices.text(member, "last_name"),
                StudentServices.text(member, "title_after")
            ).filter { it.isNotEmpty() }.joinToString(" ")
            val roomLabel = StudentServices.text(member, "room").takeIf { it.isNotEmpty() }
                ?.let { activity.getString(R.string.staff_office, it) }
            val details = listOfNotNull(
                roomLabel,
                StudentServices.localized(member.opt("office_hours"), language).takeIf { it.isNotEmpty() }
            ).joinToString(" · ")
            val id = StudentServices.text(member, "id")
            val title = fullName.ifEmpty { id }

            row.findViewById<TextView>(R.id.staff_name).text = fullName.ifEmpty { id }
            row.findViewById<TextView>(R.id.staff_details).apply {
                text = details
                visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
            }
            val tap = row.findViewById<View>(R.id.staff_row)
            if (id.isEmpty()) {
                tap.isClickable = false
                tap.background = null
                row.findViewById<View>(R.id.staff_chevron).visibility = View.GONE
                return
            }
            tap.contentDescription = listOf(title, details).filter { it.isNotEmpty() }.joinToString(", ")
            tap.setOnClickListener {
                if (activity.isDemo()) {
                    LecturerScreenController.showStaffScheduleDialog(
                        activity, title, DemoStudentServices.demoStaffProfile(id), DemoStudentServices.demoStaffSchedule(id), language
                    )
                } else {
                    activity.universityRead({ client ->
                        val profile = ToolServiceData.fetchStaffProfile(client, id)
                        val today = java.time.LocalDate.now(UsosClient.ZONE).toString()
                        profile to ToolServiceData.fetchStaffSchedule(client, id, today)
                    }) { (profile, lessons) ->
                        LecturerScreenController.showStaffScheduleDialog(activity, title, profile, lessons, language)
                    }
                }
            }
        }
    }
}
