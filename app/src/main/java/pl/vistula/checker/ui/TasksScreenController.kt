package pl.vistula.checker.ui

import android.app.DatePickerDialog
import android.content.DialogInterface
import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.function.Consumer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.PlatonLinks
import pl.vistula.checker.core.TaskTools

/**
 * Controller for rendering the Student Tasks Planner screen.
 */
class TasksScreenController private constructor() {

    interface TaskCallback {
        fun onSaveTask(task: JSONObject)
        fun onMutateTask(id: String, remove: Boolean)
        /** Signs in to Platon (WebView) and chooses the page that lists assignments. */
        fun onPlatonConnect() {}
        /** Re-reads the chosen Platon page and merges its assignments into the task list. */
        fun onPlatonSync() {}
        /** Shows progress and grade of the student's current Platon courses. */
        fun onPlatonCourses() {}
        /** Shows the latest Platon inbox messages, unread first marked. */
        fun onPlatonMessages() {}
        /** Signs out of Platon on this device and drops cached courses and messages. */
        fun onPlatonDisconnect() {}
        /** Platon notification, refresh and semester choices. */
        fun onPlatonSettings() {}
    }

    companion object {
        @JvmStatic
        @Throws(JSONException::class)
        fun render(
            activity: MainActivity,
            content: LinearLayout,
            rows: JSONArray,
            taskFilter: String,
            taskOrder: String,
            taskQuery: String,
            onFilterChanged: Consumer<String>,
            onOrderChanged: Consumer<String>,
            onQueryChanged: Consumer<String>,
            callback: TaskCallback
        ) {
            val today = LocalDate.now(UsosClient.ZONE)
            val counts = TaskCounts.of(rows, today)
            val screen = LayoutInflater.from(activity).inflate(R.layout.screen_tasks, content, false)
            content.addView(screen)

            val prefs = pl.vistula.checker.StudentPrefs(activity)
            val extra = ArrayList<String>()
            val figures = ArrayList<String>()
            if (rows.length() > 0) figures.add(activity.getString(R.string.tasks_summary_progress, TaskTools.completionPercent(rows)))
            if (counts.overdue > 0) figures.add(activity.getString(R.string.tasks_summary_overdue, counts.overdue))
            if (figures.isNotEmpty()) extra.add(figures.joinToString(" · "))
            val syncedAt = if (activity.isDemo()) 0L else prefs.platonSyncedAt
            if (syncedAt > 0) extra.add(activity.getString(R.string.tasks_platon_last_sync, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(syncedAt))))
            val syncError = if (activity.isDemo()) null else prefs.platonLastError
            if (!syncError.isNullOrEmpty()) extra.add(activity.getString(R.string.tasks_platon_last_error, syncError))
            val summary = activity.getString(R.string.tasks_summary, counts.pending, counts.done)
            screen.findViewById<TextView>(R.id.tasks_summary_extra).apply {
                text = extra.joinToString("\n")
                visibility = if (extra.isEmpty()) View.GONE else View.VISIBLE
            }
            screen.findViewById<TextView>(R.id.tasks_summary).text = summary
            screen.findViewById<android.widget.ProgressBar>(R.id.tasks_completion).apply {
                progress = TaskTools.completionPercent(rows)
                visibility = if (rows.length() == 0) View.GONE else View.VISIBLE
            }
            val chips = screen.findViewById<com.google.android.material.chip.ChipGroup>(R.id.tasks_quick_filters)
            val numbers = counts.asArray()
            TasksUiState.FILTERS.forEachIndexed { index, key ->
                val chip = com.google.android.material.chip.Chip(activity).apply {
                    id = View.generateViewId()
                    isCheckable = true
                    text = activity.getString(R.string.task_filter_count, activity.getString(FILTER_LABELS[index]), numbers[index])
                    setOnClickListener { if (key != taskFilter) onFilterChanged.accept(key) }
                }
                chips.addView(chip)
                if (key == taskFilter) {
                    chips.check(chip.id)
                    chip.post {
                        val strip = chips.parent as? android.widget.HorizontalScrollView
                        if (strip != null) strip.scrollTo(chip.left - (strip.width - chip.width) / 2, 0)
                    }
                }
            }
            screen.findViewById<View>(R.id.tasks_add).setOnClickListener {
                showTaskDialog(activity, null, "", rows.length(), callback)
            }

            val searchLayout = screen.findViewById<TextInputLayout>(R.id.tasks_search_layout)
            searchLayout.hint = activity.getString(R.string.tasks_search_hint)
            val search = searchLayout.findViewById<TextInputEditText>(R.id.field_input)
            search.setText(taskQuery)
            searchLayout.visibility = if (taskQuery.isEmpty()) View.GONE else View.VISIBLE
            searchLayout.setEndIconOnClickListener {
                search.setText("")
                onQueryChanged.accept("")
                activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(searchLayout.windowToken, 0)
                searchLayout.clearFocus()
                searchLayout.visibility = View.GONE
            }
            search.setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
                activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(search.windowToken, 0)
                true
            }

