package pl.vistula.checker.core

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Device-local read receipts. Only opaque keys are kept, independently of refreshable data. */
object UsosNotices {
    const val READ = "usosNoticesRead"
    data class Item(val key: String, val title: String, val body: String, val date: String, val read: Boolean)

    fun list(state: JSONObject, language: String, demo: Boolean = false): List<Item> {
        val services = state.optJSONObject("studentServices") ?: return emptyList()
        val data = services.optJSONObject("statements")?.optJSONObject("data")
            ?: services.optJSONObject("communications")?.optJSONObject("data") ?: return emptyList()
        val seen = keys(state)
        val items = mutableListOf<Item>()
        fun add(source: String, title: String, body: String, date: String, id: String) {
            if (title.isBlank() && body.isBlank()) return
            val identity = id.ifBlank { "$title\n$body" }
            val key = UUID.nameUUIDFromBytes("$source:$identity:$date".toByteArray()).toString()
            items.add(Item(key, title.ifBlank { body.take(100) }, body, date, key in seen))
        }
        if (demo || StudentServices.hasScope(state.optString("scopes"), "events")) {
            val rows = data.optJSONArray("notifications") ?: JSONArray()
            for (i in 0 until rows.length()) {
                val n = rows.optJSONObject(i) ?: continue
                val summary = StudentExtras.plainTextIfHtml(ApiLanguage.text(n.opt("summary"), language))
                val type = StudentServices.text(n, "type")
                add("event", summary.ifBlank { type }.take(160), if (summary.length > 160) summary else "",
                    StudentServices.text(n, "created"), StudentServices.text(n, "id"))
            }
        }
        val rows = data.optJSONArray("statements") ?: JSONArray()
        for (i in 0 until rows.length()) {
            val s = rows.optJSONObject(i) ?: continue
            add("statement", StudentServices.text(s, "subject"), StudentServices.text(s, "content"),
                StudentServices.text(s, "sent_at"), StudentServices.text(s, "id"))
        }
        return items.distinctBy { it.key }.sortedWith(compareBy<Item> { it.read }.thenByDescending { it.date })
    }

    private fun keys(state: JSONObject): Set<String> {
        val rows = state.optJSONArray(READ) ?: return emptySet()
        return (0 until rows.length()).map { rows.optString(it) }.toSet()
    }

    fun mark(state: JSONObject, ids: Set<String>, read: Boolean) {
        val previous = keys(state) - ids
        val updated = if (read) previous + ids else previous
        state.put(READ, JSONArray(updated.toList().takeLast(200)))
    }

    fun failedMail(state: JSONObject): Int {
        if (!StudentServices.hasScope(state.optString("scopes"), "mailclient")) return 0
        val rows = state.optJSONObject("studentServices")?.optJSONObject("usosmail")
            ?.optJSONObject("data")?.optJSONArray("messages") ?: return 0
        return (0 until rows.length()).count { rows.optJSONObject(it)?.optString("status") == "error" }
    }
}
