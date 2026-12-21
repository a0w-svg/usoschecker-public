package pl.vistula.checker.ui

import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.json.JSONObject
import pl.vistula.checker.MainActivity
import pl.vistula.checker.MobileCardActions
import pl.vistula.checker.R
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.StudentServices

class StudentCardsController private constructor() {
    companion object {
        @JvmStatic
        @Throws(Exception::class)
        fun render(activity: MainActivity, content: LinearLayout, state: JSONObject, services: JSONObject) {
            ToolScreenUi.header(activity, content, R.string.cards_title) { menu ->
                ToolScreenUi.action(menu, R.string.cards_refresh) { activity.refreshStudentServices("cards") }
            }
            val mobile = entry(services, "mcard")
            val physical = entry(services, "physicalCards")
            val allowed = activity.isDemo() || (activity.connected() &&
                StudentServices.hasScope(state.optString("scopes"), "cards") &&
                !state.optBoolean("authorizationError") && state.optLong("retryAt") <= System.currentTimeMillis())
            val refresh = if (allowed) Runnable { activity.refreshStudentServices("cards") } else null
            renderAccess(activity, content, state, "cards")
            val today = LocalDate.now(UsosClient.ZONE)
            val box = UiHelper.card(activity, content, Surface.ACCENT)
            heading(activity, box, R.string.cards_mobile_title, R.drawable.ic_mobile_id)
            val data = mobile.optJSONObject("data")
            if (data == null) {
                UiHelper.note(activity, box, activity.getString(R.string.cards_mobile_empty), Tone.MUTED)
                if (refresh != null && mobile.optString("error").isEmpty()) {
                    box.addView(UiHelper.button(activity, activity.getString(R.string.cards_refresh), refresh, true))
                }
            } else {
                renderMobile(activity, box, data, today, allowed && mobile.optString("error").isEmpty())
            }
            status(activity, content, mobile, onRetry = refresh)

            val rows = physical.optJSONArray("data")
            val cards = (0 until (rows?.length() ?: 0)).mapNotNull { index ->
                rows?.optJSONObject(index)?.let { StudentServices.Card(it) }
            }.filter { it.type.isNotBlank() || it.studentNumber.isNotBlank() || it.issued.isNotBlank() || it.expires.isNotBlank() }
                .sortedBy { it.expired(today) }
            val physicalBox = UiHelper.card(activity, content)
            heading(activity, physicalBox, R.string.cards_physical_title, R.drawable.ic_physical_id)
            if (cards.isEmpty()) {
                val message = if (rows == null) R.string.services_load_hint else R.string.cards_physical_empty
                UiHelper.note(activity, physicalBox, activity.getString(message), Tone.MUTED)
            }
            cards.forEachIndexed { index, card ->
                if (index > 0) UiHelper.trayDivider(activity, physicalBox)
                val type = when (card.type.lowercase()) {
                    "student" -> activity.getString(R.string.card_student_type)
                    "phd" -> activity.getString(R.string.card_doctoral_type)
                    "staff" -> activity.getString(R.string.card_staff_type)
                    else -> card.type
                }
                line(activity, physicalBox, R.string.cards_type, type)
                if (card.studentNumber.isNotBlank()) {
                    UiHelper.add(activity, physicalBox, activity.getString(R.string.cards_student_number, card.studentNumber), 17, Tone.INK, true)
                }
                line(activity, physicalBox, R.string.cards_issue_date, date(activity, card.issued))
                expiry(activity, physicalBox, card, today)
            }
            if (physical.optLong("fetchedAt") / 60000 != mobile.optLong("fetchedAt") / 60000 ||
                physical.optString("error").isNotEmpty() || mobile.optString("error").isNotEmpty()) {
                status(activity, content, physical, onRetry = refresh)
            }
            val help = UiHelper.disclosure(activity, content, "cards.guide", R.string.cards_activation_title)
            UiHelper.note(activity, help, activity.getString(R.string.cards_usage_guide), Tone.MUTED)
        }

        private fun heading(activity: MainActivity, box: LinearLayout, title: Int, icon: Int) {
            val label = UiHelper.inflate(activity, R.layout.view_text_block, box) as TextView
            label.setTextAppearance(R.style.Vistula_Text_Heading18)
            label.setText(title)
            label.isAccessibilityHeading = true
            label.gravity = android.view.Gravity.CENTER_VERTICAL
            label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            label.compoundDrawablePadding = UiHelper.dp(activity, 10)
            box.addView(label)
        }

        private fun date(activity: MainActivity, raw: String): String =
            StudentServices.date(raw)?.format(DateTimeFormatter.ofPattern("d MMM yyyy", Language.currentLocale(activity))).orEmpty()

        private fun expiry(activity: MainActivity, box: LinearLayout, card: StudentServices.Card, today: LocalDate) {
            val until = date(activity, card.expires)
            if (until.isEmpty()) return
            val tone = when {
                card.expired(today) -> Tone.ERROR
                card.expiresSoon(today) -> Tone.WARNING
                else -> Tone.INK
            }
            val label = when (tone) {
                Tone.ERROR -> R.string.card_expired_on
                Tone.WARNING -> R.string.card_expires_soon
                else -> R.string.cards_expiration
            }
            UiHelper.add(activity, box, activity.getString(label, until), 16, tone, true)
        }

        private fun renderMobile(activity: MainActivity, box: LinearLayout, data: JSONObject, today: LocalDate, allowed: Boolean) {
            val latest = data.optJSONObject("latest_order")
            val card = StudentServices.Card(latest)
            val status = StudentServices.text(latest, "status").trim()
            val revoked = status.startsWith("revoked")
            val language = Language.currentLocale(activity).language
            val orderReason = StudentServices.localized(data.opt("why_cannot_order"), language).trim()
            val revokeReason = StudentServices.localized(data.opt("why_cannot_revoke"), language).trim()
            val canOrder = allowed && data.optBoolean("orderEligibilityKnown") && orderReason.isEmpty()
            val canRevoke = allowed && card.id.isNotBlank() && status.isNotEmpty() && !revoked &&
                data.optBoolean("revokeEligibilityKnown") && revokeReason.isEmpty()
            val expired = !revoked && status != "error" && card.expired(today)
            val title = when {
                latest == null -> activity.getString(R.string.cards_no_order)
                expired -> activity.getString(R.string.card_expired_on, date(activity, card.expires))
                else -> mobileStatus(activity, status)
            }
            UiHelper.add(activity, box, title, 23, if (status == "error" || revoked || expired) Tone.ERROR else Tone.INK, true)
            if (!expired && !revoked && status != "error") expiry(activity, box, card, today)
            if (allowed && card.id.isNotBlank() && MobileCardActions.ready(status) && !card.expired(today)) {
                box.addView(UiHelper.button(activity, activity.getString(R.string.cards_activation),
                    { activity.showMobileActivation(card.id) }, true))
            }
            if (canOrder) {
                line(activity, box, R.string.cards_expected_expiration, date(activity, StudentServices.text(data, "expected_expiration_date")))
                box.addView(UiHelper.button(activity, activity.getString(R.string.cards_order),
                    { activity.mobileCardAction(true, "") }, true))
            }
            if (latest == null && orderReason.isNotEmpty()) UiHelper.note(activity, box, orderReason, Tone.MUTED)
            if (latest != null) {
                val details = UiHelper.disclosure(activity, box, "cards.manage", R.string.cards_manage)
                line(activity, details, R.string.cards_order_date, date(activity, StudentServices.text(latest, "order_date")))
                if (orderReason.isNotEmpty()) UiHelper.note(activity, details, orderReason, Tone.MUTED)
                if (revokeReason.isNotEmpty() && revokeReason != orderReason) UiHelper.note(activity, details, revokeReason, Tone.MUTED)
                if (canRevoke) {
                    details.addView(UiHelper.button(activity, activity.getString(R.string.cards_revoke),
                        { activity.mobileCardAction(false, card.id) }, false))
                }
            }
        }

        @JvmStatic
        fun entry(services: JSONObject, key: String): JSONObject {
            return services.optJSONObject(key) ?: JSONObject()
        }

        @JvmStatic
        @JvmOverloads
        fun status(
            activity: MainActivity,
            content: LinearLayout,
            entry: JSONObject,
            requiredScope: String? = null,
            onRetry: Runnable? = null
        ) {
            ApiStatusUi.renderServiceStatus(activity, content, entry, requiredScope, onRetry)
        }

        @JvmStatic
        fun renderAccess(activity: MainActivity, content: LinearLayout, state: JSONObject, scope: String) {
            if (activity.isDemo()) return
            if (!activity.connected() || !StudentServices.hasScope(state.optString("scopes"), scope)) {
                val box = UiHelper.section(activity, content)
                UiHelper.add(activity, box, activity.getString(R.string.services_scope_required, scope), 14, Tone.INK, false)
                box.addView(UiHelper.button(activity, activity.getString(R.string.api_status_manage_scopes), { activity.openAccountSection("settings.access") }, false))
            }
        }

        @JvmStatic
        fun line(activity: MainActivity, box: LinearLayout, label: Int, value: String) {
            if (value.isNotEmpty()) {
                UiHelper.add(activity, box, activity.getString(label, value), 14, Tone.MUTED, false)
            }
        }

        private fun mobileStatus(activity: MainActivity, status: String): String {
            val resource = when (status) {
                "pending" -> R.string.mcard_pending
                "in_progress" -> R.string.mcard_in_progress
                "ready", "ready_to_receive" -> R.string.mcard_ready
                "received" -> R.string.mcard_received
                "error" -> R.string.mcard_error
                "revoked_by_me" -> R.string.mcard_revoked_by_me
                "revoked" -> R.string.mcard_revoked
                else -> return if (status.isEmpty()) {
                    activity.getString(R.string.mcard_status_missing)
                } else {
                    activity.getString(R.string.mcard_unknown, status)
                }
            }
            return activity.getString(resource)
        }
    }
}