            bindFilterChip(activity, screen, taskFilter, taskOrder, onFilterChanged, onOrderChanged)
            val more = screen.findViewById<View>(R.id.tasks_more)
            more.setOnClickListener {
                showOptionsMenu(activity, more, rows.length(), counts, taskFilter, taskOrder, searchLayout, search,
                    onFilterChanged, onOrderChanged, callback)
            }

            val list = screen.findViewById<LinearLayout>(R.id.tasks_list)
            val sorted = TaskTools.sorted(rows, taskOrder)
            val populate = Runnable {
                list.removeAllViews()
                var shown = 0
                for (task in sorted) {
                    if (!TaskTools.matches(task, taskFilter, search.text.toString(), today)) continue
                    shown++
                    list.addView(taskCard(activity, list, task, today, rows.length(), callback))
                }
                if (shown == 0) {
                    emptyState(activity, list, rows.length(), search, taskFilter, onQueryChanged, onFilterChanged, callback)
                }
            }
            UiHelper.watchSearch(search) { value ->
                onQueryChanged.accept(value)
                populate.run()
            }
            populate.run()
        }

        /** Counts shown in the filter menu and summary line. */
        private class TaskCounts(
            val total: Int, val pending: Int, val done: Int, val platon: Int, val today: Int, val week: Int, val overdue: Int, val undated: Int
        ) {
            fun asArray() = intArrayOf(total, pending, done, platon, today, week, overdue, undated)

            companion object {
                fun of(rows: JSONArray, today: LocalDate): TaskCounts {
                    var pending = 0
                    var done = 0
                    var dueToday = 0
                    var week = 0
                    var overdue = 0
                    var undated = 0
                    var platon = 0
                    for (i in 0 until rows.length()) {
                        val t = rows.optJSONObject(i) ?: continue
                        if (PlatonLinks.isTaskLink(t.optString("platonUrl"))) platon++
                        val isDone = t.optBoolean("done")
                        if (isDone) {
                            done++
                            continue
                        }
                        pending++
                        val due = TaskTools.dueDate(t)
                        when {
                            due == null -> undated++
                            due.isBefore(today) -> overdue++
                            due.isBefore(today.plusDays(7)) -> {
                                week++
                                if (due == today) dueToday++
                            }
                        }
                    }
                    return TaskCounts(pending + done, pending, done, platon, dueToday, week, overdue, undated)
                }
            }
        }

        private val FILTER_LABELS = intArrayOf(
            R.string.tasks_chip_all, R.string.tasks_chip_open, R.string.tasks_chip_done, R.string.tasks_platon_title,
            R.string.tasks_chip_today, R.string.tasks_chip_week, R.string.tasks_chip_overdue, R.string.tasks_undated
        )
        private val ORDER_LABELS = intArrayOf(R.string.tasks_sort_due, R.string.tasks_sort_priority, R.string.tasks_sort_title)

        /** The "active filter x" chip appears only while a non-default filter or order is applied. */
        private fun bindFilterChip(
            activity: MainActivity, screen: View, taskFilter: String, taskOrder: String,
            onFilterChanged: Consumer<String>, onOrderChanged: Consumer<String>
        ) {
            if (TasksUiState.FILTER_ALL == taskFilter && TasksUiState.ORDER_DUE == taskOrder) return
            var label = ""
            TasksUiState.FILTERS.forEachIndexed { i, key -> if (key == taskFilter) label = activity.getString(FILTER_LABELS[i]) }
            if (TasksUiState.ORDER_DUE != taskOrder) {
                TasksUiState.ORDERS.forEachIndexed { i, key -> if (key == taskOrder) label += " · " + activity.getString(ORDER_LABELS[i]) }
            }
            screen.findViewById<MaterialButton>(R.id.tasks_filter_chip).apply {
                text = activity.getString(R.string.tasks_filter_active, label)
                visibility = View.VISIBLE
                setOnClickListener {
                    onOrderChanged.accept(TasksUiState.ORDER_DUE)
                    onFilterChanged.accept(TasksUiState.FILTER_ALL)
                }
            }
        }

        private fun showOptionsMenu(
            activity: MainActivity, anchor: View, total: Int, counts: TaskCounts, taskFilter: String, taskOrder: String,
            searchLayout: TextInputLayout, search: TextInputEditText,
            onFilterChanged: Consumer<String>, onOrderChanged: Consumer<String>, callback: TaskCallback
        ) {
            val popup = PopupMenu(activity, anchor)
            val menu = popup.menu
            menu.add(R.string.tasks_search_action).setOnMenuItemClickListener {
                searchLayout.visibility = View.VISIBLE
                search.requestFocus()
                activity.getSystemService(InputMethodManager::class.java)?.showSoftInput(search, 0)
                true
            }
            val filters = menu.addSubMenu(R.string.tasks_filter_title)
            val numbers = counts.asArray()
            TasksUiState.FILTERS.forEachIndexed { i, key ->
                filters.add(activity.getString(R.string.task_filter_count, activity.getString(FILTER_LABELS[i]), numbers[i]))
                    .setCheckable(true)
                    .setChecked(key == taskFilter)
                    .setOnMenuItemClickListener { onFilterChanged.accept(key); true }
            }
            val ordering = menu.addSubMenu(R.string.tasks_sort_note)
            TasksUiState.ORDERS.forEachIndexed { i, key ->
                ordering.add(ORDER_LABELS[i])
                    .setCheckable(true)
                    .setChecked(key == taskOrder)
                    .setOnMenuItemClickListener { onOrderChanged.accept(key); true }
            }
            menu.add(R.string.tasks_platon_sync).setOnMenuItemClickListener {
                callback.onPlatonSync()
                true
            }
            menu.add(R.string.tasks_platon_messages_menu).setOnMenuItemClickListener {
                callback.onPlatonMessages()
                true
            }
            menu.add(R.string.tasks_platon_courses_menu).setOnMenuItemClickListener {
                callback.onPlatonCourses()
                true
            }
            menu.add(R.string.tasks_platon_connect).setOnMenuItemClickListener {
                callback.onPlatonConnect()
                true
            }
            menu.add(R.string.tasks_platon_settings_menu).setOnMenuItemClickListener {
                callback.onPlatonSettings()
                true
            }
            menu.add(R.string.tasks_platon_disconnect).setOnMenuItemClickListener {
                callback.onPlatonDisconnect()
                true
            }
            menu.add(R.string.tasks_platon_open).setOnMenuItemClickListener {
                UiHelper.browser(activity, PlatonLinks.HOME)
                true
            }
            menu.add(R.string.tasks_platon_add).setOnMenuItemClickListener {
                showTaskDialog(activity, null, "", total, callback, true)
                true
            }
            menu.add(R.string.tasks_platon_title).setOnMenuItemClickListener {
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.tasks_platon_title)
                    .setMessage(R.string.tasks_platon_desc)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                true
            }
            popup.show()
        }

        private fun taskCard(
            activity: MainActivity, list: LinearLayout, task: JSONObject, today: LocalDate, total: Int, callback: TaskCallback
        ): View {
            val done = task.optBoolean("done")
            val due = TaskTools.dueDate(task)
            val titleText = task.optString("title")
            val id = task.optString("id")
            val card = LayoutInflater.from(activity).inflate(R.layout.item_task_card, list, false)
            val title = card.findViewById<TextView>(R.id.task_item_title)
            val dueView = card.findViewById<TextView>(R.id.task_item_due)
            val toggle = card.findViewById<CheckBox>(R.id.task_item_btn_toggle)
            val options = card.findViewById<View>(R.id.task_item_more)

            title.text = titleText
            if (done) {
                title.setTone(Tone.MUTED)
                title.paintFlags = title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            }

            val dueTime = TaskTools.dueTime(task)?.toString().orEmpty()
            val formattedDate = (due?.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))?.let { if (dueTime.isEmpty()) it else "$it $dueTime" })
                ?: activity.getString(R.string.tasks_due_unknown)
            var statusText = when {
                due == null -> activity.getString(if (done) R.string.tasks_chip_done else R.string.tasks_undated)
                done -> activity.getString(R.string.tasks_status_done, formattedDate)
                due.isBefore(today) -> activity.getString(R.string.tasks_status_overdue, formattedDate)
                today == due -> activity.getString(R.string.tasks_status_today, formattedDate)
                else -> activity.getString(R.string.tasks_status_due, formattedDate)
            }
            if (!done && TaskTools.priority(task) == 2) statusText += " · " + activity.getString(R.string.tasks_priority_high)
            val daysLeft = TaskTools.daysLeft(task, today)
            if (!done && daysLeft != null && daysLeft in 1..14) statusText += " · " + activity.getString(R.string.tasks_days_left, daysLeft.toInt())
            val course = task.optString("course")
            if (course.isNotEmpty()) statusText += " · $course"
            val remote = task.optString("remoteStatus")
            if (remote.isNotEmpty() && !done) statusText += " · $remote"
            if (PlatonLinks.isTaskLink(task.optString("platonUrl"))) statusText += " · Platon"
            val percent = TaskTools.progress(task)
            card.findViewById<android.widget.ProgressBar>(R.id.task_item_progress).apply {
                visibility = if (!done && percent > 0) View.VISIBLE else View.GONE
                progress = percent
                contentDescription = activity.getString(R.string.tasks_progress_label, percent)
            }
            if (!done && due != null && !task.optBoolean("reminderEnabled", true)) {
                statusText += " · " + activity.getString(R.string.task_muted)
            }
            if (!done && percent > 0) statusText += " · $percent%"
            dueView.text = statusText
            dueView.setTextColor(
                activity.getColor(
                    when {
                        done -> R.color.app_muted
                        due != null && due.isBefore(today) -> R.color.app_error
                        today == due -> R.color.app_link
                        else -> R.color.app_ink
                    }
                )
            )
            if (!done && due != null && !due.isAfter(today)) dueView.setTypeface(dueView.typeface, android.graphics.Typeface.BOLD)

            card.setOnClickListener { showTaskDialog(activity, task, "", total, callback) }
            toggle.isChecked = done
            toggle.contentDescription = "${activity.getString(if (done) R.string.tasks_btn_mark_open else R.string.tasks_btn_mark_done)}: $titleText"
            toggle.setOnClickListener { callback.onMutateTask(id, false) }
            options.contentDescription = activity.getString(R.string.tasks_task_options, titleText)
            options.setOnClickListener { showTaskMenu(activity, options, task, done, titleText, id, total, callback) }
            return card
        }

        private fun showTaskMenu(
            activity: MainActivity, anchor: View, task: JSONObject, done: Boolean, titleText: String, id: String,
            total: Int, callback: TaskCallback
        ) {
            val popup = PopupMenu(activity, anchor)
            popup.menu.add(R.string.tasks_btn_edit).setOnMenuItemClickListener {
                showTaskDialog(activity, task, "", total, callback)
                true
            }
            if (task.optBoolean("deadlineManual")) {
                popup.menu.add(R.string.task_resume_platon).setOnMenuItemClickListener {
                    val updated = JSONObject(task.toString())
                    updated.remove("deadlineManual")
                    updated.put("refreshDeadline", true)
                    callback.onSaveTask(updated)
                    true
                }
            }
            popup.menu.add(if (done) R.string.tasks_btn_mark_open else R.string.tasks_btn_mark_done).setOnMenuItemClickListener {
                callback.onMutateTask(id, false)
                true
            }
            val url = task.optString("platonUrl")
            if (PlatonLinks.isTaskLink(url)) {
                popup.menu.add(R.string.tasks_platon_open_task).setOnMenuItemClickListener {
                    UiHelper.browser(activity, url)
                    true
                }
            }
            popup.menu.add(R.string.tasks_btn_delete).setOnMenuItemClickListener {
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.tasks_delete_dialog_title)
                    .setMessage(titleText)
                    .setNegativeButton(R.string.btn_cancel, null)
                    .setPositiveButton(R.string.tasks_btn_delete) { _, _ -> callback.onMutateTask(id, true) }
                    .show()
                true
            }
            popup.show()
        }

        private fun emptyState(
            activity: MainActivity, list: LinearLayout, total: Int, search: TextInputEditText, taskFilter: String,
            onQueryChanged: Consumer<String>, onFilterChanged: Consumer<String>, callback: TaskCallback
        ) {
            val box = UiHelper.empty(
                activity, list,
                activity.getString(if (total == 0) R.string.tasks_empty_title else R.string.tasks_no_match_title),
                activity.getString(if (total == 0) R.string.tasks_empty_desc else R.string.tasks_no_match_desc)
            )
            if (search.text.toString().trim().isNotEmpty()) {
                box.addView(UiHelper.clearSearchButton(activity, search, onQueryChanged))
            } else if (TasksUiState.FILTER_ALL != taskFilter) {
                box.addView(UiHelper.button(activity, "${activity.getString(R.string.tasks_chip_all)} ($total)", {
                    onFilterChanged.accept(TasksUiState.FILTER_ALL)
                }, false))
            } else if (total == 0) {
                val linked = pl.vistula.checker.StudentPrefs(activity).platonLinked
                box.addView(UiHelper.button(
                    activity,
                    activity.getString(if (linked) R.string.tasks_platon_sync else R.string.tasks_platon_connect),
                    { if (linked) callback.onPlatonSync() else callback.onPlatonConnect() },
                    true
                ))
            }
        }

        @JvmStatic
        fun showTaskDialog(
            activity: MainActivity,
            existing: JSONObject?,
            suggestedTitle: String,
            totalCount: Int,
            callback: TaskCallback
        ) {
            showTaskDialog(activity, existing, suggestedTitle, totalCount, callback, false)
        }

        private fun showTaskDialog(
            activity: MainActivity,
            existing: JSONObject?,
            suggestedTitle: String,
            totalCount: Int,
            callback: TaskCallback,
            requirePlaton: Boolean
        ) {
            val inflater = LayoutInflater.from(activity)
            val dialogView = inflater.inflate(R.layout.dialog_task_input, null)

            val name = dialogView.findViewById<TextInputEditText>(R.id.task_input_title)
            val priority = dialogView.findViewById<Spinner>(R.id.task_input_priority)
            val notes = dialogView.findViewById<TextInputEditText>(R.id.task_input_notes)
            val platonUrl = dialogView.findViewById<TextInputEditText>(R.id.task_input_platon_url)
            platonUrl.setText(if (existing == null) "" else existing.optString("platonUrl"))
            val dateBtn = dialogView.findViewById<MaterialButton>(R.id.task_input_date_btn)

            name.setText(if (existing == null) suggestedTitle else existing.optString("title"))

            val prioOptions = arrayOf(
                activity.getString(R.string.tasks_priority_low),
                activity.getString(R.string.tasks_priority_normal),
                activity.getString(R.string.tasks_priority_high)
            )
            priority.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, prioOptions)
            priority.setSelection(if (existing == null) 1 else TaskTools.priority(existing))

            notes.setText(if (existing == null) "" else existing.optString("notes"))

            val progressBar = dialogView.findViewById<android.widget.SeekBar>(R.id.task_input_progress)
            val progressLabel = dialogView.findViewById<TextView>(R.id.task_input_progress_label)
            var progressTouched = false
            progressBar.progress = if (existing == null) 0 else TaskTools.progress(existing)
            progressLabel.text = activity.getString(R.string.tasks_progress_label, progressBar.progress)
            progressBar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) progressTouched = true
                    progressLabel.text = activity.getString(R.string.tasks_progress_label, value)
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(bar: android.widget.SeekBar) {}
            })

            val storedDue = if (existing == null) null else TaskTools.dueDate(existing)
            var due = if (existing == null) LocalDate.now(UsosClient.ZONE) else storedDue
            val storedTime = existing?.let(TaskTools::dueTime)
            var time = storedTime
            val timeBtn = dialogView.findViewById<MaterialButton>(R.id.task_time)
            val clearDate = dialogView.findViewById<MaterialButton>(R.id.task_clear_date)
            val clearTime = dialogView.findViewById<MaterialButton>(R.id.task_clear_time)
            val reminder = dialogView.findViewById<CheckBox>(R.id.task_reminder)
            reminder.isChecked = existing?.optBoolean("reminderEnabled", true) ?: true
            fun updateDeadline() {
                dateBtn.text = due?.let { activity.getString(R.string.task_due_date, it.toString()) }
                    ?: activity.getString(R.string.schedule_btn_choose_date)
                timeBtn.text = time?.let { activity.getString(R.string.task_time_value, it.toString()) }
                    ?: activity.getString(R.string.task_set_time)
                clearDate.visibility = if (due == null) View.GONE else View.VISIBLE
                timeBtn.visibility = clearDate.visibility
                clearTime.visibility = if (time == null) View.GONE else View.VISIBLE
                reminder.visibility = clearDate.visibility
            }
            updateDeadline()
            clearDate.setOnClickListener { due = null; time = null; updateDeadline() }
            clearTime.setOnClickListener { time = null; updateDeadline() }
            dateBtn.setOnClickListener {
                val start = due ?: LocalDate.now(UsosClient.ZONE)
                DatePickerDialog(activity, { _, year, month, day ->
                    due = LocalDate.of(year, month + 1, day)
                    updateDeadline()
                }, start.year, start.monthValue - 1, start.dayOfMonth).show()
            }
            timeBtn.setOnClickListener {
                android.app.TimePickerDialog(activity, { _, hour, minute ->
                    time = java.time.LocalTime.of(hour, minute)
                    updateDeadline()
                }, time?.hour ?: 12, time?.minute ?: 0, true).show()
            }

            val dialog = MaterialAlertDialogBuilder(activity)
                .setTitle(
                    if (existing == null) {
                        activity.getString(R.string.tasks_dialog_new_title)
                    } else {
                        activity.getString(R.string.tasks_dialog_edit_title)
                    }
                )
                .setView(dialogView)
                .setNegativeButton(activity.getString(R.string.btn_cancel), null)
                .setPositiveButton(activity.getString(R.string.btn_save), null)
                .create()

            dialog.setOnShowListener {
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val title = name.text?.toString()?.trim() ?: ""
                    val notesText = notes.text?.toString() ?: ""
                    when {
                        title.isEmpty() -> {
                            name.error = activity.getString(R.string.tasks_error_empty_title)
                            name.requestFocus()
                        }
                        title.length > 200 -> {
                            name.error = activity.getString(R.string.tasks_error_title_length)
                            name.requestFocus()
                        }
                        notesText.length > 2000 -> {
                            notes.error = activity.getString(R.string.tasks_error_notes_length)
                            notes.requestFocus()
                        }
                        existing == null && totalCount >= 200 -> {
                            name.error = activity.getString(R.string.tasks_error_limit)
                        }
                        else -> {
                            val link = try {
                                val normalized = PlatonLinks.normalize(platonUrl.text?.toString() ?: "")
                                require(!(requirePlaton && normalized.isEmpty()))
                                normalized
                            } catch (_: IllegalArgumentException) {
                                platonUrl.error = activity.getString(R.string.tasks_platon_invalid_link)
                                platonUrl.requestFocus()
                                return@setOnClickListener
                            }
                            try {
                                val entry = if (existing == null) JSONObject() else JSONObject(existing.toString())
                                if (link.isEmpty()) entry.remove("platonUrl") else entry.put("platonUrl", link)
                                entry.put("id", if (existing == null) UUID.randomUUID().toString() else existing.optString("id").ifEmpty { UUID.randomUUID().toString() })
                                    .put("title", title)
                                    .put("due", due?.toString())
                                    .put("dueTime", time?.toString())
                                    .put("reminderEnabled", reminder.isChecked)
                                    .put("priority", priority.selectedItemPosition)
                                    .put("notes", notesText.trim())
                                if (existing == null || progressTouched) {
                                    TaskTools.applyProgress(entry, progressBar.progress)
                                    if (!progressTouched) entry.remove("progressManual")
                                }
                                if (existing?.optString("source") == "platon" && (due != storedDue || time != storedTime)) {
                                    entry.remove("refreshDeadline")
                                    entry.put("deadlineManual", true)
                                }
                                dialog.dismiss()
                                callback.onSaveTask(entry)
                            } catch (_: JSONException) {
                            }
                        }
                    }
                }
            }
            dialog.show()
        }
    }
}

