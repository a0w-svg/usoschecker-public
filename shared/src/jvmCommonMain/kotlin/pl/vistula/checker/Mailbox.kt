package pl.vistula.checker

import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.core.StudentServices

internal enum class MailAction(val path: String) {
    CREATE("services/mailclient/create_message"),
    UPDATE("services/mailclient/update_message"),
    COPY("services/mailclient/copy_message"),
    DELETE("services/mailclient/delete_messages"),
    ADDRESSES("services/mailclient/update_recipients_group"),
    REFRESH("services/mailclient/refresh_recipients"),
    SEND("services/mailclient/send_message"),
    RETRY("services/mailclient/retry_send_message"),
    UPLOAD("services/mailclient/put_attachment"),
    DESCRIBE("services/mailclient/update_attachment"),
    REMOVE("services/mailclient/delete_attachments")
}

/** Message bodies, recipients and uploaded bytes are used only during the foreground operation. */
class Mailbox(private val client: UsosClient) {
    private fun id(value: String) = value.also { require(it.matches(Regex("[A-Za-z0-9_-]{1,64}"))) }
    private fun key(value: String) = mapOf("message_id" to id(value))
    private fun result(response: JSONObject, field: String) = id(StudentServices.text(response, field))

    fun draft(messageId: String?, subject: String, body: String, copy: Boolean, summary: Boolean): String {
        require(subject.length <= 200 && subject.none(Char::isISOControl) && body.length <= 15000)
        require(subject.isNotBlank() || body.isNotBlank())
        val params = mapOf("subject" to subject, "content" to body, "content_format" to "plain",
            "send_to_myself" to copy.toString(), "send_summary" to summary.toString())
        if (messageId == null) return result(client.mailPost(MailAction.CREATE, params), "message_id")
        client.mailPost(MailAction.UPDATE, key(messageId) + params)
        return messageId
    }

    fun copy(messageId: String) = result(client.mailPost(MailAction.COPY, key(messageId)), "message_id")

    fun delete(messageId: String) {
        val deleted = client.mailPost(MailAction.DELETE, mapOf("message_ids" to id(messageId)))
        check(deleted.getJSONArray("matched").optString(0) == messageId)
    }

    fun group(messageId: String): JSONObject = JSONObject(client.get("services/mailclient/recipients_group",
        key(messageId) + ("fields" to "emails|users[id]|primary_groups[id]|custom_groups[id]")))

    fun addresses(messageId: String, addresses: List<String>) {
        require(addresses.all { it.matches(Regex("[^@|,;\\s\\p{Cntrl}]+@[^@|,;\\s\\p{Cntrl}]+")) })
        // Leave USOS users and groups untouched. Refresh is a separate, recoverable operation.
        client.mailPost(MailAction.ADDRESSES, key(messageId) + ("emails" to addresses.distinct().joinToString("|")))
    }

    enum class Members(val field: String, val parameter: String) {
        USERS("users", "user_ids"),
        PRIMARY("primary_groups", "primary_group_ids"),
        CUSTOM("custom_groups", "custom_group_ids")
    }

    fun members(messageId: String, type: Members, ids: List<String>) {
        val values = ids.distinct().joinToString("|") { id(it) }
        client.mailPost(MailAction.ADDRESSES, key(messageId) + (type.parameter to values))
    }

    fun refresh(messageId: String) { client.mailPost(MailAction.REFRESH, key(messageId)) }

    data class Recipient(val email: String, val name: String, val status: String)
    fun recipients(messageId: String): List<Recipient> {
        val rows = JSONArray(client.get("services/mailclient/recipients", key(messageId) +
            ("fields" to "email|user[first_name|last_name]|status")))
        return (0 until rows.length()).map {
            val row = rows.getJSONObject(it)
            val user = row.optJSONObject("user")
            Recipient(StudentServices.text(row, "email"),
                listOf("first_name", "last_name").joinToString(" ") { field -> StudentServices.text(user, field) }.trim(),
                StudentServices.text(row, "status"))
        }
    }

    data class Review(val id: String, val status: String, val subject: String, val body: String,
                      val files: List<String>, val recipients: List<Recipient>, val copy: Boolean, val summary: Boolean)

    fun review(messageId: String): Review {
        val message = ToolServiceData.fetchMailMessage(client, messageId)
        val status = message.getString("status")
        check(status == "error" || (status == "draft" && message.getBoolean("recipients_valid")))
        val files = message.getJSONArray("attachments")
        check(files.length() == message.getInt("attachmentCount") && !message.optBoolean("content_truncated"))
        val recipients = recipients(messageId).sortedWith(compareBy<Recipient> { it.email }.thenBy { it.name })
        check(recipients.size == message.getInt("recipients_count") && recipients.any { it.email.isNotBlank() })
        return Review(messageId, status, message.getString("subject"), message.getString("content"),
            (0 until files.length()).map {
                val file = files.getJSONObject(it)
                id(file.getString("id")) + " · " + file.getString("filename")
            }, recipients, message.getBoolean("send_to_myself"), message.getBoolean("send_summary"))
    }

    fun deliver(confirmed: Review, language: String) {
        check(review(confirmed.id) == confirmed)
        val action = if (confirmed.status == "error") MailAction.RETRY else MailAction.SEND
        client.mailPost(action, key(confirmed.id) + ("lang" to if (language == "pl") "pl" else "en"))
    }

    fun upload(messageId: String, name: String, bytes: ByteArray): String {
        require(name.isNotBlank() && name.length <= 100 && name.none { it.isISOControl() || it in "/\\" })
        require(bytes.size in 1..8_000_000)
        return result(client.mailPost(MailAction.UPLOAD, key(messageId) + ("filename" to name), bytes), "attachment_id")
    }

    fun describe(attachmentId: String, description: String) {
        require(description.length <= 200)
        client.mailPost(MailAction.DESCRIBE, mapOf("attachment_id" to id(attachmentId), "description" to description))
    }

    fun remove(attachmentId: String) {
        val deleted = client.mailPost(MailAction.REMOVE, mapOf("attachment_ids" to id(attachmentId)))
        check(deleted.getJSONArray("matched").optString(0) == attachmentId)
    }
}
