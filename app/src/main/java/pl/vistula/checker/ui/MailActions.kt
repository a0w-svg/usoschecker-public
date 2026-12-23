package pl.vistula.checker.ui

import android.content.DialogInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputFilter
import android.util.Patterns
import android.view.View
import android.widget.EditText
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.ByteArrayOutputStream
import org.json.JSONObject
import pl.vistula.checker.Mailbox
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.core.StudentServices

internal class MailActions(
    private val a: MainActivity, private val account: JSONObject, private val message: JSONObject, private val subject: String
) {
    private val id = message.optString("id")
    private fun toast(label: Int) = Toast.makeText(a, label, Toast.LENGTH_LONG).show()
    private fun confirm(label: Int, text: String, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(a).setTitle(label).setMessage(text)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(label) { _, _ -> onConfirm() }.show()
    }

    private fun update(operation: (Mailbox) -> Unit) {
        a.mailRequest(account, { operation(Mailbox(it)) }, failed = { toast(R.string.mail_check) }) {
            toast(R.string.mail_updated)
            a.refreshStudentServices("usosmail")
        }
    }

    fun delete() = confirm(R.string.mail_delete, subject) { update { it.delete(id) } }
    fun copy() = confirm(R.string.mail_duplicate, a.getString(R.string.mail_no_files, subject)) { update { it.copy(id) } }
    fun refresh() = update { it.refresh(id) }

    private fun line(person: Mailbox.Recipient): String {
        val state = when (person.status) {
            "error" -> a.getString(R.string.mail_failed)
            "sent" -> a.getString(R.string.mail_sent)
            "pending" -> a.getString(R.string.mail_pending)
            else -> ""
        }
        return listOf(person.name, person.email.ifBlank { a.getString(R.string.mail_no_address) }, state)
            .filter { it.isNotBlank() }.joinToString(" · ")
    }

    fun recipients() {
        a.mailRequest(account, { Mailbox(it).recipients(id) }) { people ->
            MaterialAlertDialogBuilder(a).setTitle(a.getString(R.string.mail_recipients, people.size))
                .setMessage(people.joinToString("\n\n", transform = ::line).ifEmpty { a.getString(R.string.mail_no_address) })
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    fun review() {
        val lang = Language.currentLocale(a).language
        a.mailRequest(account, { Mailbox(it).review(id) }) { review ->
            val text = buildList {
                add(review.subject)
                add(review.recipients.joinToString("\n", transform = ::line))
                if (review.copy) add(a.getString(R.string.mail_copy_self))
                if (review.summary) add(a.getString(R.string.mail_summary))
                if (review.files.isNotEmpty()) add(review.files.joinToString("\n"))
                add(review.body)
            }.joinToString("\n\n")
            confirm(if (review.status == "error") R.string.mail_retry else R.string.mail_send, text) {
                a.mailRequest(account, { Mailbox(it).deliver(review, lang) }, failed = { toast(R.string.mail_uncertain) }) {
                    toast(R.string.mail_accepted)
                    a.refreshStudentServices("usosmail")
                }
            }
        }
    }

    private fun edit(title: Int, initial: String, limit: Int, hint: Int, apply: (String) -> Boolean) {
        val field = EditText(a).apply {
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setHint(hint)
            setText(initial)
            filters = arrayOf(InputFilter.LengthFilter(limit))
        }
        val pad = UiHelper.dp(a, 20)
        val frame = android.widget.FrameLayout(a).apply { setPadding(pad, 0, pad, 0); addView(field) }
        val dialog = MaterialAlertDialogBuilder(a).setTitle(title).setView(frame)
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null).show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            if (apply(field.text.toString())) dialog.dismiss() else field.error = a.getString(R.string.mail_invalid_field)
        }
    }

    fun addresses() {
        a.mailRequest(account, { Mailbox(it).group(id) }) { group ->
            val emails = group.getJSONArray("emails")
            val current = (0 until emails.length()).joinToString(", ") { emails.getString(it) }
            edit(R.string.mail_addresses, current, maxOf(4096, current.length), R.string.mail_to) { value ->
                val addresses = value.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }.distinct()
                if (addresses.any { !Patterns.EMAIL_ADDRESS.matcher(it).matches() || '|' in it }) false
                else {
                    val others = listOf("users", "primary_groups", "custom_groups").sumOf { group.getJSONArray(it).length() }
                    confirm(R.string.mail_addresses, a.getString(R.string.mail_preserve, others) + "\n\n" +
                        addresses.joinToString("\n").ifBlank { a.getString(R.string.mail_no_address) }) {
                        update { mail ->
                            mail.addresses(id, addresses)
                            if (others > 0 || addresses.isNotEmpty()) mail.refresh(id)
                        }
                    }
                    true
                }
            }
        }
    }

    fun members() {
        val choices = linkedMapOf(Mailbox.Members.USERS to R.string.mail_users,
            Mailbox.Members.PRIMARY to R.string.mail_primary, Mailbox.Members.CUSTOM to R.string.mail_custom)
        a.mailRequest(account, { Mailbox(it).group(id) }) { group ->
            val names = choices.map { (type, title) ->
                a.getString(R.string.mail_filter, a.getString(title), group.getJSONArray(type.field).length())
            }
            MaterialAlertDialogBuilder(a).setTitle(R.string.mail_members).setItems(names.toTypedArray()) { _, index ->
                val type = choices.keys.elementAt(index)
                val title = choices.getValue(type)
                val ids = group.getJSONArray(type.field)
                val initial = (0 until ids.length()).joinToString(", ") { ids.getJSONObject(it).getString("id") }
                edit(title, initial, maxOf(4096, initial.length), R.string.mail_ids) { raw ->
                    val values = raw.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }.distinct()
                    if (values.any { !it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }) false
                    else {
                        confirm(title, a.getString(R.string.mail_replace, values.size) + "\n" + values.joinToString(", ")) {
                            update { mail ->
                                mail.members(id, type, values)
                                mail.refresh(id)
                            }
                        }
                        true
                    }
                }
            }.show()
        }
    }

    private fun bytes(uri: Uri): ByteArray {
        val input = a.contentResolver.openInputStream(uri) ?: throw java.io.IOException()
        return input.use {
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(result.size() + count <= 8_000_000) { a.getString(R.string.error_file_too_large) }
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        }
    }

    fun pick() {
        a.selectMailAttachment { uri ->
            a.mailRequest(account, {
                a.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }.orEmpty().filterNot { it.isISOControl() || it in "/\\" }.take(100)
            }) { name ->
                edit(R.string.mail_upload, name, 100, R.string.mail_filename) { value ->
                    if (value.isBlank() || value.any { it.isISOControl() || it in "/\\" }) false
                    else {
                        confirm(R.string.mail_upload, "$subject\n\n$value") {
                            update { it.upload(id, value, bytes(uri)) }
                        }
                        true
                    }
                }
            }
        }
    }

    fun attachment(file: JSONObject) {
        val url = StudentServices.text(file, "url")
        val key = file.optString("id")
        val name = file.optString("filename")
        val options = linkedMapOf<Int, () -> Unit>()
        if (url.isNotBlank()) options[R.string.mail_attachment_open] = { UiHelper.browser(a, url) }
        if (!a.isDemo() && message.optString("status") == "draft" && key.isNotEmpty()) {
            options[R.string.mail_describe] = {
                edit(R.string.mail_describe, file.optString("description"), 200, R.string.mail_describe) { value ->
                    update { it.describe(key, value) }
                    true
                }
            }
            options[R.string.mail_remove] = { confirm(R.string.mail_remove, name) { update { it.remove(key) } } }
        }
        if (options.isEmpty()) toast(R.string.mail_unavailable)
        else MaterialAlertDialogBuilder(a).setTitle(name).setItems(options.keys.map { a.getString(it) }.toTypedArray()) { _, i ->
            options.values.elementAt(i).invoke()
        }.show()
    }
}
