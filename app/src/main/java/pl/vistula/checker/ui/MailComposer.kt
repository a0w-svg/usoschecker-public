package pl.vistula.checker.ui

import android.content.DialogInterface
import android.text.InputFilter
import android.text.InputType
import android.util.Patterns
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import pl.vistula.checker.Mailbox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.core.StudentServices

internal object MailComposer {
    fun show(activity: MainActivity, account: JSONObject, directory: JSONArray?, draft: JSONObject? = null, limit: Int = -1) {
        val language = Language.currentLocale(activity).language
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelper.dp(activity, 20)
            setPadding(pad, 0, pad, 0)
        }
        fun field(label: Int, limit: Int, type: Int) = EditText(activity).apply {
            hint = activity.getString(label)
            inputType = InputType.TYPE_CLASS_TEXT or type
            filters = arrayOf(InputFilter.LengthFilter(limit))
            minimumHeight = UiHelper.dp(activity, 48)
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            form.addView(this)
        }
        val to = field(R.string.mail_to, 4096, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        if (limit >= 0) UiHelper.note(activity, form, activity.getString(R.string.mail_limit, limit), Tone.MUTED)
        val contacts = (0 until (directory?.length() ?: 0)).mapNotNull { i ->
            val entry = directory?.optJSONObject(i) ?: return@mapNotNull null
            val email = StudentServices.text(entry, "email")
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) return@mapNotNull null
            val name = StudentServices.localized(entry.opt("name"), language)
            val description = pl.vistula.checker.core.StudentExtras.plainTextIfHtml(
                StudentServices.localized(entry.opt("description"), language)).take(250)
            email to listOf(name, email, description).filter(String::isNotBlank).distinct().joinToString("\n")
        }
        if (contacts.isNotEmpty()) {
            form.addView(UiHelper.actionRow(activity, activity.getString(R.string.mail_directory)) {
                MaterialAlertDialogBuilder(activity).setTitle(R.string.mail_directory)
                    .setItems(contacts.map { it.second }.toTypedArray()) { _, index ->
                        if (to.text.isNotBlank()) to.append(", ")
                        to.append(contacts[index].first)
                    }.show()
            })
        }
        val subject = field(R.string.mail_subject, 200, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val body = field(R.string.mail_body, 15000, InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        body.minLines = 5
        body.gravity = Gravity.TOP or Gravity.START
        val editing = draft != null
        if (draft != null) {
            to.visibility = android.view.View.GONE
            subject.setText(StudentServices.text(draft, "subject"))
            body.setText(StudentServices.text(draft, "content"))
        }
        fun option(label: Int, key: String) = CheckBox(activity).apply {
            setText(label)
            isChecked = draft?.optBoolean(key) == true
            minimumHeight = UiHelper.dp(activity, 48)
            form.addView(this)
        }
        val copy = option(R.string.mail_copy_self, "send_to_myself")
        val summary = option(R.string.mail_summary, "send_summary")
        UiHelper.note(activity, form, activity.getString(R.string.mail_draft_help), Tone.MUTED)
        val builder = MaterialAlertDialogBuilder(activity).setTitle(if (editing) R.string.mail_edit else R.string.mail_compose)
            .setView(ScrollView(activity).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (editing) R.string.btn_save else R.string.mail_review, null)
        if (!editing) builder.setNeutralButton(R.string.mail_save, null)
        val dialog = builder.show()
        dialog.setCanceledOnTouchOutside(false)
        val review = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        fun sending(active: Boolean) {
            review.isEnabled = !active
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).isEnabled = !active
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).isEnabled = !active
            dialog.setCancelable(!active)
            for (i in 0 until form.childCount) form.getChildAt(i).isEnabled = !active
        }
        fun submit(save: Boolean) {
            val addresses = to.text.toString().split(',', ';').map { it.trim() }.filter { it.isNotBlank() }.distinct()
            val title = subject.text.toString().trim()
            val text = body.text.toString()
            val sendCopy = copy.isChecked
            val sendSummary = summary.isChecked
            val invalid = when {
                !save && addresses.isEmpty() -> to
                limit >= 0 && addresses.size > limit -> to
                addresses.any { !Patterns.EMAIL_ADDRESS.matcher(it).matches() || '|' in it } -> to
                (!save && title.isBlank()) || title.any(Char::isISOControl) -> subject
                text.isBlank() && (!save || title.isBlank()) -> body
                else -> null
            }
            if (invalid != null) {
                invalid.requestFocus()
                invalid.error = if (limit >= 0 && addresses.size > limit) activity.getString(R.string.mail_limit, limit)
                    else activity.getString(R.string.mail_invalid)
                return
            }
            if (save) {
                sending(true)
                var savedId: String? = null
                activity.mailRequest(account, { client ->
                    val mail = Mailbox(client)
                    val id = mail.draft(draft?.getString("id"), title, text, sendCopy, sendSummary)
                    savedId = id
                    if (addresses.isNotEmpty()) {
                        mail.addresses(id, addresses)
                        mail.refresh(id)
                    }
                    id
                }, failed = {
                    sending(false)
                    if (savedId != null) {
                        dialog.dismiss()
                        Toast.makeText(activity, R.string.mail_partial, Toast.LENGTH_LONG).show()
                        activity.refreshStudentServices("usosmail")
                    }
                }) {
                    dialog.dismiss()
                    Toast.makeText(activity, R.string.mail_saved, Toast.LENGTH_LONG).show()
                    activity.refreshStudentServices("usosmail")
                }
                return
            }
            MaterialAlertDialogBuilder(activity).setTitle(R.string.mail_review)
                .setMessage(listOfNotNull(addresses.joinToString(", "), title,
                    copy.text.takeIf { sendCopy }, summary.text.takeIf { sendSummary }, text).joinToString("\n\n"))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.mail_send) { _, _ ->
                    if (activity.isDemo()) {
                        Toast.makeText(activity, R.string.services_demo_action, Toast.LENGTH_LONG).show()
                    } else if (review.isEnabled) {
                        sending(true)
                        activity.mailRequest(account, { client ->
                            client.sendMail(addresses, title, text, language, sendCopy, sendSummary)
                        }, failed = {
                            sending(false)
                            Toast.makeText(activity, R.string.mail_uncertain, Toast.LENGTH_LONG).show()
                        }) {
                            dialog.dismiss()
                            Toast.makeText(activity, R.string.mail_accepted, Toast.LENGTH_LONG).show()
                            activity.refreshStudentServices("usosmail")
                        }
                    }
                }.show()
        }
        review.setOnClickListener { submit(editing) }
        if (!editing) dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener { submit(true) }
    }
}
