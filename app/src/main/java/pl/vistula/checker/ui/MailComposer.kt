package pl.vistula.checker.ui

import android.content.DialogInterface
import android.text.InputFilter
import android.text.InputType
import android.util.Patterns
import android.view.Gravity
import android.widget.EditText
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
    fun show(activity: MainActivity, account: JSONObject, directory: JSONArray?) {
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
            form.addView(this)
        }
        val to = field(R.string.mail_to, 4096, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val contacts = (0 until (directory?.length() ?: 0)).mapNotNull { i ->
            val entry = directory?.optJSONObject(i) ?: return@mapNotNull null
            val email = StudentServices.text(entry, "email")
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) return@mapNotNull null
            val name = StudentServices.localized(entry.opt("name"), language)
            email to listOf(name, email).filter(String::isNotBlank).distinct().joinToString("\n")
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
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(R.string.mail_compose)
            .setView(ScrollView(activity).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.mail_review, null).show()
        dialog.setCanceledOnTouchOutside(false)
        val review = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        review.setOnClickListener {
            val addresses = to.text.toString().split(',', ';').map { it.trim() }.distinct()
            val title = subject.text.toString().trim()
            val text = body.text.toString()
            val invalid = when {
                addresses.any { !Patterns.EMAIL_ADDRESS.matcher(it).matches() || '|' in it } -> to
                title.isBlank() || title.any(Char::isISOControl) -> subject
                text.isBlank() -> body
                else -> null
            }
            if (invalid != null) {
                invalid.requestFocus()
                invalid.error = activity.getString(R.string.mail_invalid)
                return@setOnClickListener
            }
            MaterialAlertDialogBuilder(activity).setTitle(R.string.mail_review)
                .setMessage(listOf(addresses.joinToString(", "), title, text).joinToString("\n\n"))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.mail_send) { _, _ ->
                    if (activity.isDemo()) {
                        Toast.makeText(activity, R.string.services_demo_action, Toast.LENGTH_LONG).show()
                    } else if (review.isEnabled) {
                        fun sending(active: Boolean) {
                            review.isEnabled = !active
                            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).isEnabled = !active
                            dialog.setCancelable(!active)
                            for (i in 0 until form.childCount) form.getChildAt(i).isEnabled = !active
                        }
                        sending(true)
                        activity.sendMail(account, addresses, title, text, language, failed = {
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
    }
}
