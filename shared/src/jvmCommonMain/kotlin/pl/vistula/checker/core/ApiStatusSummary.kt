package pl.vistula.checker.core

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.UsosClient

/**
 * Pure-JVM presentation model summarizing sync health and on-demand service freshness,
 * partial sub-endpoint failures, missing optional scopes, and server cooldowns.
 */
data class ApiStatusSummary(
    val level: Level,
    val fetchedAt: Long,
    val attemptAt: Long,
    val retryAt: Long,
    val hasData: Boolean,
    val errorKind: String,
    val httpStatus: Int,
    val authorizationError: Boolean,
    val missingScopes: List<String>,
    val partialFailedCount: Int,
    val loadedSources: Int,
    val totalSources: Int
) {
    enum class Level {
        IDLE,
        FRESH,
        PARTIAL,
        CACHED_ERROR,
        COOLDOWN,
        AUTH_EXPIRED,
        SCOPE_MISSING,
        ERROR
    }

    companion object {
        @JvmStatic
        @JvmOverloads
        fun fromSyncState(state: JSONObject?, nowMillis: Long = System.currentTimeMillis()): ApiStatusSummary {
            if (state == null) {
                return ApiStatusSummary(Level.IDLE, 0L, 0L, 0L, false, "", 0, false, emptyList(), 0, 0, 0)
            }
            val fetchedAt = state.optLong("successAt", 0L)
            val attemptAt = state.optLong("attemptAt", 0L)
            val retryAt = state.optLong("retryAt", 0L)
            val hasData = state.optJSONObject("snapshot") != null
            val error = state.optString("error")
            val errorKind = state.optString("errorKind")
            val httpStatus = state.optInt("httpStatus", 0)
            val authError = state.optBoolean("authorizationError", false)
            val level = when {
                authError -> Level.AUTH_EXPIRED
                retryAt > nowMillis -> Level.COOLDOWN
                error.isNotEmpty() && hasData -> Level.CACHED_ERROR
                error.isNotEmpty() -> Level.ERROR
                hasData || fetchedAt > 0L -> Level.FRESH
                else -> Level.IDLE
            }
            return ApiStatusSummary(
                level = level,
                fetchedAt = fetchedAt,
                attemptAt = attemptAt,
                retryAt = retryAt,
                hasData = hasData,
                errorKind = errorKind,
                httpStatus = httpStatus,
                authorizationError = authError,
                missingScopes = emptyList(),
                partialFailedCount = 0,
                loadedSources = 0,
                totalSources = 0
            )
        }

        @JvmStatic
        @JvmOverloads
        fun fromServiceEntry(
            entry: JSONObject?,
            grantedScopes: String = "",
            requiredScope: String? = null,
            nowMillis: Long = System.currentTimeMillis()
        ): ApiStatusSummary {
            val scopeRequired = requiredScope?.trim().orEmpty()
            val scopeMissingExplicit = scopeRequired.isNotEmpty() &&
                grantedScopes.isNotEmpty() &&
                !StudentServices.hasScope(grantedScopes, scopeRequired)
            if (entry == null) {
                return ApiStatusSummary(
                    level = if (scopeMissingExplicit) Level.SCOPE_MISSING else Level.IDLE,
                    fetchedAt = 0L,
                    attemptAt = 0L,
                    retryAt = 0L,
                    hasData = false,
                    errorKind = "",
                    httpStatus = 0,
                    authorizationError = false,
                    missingScopes = if (scopeMissingExplicit) listOf(scopeRequired) else emptyList(),
                    partialFailedCount = 0,
                    loadedSources = 0,
                    totalSources = 0
                )
            }
            val fetchedAt = entry.optLong("fetchedAt", 0L)
            val attemptAt = entry.optLong("attemptAt", 0L)
            val retryAt = entry.optLong("retryAt", 0L)
            val hasData = entry.has("data") && !entry.isNull("data")
            val error = entry.optString("error")
            val errorKind = entry.optString("errorKind")
            val httpStatus = entry.optInt("httpStatus", 0)
            val authError = entry.optBoolean("authorizationError", false)
            val meta = entry.optJSONObject("data")?.optJSONObject("_meta")
            val missingScopes = LinkedHashSet<String>()
            if (scopeMissingExplicit) missingScopes.add(scopeRequired)
            val metaScopes = meta?.optJSONArray("missingScopes") ?: JSONArray()
            for (i in 0 until metaScopes.length()) {
                val s = metaScopes.optString(i).trim()
                if (s.isNotEmpty()) missingScopes.add(s)
            }
            val partialFailedCount = meta?.optJSONArray("partialErrors")?.length() ?: 0
            val loadedSources = meta?.optInt("loadedSources", 0) ?: 0
            val totalSources = meta?.optInt("totalSources", 0) ?: 0
            val level = when {
                authError -> Level.AUTH_EXPIRED
                retryAt > nowMillis -> Level.COOLDOWN
                error.isNotEmpty() && hasData -> Level.CACHED_ERROR
                error.isNotEmpty() -> Level.ERROR
                scopeMissingExplicit -> Level.SCOPE_MISSING
                partialFailedCount > 0 || missingScopes.isNotEmpty() -> Level.PARTIAL
                hasData || fetchedAt > 0L -> Level.FRESH
                else -> Level.IDLE
            }
            return ApiStatusSummary(
                level = level,
                fetchedAt = fetchedAt,
                attemptAt = attemptAt,
                retryAt = retryAt,
                hasData = hasData,
                errorKind = errorKind,
                httpStatus = httpStatus,
                authorizationError = authError,
                missingScopes = missingScopes.toList(),
                partialFailedCount = partialFailedCount,
                loadedSources = loadedSources,
                totalSources = totalSources
            )
        }

        @JvmStatic
        fun formatByteSize(bytes: Int): String {
            val safe = bytes.coerceAtLeast(0)
            return when {
                safe < 1024 -> "$safe B"
                safe < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", safe / 1024.0)
                else -> String.format(Locale.ROOT, "%.1f MB", safe / (1024.0 * 1024.0))
            }
        }

        @JvmStatic
        @JvmOverloads
        fun formatCompactTime(millis: Long, nowMillis: Long = System.currentTimeMillis(), locale: Locale = Locale.getDefault()): String {
            if (millis <= 0L) return "—"
            val zone = UsosClient.ZONE
            val target = Instant.ofEpochMilli(millis).atZone(zone)
            val current = Instant.ofEpochMilli(nowMillis).atZone(zone)
            val pattern = when {
                target.toLocalDate() == current.toLocalDate() -> "HH:mm"
                target.year == current.year -> "dd.MM, HH:mm"
                else -> "dd.MM.yyyy, HH:mm"
            }
            return target.format(DateTimeFormatter.ofPattern(pattern, locale))
        }
    }
}
