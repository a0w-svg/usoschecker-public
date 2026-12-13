package pl.vistula.checker.core

import org.json.JSONArray
import org.json.JSONObject

/** Plain-text preview only. Keep the original payload for export. */
object ApiResultText {
    private const val LIMIT = 100_000

    fun readable(json: String, language: String): String? {
        if (json.length > LIMIT) return null
        val root = try {
            when (json.trimStart().firstOrNull()) {
                '{' -> JSONObject(json)
                '[' -> JSONArray(json)
                else -> return null
            }
        } catch (_: org.json.JSONException) {
            return null
        }
        val text = StringBuilder()
        val languages = listOf(language, "en", "pl", "uk")
        fun append(value: Any?, label: String, level: Int) {
            val child = if (label.isEmpty()) level else level + 1
            fun line(body: String) {
                text.append("  ".repeat(level))
                if (label.isNotEmpty()) text.append(label).append("  ")
                text.append(body).append('\n')
            }
            if (level >= 12) return line("…")
            when (value) {
                is JSONObject -> {
                    if (value.length() == 0) return line("—")
                    if (value.length() <= 3 && value.keys().asSequence().all { it in languages }) {
                        val localized = languages.firstNotNullOfOrNull {
                            (value.opt(it) as? String)?.takeIf(String::isNotBlank)
                        }
                        if (localized != null) return line(localized)
                    }
                    if (label.isNotEmpty()) line("")
                    for (key in value.keys()) {
                        if (text.length >= LIMIT) break
                        append(value.opt(key), key.replace('_', ' '), child)
                    }
                }
                is JSONArray -> {
                    if (value.length() == 0) return line("—")
                    if (label.isNotEmpty()) line("(${value.length()})")
                    for (i in 0 until value.length()) {
                        if (text.length >= LIMIT) break
                        if (i > 0 && level == 0) text.append('\n')
                        append(value.opt(i), "#${i + 1}", child)
                    }
                }
                else -> line(if (value == null || value == JSONObject.NULL) "—" else value.toString().ifBlank { "—" })
            }
        }
        append(root, "", 0)
        return if (text.length >= LIMIT) text.take(LIMIT - 1).toString() + "…" else text.toString().trimEnd()
    }
}
