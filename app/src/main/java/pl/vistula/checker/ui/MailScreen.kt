package pl.vistula.checker.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.DemoStudentServices
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.ToolServiceData
import pl.vistula.checker.core.StudentSearch
import pl.vistula.checker.core.StudentServices

internal class MailScreen(private val activity: MainActivity, private val account: JSONObject) {
    private val labels = linkedMapOf("" to R.string.mail_all, "draft" to R.string.mail_drafts,
        "sent" to R.string.mail_sent, "pending" to R.string.mail_pending, "error" to R.string.mail_failed)
    private fun label(status: String) = labels[status]?.let { activity.getString(it) } ?: status

    fun render(content: LinearLayout, data: JSONObject?) {
        content.addView(UiHelper.button(activity, activity.getString(R.string.mail_compose), {
            MailComposer.show(activity, account, data?.optJSONArray("caseCategories"), limit = data?.optInt("addressLimit", -1) ?: -1)
        }, true))
        val messages = data?.optJSONArray("messages") ?: JSONArray()
        if (messages.length() == 0) {
            if (data != null) UiHelper.note(activity, content, activity.getString(R.string.mail_empty), Tone.MUTED)
            return
        }
        val rows = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
            .sortedByDescending { it.optString("date") }
        val query = UiHelper.searchField(activity, content, activity.getString(R.string.mail_search), activity.mailQuery, null, null)
        val filters = android.widget.HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val chips = com.google.android.material.chip.ChipGroup(activity).apply {
            isSingleLine = true
            isSingleSelection = true
            isSelectionRequired = true
        }
        filters.addView(chips)
        content.addView(filters)
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)
        var selected = activity.mailFilter
        fun populate(limit: Int = 25) {
            list.removeAllViews()
            val found = rows.filter { m ->
                val status = m.optString("status")
                (selected.isEmpty() || status == selected) && StudentSearch.matches(query.text.toString(),
                    m.optString("subject"), label(status), m.optString("date"))
            }
            if (found.isEmpty()) UiHelper.note(activity, list, activity.getString(R.string.news_no_match_title), Tone.MUTED)
            val tray = if (found.isEmpty()) return else UiHelper.tray(activity, list)
            found.take(limit).forEachIndexed { index, row ->
                if (index > 0) UiHelper.trayDivider(activity, tray)
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    val pad = UiHelper.dp(activity, 14)
                    setPadding(pad, pad, pad, pad)
                    isFocusable = true
                    setOnClickListener { open(row.getString("id")) }
                }
                val status = row.optString("status")
                UiHelper.add(activity, box, row.optString("subject").ifBlank { activity.getString(R.string.mail_untitled) },
                    16, Tone.INK, true)
                UiHelper.note(activity, box, listOf(label(status), row.optString("date")).filter { it.isNotBlank() }
                    .joinToString(" · "), if (status == "error") Tone.ERROR else Tone.MUTED)
                tray.addView(box)
            }
            if (found.size > limit) list.addView(UiHelper.actionRow(activity, activity.getString(R.string.mail_more)) {
                populate(limit + 25)
            })
        }
        for ((key, title) in labels) {
            val count = rows.count { key.isEmpty() || key == it.optString("status") }
            val chip = com.google.android.material.chip.Chip(activity).apply {
                id = View.generateViewId()
                text = activity.getString(R.string.mail_filter, activity.getString(title), count)
                isCheckable = true
                setOnClickListener { selected = key; activity.mailFilter = key; populate() }
            }
            chips.addView(chip)
            if (key == selected) {
                chips.check(chip.id)
                chip.post { filters.scrollTo(chip.left - (filters.width - chip.width) / 2, 0) }
            }
        }
        UiHelper.watchSearch(query) { activity.mailQuery = it; populate() }
        populate()
        if ((data?.optInt("messageCount") ?: 0) > rows.size) {
            UiHelper.note(activity, content, activity.getString(R.string.mail_limited, rows.size), Tone.MUTED)
        }
    }

    fun open(id: String) {
        if (activity.isDemo()) detail(DemoStudentServices.demoMailMessage(id))
        else activity.mailRequest(account, { ToolServiceData.fetchMailMessage(it, id) }) { detail(it) }
    }

    private fun detail(message: JSONObject) {
        val subject = StudentServices.text(message, "subject").ifBlank { activity.getString(R.string.mail_untitled) }
        val status = message.optString("status")
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelper.dp(activity, 20)
            setPadding(pad, 0, pad, 0)
        }
        val commands = linkedMapOf<Int, () -> Unit>()
        fun action(title: Int, run: () -> Unit) { commands[title] = run }
        val builder = MaterialAlertDialogBuilder(activity).setTitle(subject)
            .setView(ScrollView(activity).apply { addView(box) }).setNegativeButton(R.string.btn_close, null)
        if (!activity.isDemo()) {
            builder.setNeutralButton(R.string.mail_actions) { _, _ ->
                MaterialAlertDialogBuilder(activity).setTitle(subject)
                    .setItems(commands.keys.map { activity.getString(it) }.toTypedArray()) { _, position ->
                        commands.values.elementAt(position).invoke()
                    }.show()
            }
        }
        val dialog = builder.create()
        val actions = MailActions(activity, account, message, subject)
        UiHelper.note(activity, box, listOf(label(status), message.optString("date")).joinToString(" · "), Tone.MUTED)
        if (message.has("recipients_count")) UiHelper.note(activity, box,
            activity.getString(R.string.mail_recipients, message.optInt("recipients_count")), Tone.MUTED)
        if (!activity.isDemo()) {
            action(R.string.mail_delivery) { actions.recipients() }
            if (status == "draft") {
                if (message.optBoolean("editable")) action(R.string.mail_edit) { MailComposer.show(activity, account, null, message) }
                action(R.string.mail_addresses) { actions.addresses() }
                action(R.string.mail_members) { actions.members() }
                action(R.string.mail_rebuild) { actions.refresh() }
                action(R.string.mail_upload) { actions.pick() }
                if (message.optBoolean("recipients_valid") && message.optInt("recipients_count") > 0) {
                    action(R.string.mail_review) { actions.review() }
                } else {
                    UiHelper.note(activity, box, activity.getString(R.string.mail_prepare), Tone.MUTED)
                }
            } else if (status == "error") action(R.string.mail_retry) { actions.review() }
        }
        box.addView(UiHelper.text(activity, StudentServices.text(message, "content")
            .ifBlank { activity.getString(R.string.mail_content_empty) }, 15, Tone.INK, false).apply { setTextIsSelectable(true) })
        if (message.optBoolean("content_truncated")) UiHelper.note(activity, box, activity.getString(R.string.mail_content_limited), Tone.MUTED)
        val files = message.optJSONArray("attachments") ?: JSONArray()
        if (files.length() > 0) UiHelper.add(activity, box, activity.getString(R.string.mail_attachments), 15, Tone.INK, true)
        for (i in 0 until files.length()) {
            val file = files.getJSONObject(i)
            val name = file.optString("filename").ifBlank { file.optString("id") }
            val size = if (file.has("size")) " · " + android.text.format.Formatter.formatShortFileSize(activity, file.optLong("size")) else ""
            box.addView(UiHelper.actionRow(activity, name + size) {
                if (status == "draft" && !activity.isDemo()) dialog.dismiss()
                actions.attachment(file)
            })
            if (file.optString("description").isNotBlank()) UiHelper.note(activity, box, file.optString("description"), Tone.MUTED)
        }
        if (!activity.isDemo()) {
            action(R.string.mail_duplicate) { actions.copy() }
            if (status != "pending") action(R.string.mail_delete) { actions.delete() }
        }
        val primary = when {
            commands.containsKey(R.string.mail_review) -> R.string.mail_review
            commands.containsKey(R.string.mail_retry) -> R.string.mail_retry
            commands.containsKey(R.string.mail_edit) -> R.string.mail_edit
            else -> null
        }
        if (primary != null) {
            dialog.setButton(android.content.DialogInterface.BUTTON_POSITIVE, activity.getString(primary)) { _, _ ->
                commands.getValue(primary).invoke()
            }
        }
        dialog.show()
    }
}
