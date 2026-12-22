package pl.vistula.checker.core

import java.time.Instant
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Privacy-minimized local study-data backup (strictly allowlisted, zero credentials or account tokens).
 * Exports/imports only user-authored tasks, attendance counts, and API catalog favorites.
 */
object StudyDataBackup {
    const val FORMAT = "vistula_study_backup"
    const val VERSION = 1
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
    const val MAX_TASKS = 500
    const val MAX_ATTENDANCE = 300
    const val MAX_FAVORITES = 200

    private val ALLOWED_TASK_FIELDS = setOf("id", "title", "course", "due", "notes", "done", "priority", "progress")
    private val ALLOWED_ATTENDANCE_FIELDS = setOf("name", "courseId", "term", "classType", "absences", "limit", "notes", "lessons", "title", "course", "type")

    data class Payload(
        val tasks: JSONArray,
        val attendance: JSONObject,
        val apiFavorites: List<String>
    )

    @JvmStatic
    @JvmOverloads
    fun exportJson(
        tasks: JSONArray?,
        attendance: JSONObject?,
        apiFavorites: Collection<String>?,
        exportedAt: Instant = Instant.now()
    ): String {
        val safeTasks = JSONArray()
        if (tasks != null) {
            for (i in 0 until minOf(tasks.length(), MAX_TASKS)) {
                val src = tasks.optJSONObject(i) ?: continue
                val title = src.optString("title").trim()
                if (title.isEmpty()) continue
                val out = JSONObject()
                for (key in ALLOWED_TASK_FIELDS) {
                    if (src.has(key) && !src.isNull(key)) {
                        val v = src.opt(key)
                        if (v is String || v is Number || v is Boolean) out.put(key, v)
                    }
                }
                TaskTools.dueTime(src)?.let { out.put("dueTime", it.toString()) }
                if (!src.optBoolean("reminderEnabled", true)) out.put("reminderEnabled", false)
                safeTasks.put(out)
            }
        }

        val safeAttendance = JSONObject()
        if (attendance != null) {
            var count = 0
            for (key in attendance.keys().asSequence().toList().sorted()) {
                if (count >= MAX_ATTENDANCE) break
                val src = attendance.optJSONObject(key) ?: continue
                val out = JSONObject()
                for (field in ALLOWED_ATTENDANCE_FIELDS) {
                    if (!src.has(field) || src.isNull(field)) continue
                    val v = src.opt(field)
                    when {
                        field == "lessons" && v is JSONArray -> {
                            val lessons = JSONArray()
                            for (j in 0 until minOf(v.length(), 200)) {
                                val id = v.optString(j).trim()
                                if (id.isNotEmpty()) lessons.put(id.take(120))
                            }
                            out.put(field, lessons)
                        }
                        v is String || v is Number || v is Boolean -> out.put(field, v)
                    }
                }
                safeAttendance.put(key, out)
                count++
            }
        }

        val safeFavorites = JSONArray()
        apiFavorites.orEmpty()
            .map { it.trim() }
            .filter { it.matches(Regex("services/(?:[a-z0-9_]+/)+[a-z0-9_]+")) }
            .distinct()
            .sorted()
            .take(MAX_FAVORITES)
            .forEach { safeFavorites.put(it) }

        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", exportedAt.toString())
            .put("tasks", safeTasks)
            .put("attendance", safeAttendance)
            .put("apiFavorites", safeFavorites)
            .toString(2)
    }

    @JvmStatic
    fun parseImport(rawJson: String): Payload {
        val bytes = rawJson.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BACKUP_BYTES) { "Backup file exceeds 2 MB limit." }
        val root = try {
            JSONObject(rawJson)
        } catch (e: JSONException) {
            throw IllegalArgumentException("Invalid backup JSON.", e)
        }
        require(root.optString("format") == FORMAT) { "Unsupported backup format." }
        val version = root.optInt("version", -1)
        require(version == VERSION) { "Unsupported backup version: $version" }

        val rawTasks = root.optJSONArray("tasks") ?: JSONArray()
        val safeTasks = JSONArray()
        for (i in 0 until minOf(rawTasks.length(), MAX_TASKS)) {
            val src = rawTasks.optJSONObject(i) ?: continue
            val title = src.optString("title").trim().take(200)
            if (title.isEmpty()) continue
            val out = JSONObject()
            out.put("id", src.optString("id").trim().take(80).ifEmpty { "imp-$i" })
            out.put("title", title)
            out.put("course", src.optString("course").trim().take(200))
            val due = src.optString("due").trim()
            if (due.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) out.put("due", due)
            TaskTools.dueTime(src)?.let { out.put("dueTime", it.toString()) }
            if (!src.optBoolean("reminderEnabled", true)) out.put("reminderEnabled", false)
            out.put("notes", src.optString("notes").take(4000))
            out.put("done", src.optBoolean("done", false))
            out.put("priority", src.optInt("priority", 1).coerceIn(0, 2))
            out.put("progress", src.optInt("progress", 0).coerceIn(0, 100))
            safeTasks.put(out)
        }

        val rawAttendance = root.optJSONObject("attendance") ?: JSONObject()
        val safeAttendance = JSONObject()
        var count = 0
        for (key in rawAttendance.keys().asSequence().toList().sorted()) {
            if (count >= MAX_ATTENDANCE || key.length > 400) continue
            val src = rawAttendance.optJSONObject(key) ?: continue
            val name = src.optString("name").ifBlank { src.optString("title") }.trim().take(200)
            if (name.isEmpty()) continue
            val courseId = src.optString("courseId").ifBlank { src.optString("course") }.trim().take(200)
            val classType = src.optString("classType").ifBlank { src.optString("type") }.trim().take(80)
            val out = JSONObject()
                .put("name", name)
                .put("courseId", courseId)
                .put("term", src.optString("term").trim().take(40))
                .put("classType", classType)
                .put("absences", src.optInt("absences", 0).coerceIn(0, 999))
                .put("limit", src.optInt("limit", AttendanceTracker.LIMIT).coerceIn(1, 999))
                .put("notes", src.optString("notes").take(4000))
            val lessons = JSONArray()
            src.optJSONArray("lessons")?.let { arr ->
                for (j in 0 until minOf(arr.length(), 200)) {
                    val id = arr.optString(j).trim()
                    if (id.isNotEmpty()) lessons.put(id.take(120))
                }
            }
            out.put("lessons", lessons)
            safeAttendance.put(key, out)
            count++
        }

        val rawFavs = root.optJSONArray("apiFavorites") ?: JSONArray()
        val favorites = LinkedHashSet<String>()
        for (i in 0 until minOf(rawFavs.length(), MAX_FAVORITES)) {
            val method = rawFavs.optString(i).trim()
            if (method.matches(Regex("services/(?:[a-z0-9_]+/)+[a-z0-9_]+"))) {
                favorites.add(method)
            }
        }
        return Payload(safeTasks, safeAttendance, favorites.toList())
    }
}
