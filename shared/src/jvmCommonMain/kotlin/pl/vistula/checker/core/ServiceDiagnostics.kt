package pl.vistula.checker.core

import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.vistula.checker.UsosClient

/**
 * Tracks partial endpoint failures and ungranted optional scopes during multi-endpoint
 * service refreshes so transient network/auth failures preserve cached data instead of
 * silently wiping it to empty lists, while partial non-fatal refusals remain inspectable.
 *
 * Diagnostics never include raw server bodies, URLs, or exception messages.
 */
class ServiceDiagnostics {
    private val missingScopes = LinkedHashSet<String>()
    private val partialErrors = ArrayList<JSONObject>()
    private var attemptedCount = 0
    private var succeededCount = 0
    private var firstFailure: Exception? = null

    fun recordMissingScope(scope: String) {
        val clean = scope.trim()
        if (clean.isNotEmpty()) missingScopes.add(clean)
    }

    /** Records a primary endpoint that already succeeded outside [guard]. */
    fun recordSuccess() {
        attemptedCount++
        succeededCount++
    }

    fun <T> guard(source: String, fallback: T, block: () -> T): T {
        attemptedCount++
        return try {
            val value = block()
            succeededCount++
            value
        } catch (e: UsosClient.ApiException) {
            if (e.authorization || e.retryable || e.status == 401) throw e
            if (firstFailure == null) firstFailure = e
            partialErrors.add(
                JSONObject()
                    .put("source", source)
                    .put("kind", "http")
                    .put("status", e.status)
            )
            fallback
        } catch (e: JSONException) {
            if (firstFailure == null) firstFailure = e
            partialErrors.add(
                JSONObject()
                    .put("source", source)
                    .put("kind", "format")
                    .put("status", 0)
            )
            fallback
        } catch (e: IOException) {
            throw e
        }
    }

    /**
     * Throws the first non-fatal failure when every attempted source failed, or attaches
     * sanitized `_meta` diagnostics to [result] when scopes or sub-endpoints were skipped.
     */
    fun attachTo(result: JSONObject): JSONObject {
        if (attemptedCount > 0 && succeededCount == 0 && firstFailure != null) {
            throw firstFailure!!
        }
        if (missingScopes.isNotEmpty() || partialErrors.isNotEmpty()) {
            result.put(
                "_meta",
                JSONObject()
                    .put("missingScopes", JSONArray(missingScopes))
                    .put("partialErrors", JSONArray(partialErrors))
                    .put("loadedSources", succeededCount)
                    .put("totalSources", attemptedCount)
            )
        }
        return result
    }
}
