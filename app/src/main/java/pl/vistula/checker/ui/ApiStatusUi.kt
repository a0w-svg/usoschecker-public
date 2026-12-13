package pl.vistula.checker.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import org.json.JSONObject
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.core.ApiStatusSummary

/**
 * Renders structured USOS API sync health, cached fallback indicators, cooldown windows,
 * partial sub-source warnings, and missing OAuth scope prompts on Android screens.
 */
object ApiStatusUi {

    @JvmStatic
    @JvmOverloads
    fun renderServiceStatus(
        activity: MainActivity,
        parent: LinearLayout,
        entry: JSONObject,
        requiredScope: String? = null,
        onRetry: Runnable? = null
    ) {
        val grantedScopes = activity.serviceAccountState().optString("scopes")
        val summary = ApiStatusSummary.fromServiceEntry(entry, grantedScopes, requiredScope)
        when (summary.level) {
            ApiStatusSummary.Level.IDLE -> return
            ApiStatusSummary.Level.FRESH -> {
                if (summary.fetchedAt > 0L) {
                    UiHelper.note(
                        activity,
                        parent,
                        activity.getString(R.string.services_last_fetch, UiHelper.timestamp(summary.fetchedAt)),
                        Tone.MUTED
                    )
                }
            }
            ApiStatusSummary.Level.PARTIAL -> {
                val parts = mutableListOf<String>()
                if (summary.partialFailedCount > 0) {
                    parts += activity.getString(R.string.api_status_partial_sources, "${summary.loadedSources}/${summary.totalSources}")
                }
                if (summary.missingScopes.isNotEmpty()) {
                    parts += activity.getString(R.string.api_status_optional_scopes, summary.missingScopes.joinToString(", "))
                }
                val title = if (summary.fetchedAt > 0L) {
                    activity.getString(R.string.services_last_fetch, UiHelper.timestamp(summary.fetchedAt))
                } else {
                    activity.getString(R.string.api_status_badge_partial)
                }
                val actionLabel: String?
                val action: Runnable?
                if (summary.missingScopes.isNotEmpty()) {
                    actionLabel = activity.getString(R.string.api_status_manage_scopes)
                    action = Runnable { activity.navigate(Tabs.ACCOUNT) }
                } else if (onRetry != null) {
                    actionLabel = activity.getString(R.string.btn_refresh)
                    action = onRetry
                } else {
                    actionLabel = null
                    action = null
                }
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = title,
                    badgeText = activity.getString(R.string.api_status_badge_partial),
                    isError = false,
                    message = parts.joinToString("\n"),
                    detail = "",
                    actionLabel = actionLabel,
                    action = action
                )
            }
            ApiStatusSummary.Level.CACHED_ERROR -> {
                val errorText = activity.getString(R.string.services_refresh_error, ApiErrorUi.cached(activity, entry))
                val detail = buildString {
                    append(activity.getString(R.string.services_cached_note))
                    if (summary.fetchedAt > 0L) {
                        append(" · ")
                        append(activity.getString(R.string.services_last_fetch, UiHelper.timestamp(summary.fetchedAt)))
                    }
                }
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = activity.getString(R.string.services_cached_note),
                    badgeText = activity.getString(R.string.api_status_cached_badge),
                    isError = false,
                    message = errorText,
                    detail = detail,
                    actionLabel = if (onRetry != null) activity.getString(R.string.btn_refresh) else null,
                    action = onRetry
                )
            }
            ApiStatusSummary.Level.COOLDOWN -> {
                val title = activity.getString(R.string.services_retry_at, UiHelper.timestamp(summary.retryAt))
                val message = if (entry.optString("error").isNotEmpty()) ApiErrorUi.cached(activity, entry) else ""
                val detail = if (summary.hasData) activity.getString(R.string.services_cached_note) else ""
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = title,
                    badgeText = activity.getString(R.string.api_status_badge_cooldown),
                    isError = false,
                    message = message,
                    detail = detail,
                    actionLabel = null,
                    action = null
                )
            }
            ApiStatusSummary.Level.AUTH_EXPIRED -> {
                val message = activity.getString(R.string.services_refresh_error, ApiErrorUi.cached(activity, entry))
                val detail = if (summary.hasData) activity.getString(R.string.services_cached_note) else ""
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = activity.getString(R.string.api_status_badge_auth),
                    badgeText = activity.getString(R.string.api_status_badge_auth),
                    isError = true,
                    message = message,
                    detail = detail,
                    actionLabel = activity.getString(R.string.btn_connect),
                    action = Runnable { activity.navigate(Tabs.ACCOUNT) }
                )
            }
            ApiStatusSummary.Level.SCOPE_MISSING -> {
                val title = activity.getString(R.string.api_missing_scopes, summary.missingScopes.joinToString(", "))
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = title,
                    badgeText = activity.getString(R.string.api_status_badge_scope),
                    isError = false,
                    message = "",
                    detail = "",
                    actionLabel = activity.getString(R.string.api_status_manage_scopes),
                    action = Runnable { activity.navigate(Tabs.ACCOUNT) }
                )
            }
            ApiStatusSummary.Level.ERROR -> {
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = activity.getString(R.string.services_refresh_error, ApiErrorUi.cached(activity, entry)),
                    badgeText = activity.getString(R.string.api_status_badge_error),
                    isError = true,
                    message = "",
                    detail = "",
                    actionLabel = if (onRetry != null) activity.getString(R.string.btn_refresh) else null,
                    action = onRetry
                )
            }
        }
    }

    @JvmStatic
    fun renderSyncHealth(
        activity: MainActivity,
        parent: LinearLayout,
        state: JSONObject,
        demo: Boolean,
        onRetry: Runnable
    ) {
        if (demo) return
        val summary = ApiStatusSummary.fromSyncState(state)
        when (summary.level) {
            ApiStatusSummary.Level.IDLE, ApiStatusSummary.Level.FRESH, ApiStatusSummary.Level.PARTIAL, ApiStatusSummary.Level.SCOPE_MISSING -> return
            ApiStatusSummary.Level.AUTH_EXPIRED -> {
                val message = ApiErrorUi.cached(activity, state)
                val detail = if (summary.hasData && summary.fetchedAt > 0L) {
                    activity.getString(R.string.api_status_sync_cached, ApiStatusSummary.formatCompactTime(summary.fetchedAt))
                } else {
                    ""
                }
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = activity.getString(R.string.api_status_badge_auth),
                    badgeText = activity.getString(R.string.api_status_badge_auth),
                    isError = true,
                    message = message,
                    detail = detail,
                    actionLabel = activity.getString(R.string.btn_connect),
                    action = Runnable { activity.navigate(Tabs.ACCOUNT) }
                )
            }
            ApiStatusSummary.Level.COOLDOWN -> {
                val title = if (summary.hasData && summary.fetchedAt > 0L) {
                    activity.getString(R.string.api_status_sync_cached, ApiStatusSummary.formatCompactTime(summary.fetchedAt))
                } else {
                    ApiErrorUi.cached(activity, state)
                }
                val message = activity.getString(R.string.services_retry_at, UiHelper.timestamp(summary.retryAt))
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = title,
                    badgeText = activity.getString(R.string.api_status_badge_cooldown),
                    isError = false,
                    message = message,
                    detail = "",
                    actionLabel = null,
                    action = null
                )
            }
            ApiStatusSummary.Level.CACHED_ERROR -> {
                val title = if (summary.fetchedAt > 0L) {
                    activity.getString(R.string.api_status_sync_cached, ApiStatusSummary.formatCompactTime(summary.fetchedAt))
                } else {
                    activity.getString(R.string.services_cached_note)
                }
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = title,
                    badgeText = activity.getString(R.string.api_status_cached_badge),
                    isError = false,
                    message = ApiErrorUi.cached(activity, state),
                    detail = "",
                    actionLabel = activity.getString(R.string.btn_refresh),
                    action = onRetry
                )
            }
            ApiStatusSummary.Level.ERROR -> {
                addStatusCard(
                    activity = activity,
                    parent = parent,
                    title = activity.getString(R.string.api_status_sync_offline_error, ApiErrorUi.cached(activity, state)),
                    badgeText = activity.getString(R.string.api_status_badge_error),
                    isError = true,
                    message = "",
                    detail = "",
                    actionLabel = activity.getString(R.string.btn_refresh),
                    action = onRetry
                )
            }
        }
    }

    private fun addStatusCard(
        activity: MainActivity,
        parent: LinearLayout,
        title: String,
        badgeText: String,
        isError: Boolean,
        message: String,
        detail: String,
        actionLabel: String?,
        action: Runnable?
    ) {
        val card = LayoutInflater.from(activity).inflate(R.layout.view_api_status, parent, false)
        val titleView = card.findViewById<TextView>(R.id.api_status_title)
        val badgeView = card.findViewById<TextView>(R.id.api_status_badge)
        val messageView = card.findViewById<TextView>(R.id.api_status_message)
        val detailView = card.findViewById<TextView>(R.id.api_status_detail)
        val actionView = card.findViewById<MaterialButton>(R.id.api_status_action)

        titleView.text = title
        badgeView.text = badgeText

        val accentColor = ContextCompat.getColor(activity, if (isError) R.color.app_error else R.color.app_accent)
        val badgeBgColor = if (isError) {
            Color.argb(28, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        } else {
            ContextCompat.getColor(activity, R.color.app_secondary_container)
        }
        badgeView.backgroundTintList = ColorStateList.valueOf(badgeBgColor)
        badgeView.setTextColor(accentColor)

        if (message.isNotEmpty()) {
            messageView.text = message
            messageView.visibility = View.VISIBLE
            if (isError) {
                messageView.setTextColor(accentColor)
            }
        }
        if (detail.isNotEmpty()) {
            detailView.text = detail
            detailView.visibility = View.VISIBLE
        }
        if (!actionLabel.isNullOrEmpty() && action != null) {
            actionView.text = actionLabel
            actionView.visibility = View.VISIBLE
            actionView.setOnClickListener { action.run() }
        }
        parent.addView(card)
    }
}
