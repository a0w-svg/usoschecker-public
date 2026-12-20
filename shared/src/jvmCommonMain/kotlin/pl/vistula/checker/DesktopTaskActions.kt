package pl.vistula.checker

import java.time.LocalDate
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.core.TaskTools

/** Desktop uses the same validation and limits as mobile; legacy entries acquire an ID on edit. */
object DesktopTaskActions {
    fun create(source: JSONArray?, title: String, course: String, due: String): JSONArray {
        require(course.length <= 200)
        if (due.isNotBlank()) LocalDate.parse(due.trim())
        return TaskTools.save(source, JSONObject().put("id", UUID.randomUUID().toString()).put("title", title.trim())
            .put("course", course.trim()).put("due", due.trim()).put("done", false).put("createdAt", System.currentTimeMillis()))
    }

    fun update(
        source: JSONArray?,
        target: JSONObject,
        title: String,
        course: String,
        due: String,
        notes: String = target.optString("notes"),
        priority: Int = target.optInt("priority", 1),
        progress: Int = target.optInt("progress", 0)
    ): JSONArray {
        require(title.trim().isNotEmpty())
        require(course.length <= 200)
        if (due.isNotBlank()) LocalDate.parse(due.trim())
        val rows = JSONArray(source?.toString() ?: "[]")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (!same(row, target)) continue
            val id = row.optString("id").ifEmpty { UUID.randomUUID().toString() }
            val updated = JSONObject(row.toString())
                .put("id", id)
                .put("title", title.trim())
                .put("course", course.trim())
                .put("due", due.trim())
                .put("notes", notes.take(4000))
                .put("priority", priority.coerceIn(0, 2))
                .put("progress", progress.coerceIn(0, 100))
            rows.put(i, updated)
            return rows
        }
        return rows
    }

    private fun same(row: JSONObject, target: JSONObject): Boolean =
        if (target.optString("id").isNotEmpty()) row.optString("id") == target.optString("id")
        else row.toString() == target.toString()

    fun toggle(source: JSONArray?, target: JSONObject): JSONArray {
        val rows = JSONArray(source?.toString() ?: "[]")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (!same(row, target)) continue
            if (row.optString("id").isEmpty()) row.put("id", UUID.randomUUID().toString())
            val nextDone = !row.optBoolean("done")
            row.put("done", nextDone)
            row.put("progress", if (nextDone) 100 else 0)
            return rows
        }
        return rows
    }

    fun delete(source: JSONArray?, target: JSONObject): JSONArray {
        val result = JSONArray()
        var removed = false
        if (source != null) for (i in 0 until source.length()) {
            val row = source.optJSONObject(i) ?: continue
            if (!removed && same(row, target)) removed = true else result.put(JSONObject(row.toString()))
        }
        return result
    }
}
