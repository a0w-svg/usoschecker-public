package pl.vistula.checker.ui

import androidx.core.content.edit
import androidx.core.view.isGone
import androidx.core.view.isVisible
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.LayoutInflater
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import java.time.LocalDate
import org.json.JSONException
import org.json.JSONObject
import pl.vistula.checker.BuildConfig
import pl.vistula.checker.ClassReminderReceiver
import pl.vistula.checker.MainActivity
import pl.vistula.checker.DeadlineReminders
import pl.vistula.checker.DeadlineWorker
import pl.vistula.checker.NotificationHelper
import pl.vistula.checker.R
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.AcademicTerm
import pl.vistula.checker.core.FeatureAccess
import pl.vistula.checker.core.OAuth
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.core.StudentServices
import pl.vistula.checker.widget.QuickStatusWidget
import pl.vistula.checker.widget.TodayScheduleWidget

/**
 * Controller for rendering the Account, Profile, OAuth, and Sync settings screen.
 */
class AccountScreenController private constructor() {

    interface AccountListener {
        fun onBeginOAuth(key: String, secret: String, scopes: String)
        fun onBeginExternalHostOAuth(proxyUrl: String, proxyToken: String, scopes: String) = Unit
        fun onConfirmPin(pin: String)
        fun onToggleEnabled(enabled: Boolean)
        fun onUpdateInterval(interval: Long)
        fun onDisconnect()
        /** Starts a new browser login with the saved app key after the session expired. */
        fun onReconnect(key: String, secret: String, scopes: String) = onBeginOAuth(key, secret, scopes)
        /** Starts a new browser login via the saved external key host after the session expired. */
        fun onReconnectExternalHost(proxyUrl: String, proxyToken: String, scopes: String) =
            onBeginExternalHostOAuth(proxyUrl, proxyToken, scopes)
        fun onStartDemo()
        fun onEndDemo()
        fun onRequestNotifications()
    }

    companion object {
        @JvmStatic
        fun render(
            activity: MainActivity,
            content: LinearLayout,
            d: JSONObject?,
            state: JSONObject,
            demo: Boolean,
            detectedPin: String?,
            listener: AccountListener
        ) {
            ToolScreenUi.header(activity, content, R.string.nav_account, null)
            val pages = SettingsPages(activity, content)
            val connected = !demo && state.optString("token").isNotEmpty()
            if (!demo && !(connected && state.optBoolean("authorizationError"))) {
                val status = if (connected) R.string.settings_connected else R.string.settings_disconnected
                UiHelper.note(activity, content, activity.getString(status), Tone.MUTED)
            }
            val accountState = if (demo) activity.serviceAccountState() else state
            val campus = pages.page("settings.campus", R.string.campus_affiliation_title)
            CampusSettingsController.render(activity, campus, accountState)
            val appearance = pages.page("settings.appearance", R.string.settings_personalization)
            appearance.addView(
                UiHelper.actionRow(
                    activity,
                    activity.getString(R.string.appearance_title),
                    { Appearance.choose(activity) })
            )
            appearance.addView(
                UiHelper.actionRow(
                    activity,
                    activity.getString(R.string.language_title),
                    { Language.choose(activity) })
            )

            var profileBody: LinearLayout? = null
            if (connected || demo) {
                val raw = d?.optJSONObject("snapshot")
                var snapshot: Snapshot? = null
                if (raw != null) {
                    try {
                        snapshot = Snapshot.from(raw)
                    } catch (e: Exception) {
                        pl.vistula.checker.Diagnostics.swallowed("AccountScreenController", e)
                    }
                }

                val profile = pages.page("settings.profile", R.string.settings_profile)
                profileBody = profile
                val userName = if (demo) "Jan Kowalski" else state.optString("user", "Student USOS")
                val studentNr = if (demo) "34589" else state.optString("studentNumber", "")
                val email = if (demo) "j.kowalski@vistula.edu.pl" else state.optString("email", "")
                val program = if (demo) activity.getString(R.string.account_demo_program) else state.optString("program", state.optString("programme", ""))
                val stage = if (demo) activity.getString(R.string.account_demo_stage) else state.optString("stage", "")
                val admission = if (demo) "2024-10-01" else state.optString("admissionDate", "")

                val head = LayoutInflater.from(activity).inflate(R.layout.view_account_header, content, false)
                head.findViewById<TextView>(R.id.account_header_avatar).text = UiHelper.initials(userName)
                head.findViewById<TextView>(R.id.account_header_name).text = userName
                head.findViewById<TextView>(R.id.account_header_detail).apply {
                    val detail = listOf(
                        activity.getString(if (pl.vistula.checker.core.AccountRole.lecturer(accountState)) R.string.lecturer_title else R.string.student_card_badge),
                        if (studentNr.isEmpty()) "" else activity.getString(R.string.cards_student_number, studentNr)
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                    text = detail
                }
                head.contentDescription = userName
                content.addView(head)
                bindProfile(activity, profile, accountState, snapshot, demo, userName, studentNr, email, program, stage, admission)
            }

            profileBody?.let { profile ->
                renderAcademicTerm(activity, UiHelper.disclosure(activity, profile, "profile.term", R.string.academic_calendar_title), d)
            }

            if (connected) {
                if (state.optBoolean("authorizationError")) {
                    UiHelper.note(activity, content, activity.getString(R.string.account_session_expired), Tone.ERROR)
                    val savedKey = state.optString("key")
                    val savedSecret = state.optString("secret")
                    val savedProxyUrl = state.optString("proxyUrl").trim()
                    val savedProxyToken = state.optString("proxyToken").trim()
                    if (savedKey.isNotEmpty() && savedSecret.isNotEmpty()) {
                        content.addView(
                            UiHelper.button(activity, activity.getString(R.string.btn_reconnect), {
                                listener.onReconnect(savedKey, savedSecret, state.optString("scopes"))
                            }, true)
                        )
                    } else if (savedProxyUrl.isNotEmpty()) {
                        content.addView(
                            UiHelper.button(activity, activity.getString(R.string.btn_reconnect), {
                                listener.onReconnectExternalHost(savedProxyUrl, savedProxyToken, state.optString("scopes"))
                            }, true)
                        )
                    }
                }
                val box = pages.page("settings.sync", R.string.sync_settings_title)
                val activeProxyHost = pl.vistula.checker.ExternalKeyHost.hostLabel(state.optString("proxyUrl"))
                if (activeProxyHost.isNotEmpty()) {
                    UiHelper.note(
                        activity,
                        box,
                        activity.getString(R.string.account_external_host_active, activeProxyHost),
                        Tone.MUTED
                    )
                }
                UiHelper.note(activity, box, activity.getString(R.string.settings_sync_hint), Tone.MUTED)
                box.addView(UiHelper.button(activity, activity.getString(R.string.btn_check_now), { activity.sync() }, true))
                UiHelper.note(
                    activity,
                    box,
                    activity.getString(R.string.monitoring_last_success) + "\n" +
                        UiHelper.timestamp(d?.optLong("successAt") ?: 0L),
                    Tone.MUTED
                )
                if (state.optString("error").isNotEmpty()) {
                    UiHelper.note(activity, box, ApiErrorUi.cached(activity, state), Tone.ERROR)
                    if (state.optLong("retryAt") > System.currentTimeMillis()) {
                        UiHelper.note(
                            activity,
                            box,
                            activity.getString(R.string.home_next_retry, UiHelper.timestamp(state.optLong("retryAt"))),
                            Tone.MUTED
                        )
                    }
                }
                val accountControls = pages.page("settings.account", R.string.settings_account_access)
                val backupPage = pages.page("settings.backup", R.string.settings_backup)
                UiHelper.note(activity, backupPage, activity.getString(R.string.settings_backup_hint), Tone.MUTED)
                backupPage.addView(
                    UiHelper.button(activity, activity.getString(R.string.backup_export_btn), { activity.startStudyBackupExport() }, false)
                )
                backupPage.addView(
                    UiHelper.button(activity, activity.getString(R.string.backup_import_btn), { activity.startStudyBackupImport() }, false)
                )
                val authorizedScopes = state.optString("scopes")
                if (pl.vistula.checker.core.AccountRole.lecturer(state)) {
                    val lecturerPage = pages.page("settings.lecturer", R.string.settings_lecturer_writes)
                    val prefs = activity.getSharedPreferences("student_tools", Context.MODE_PRIVATE)
                    val expSwitch = UiHelper.switchRow(
                        activity, lecturerPage, activity.getString(R.string.lecturer_experimental_setting),
                        prefs.getBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES, true) &&
                            prefs.getBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES_ACK, false)
                    )
                    UiHelper.note(activity, lecturerPage, activity.getString(R.string.lecturer_experimental_notice_body), Tone.MUTED)
                    expSwitch.setOnCheckedChangeListener { _, checked ->
                        if (checked && !prefs.getBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES_ACK, false)) {
                            expSwitch.isChecked = false
                            MaterialAlertDialogBuilder(activity)
                                .setTitle(R.string.lecturer_experimental_notice_title)
                                .setMessage(R.string.lecturer_experimental_notice_body)
                                .setNegativeButton(R.string.btn_cancel, null)
                                .setPositiveButton(R.string.lecturer_experimental_ack) { _, _ ->
                                    prefs.edit {
                                        putBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES_ACK, true)
                                        putBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES, true)
                                    }
                                    expSwitch.isChecked = true
                                }
                                .show()
                        } else {
                            prefs.edit { putBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES, checked) }
                        }
                    }
                }
                if (!StudentServices.hasScope(authorizedScopes, "payments")) {
                    UiHelper.note(activity, accountControls, activity.getString(R.string.account_warn_no_payments_scope), Tone.WARNING)
                }
                val toggle = UiHelper.switchRow(activity, box, activity.getString(R.string.background_check), state.optBoolean("enabled"))
                if (state.optBoolean("authorizationError")) {
                    toggle.isEnabled = false
                    UiHelper.note(activity, box, activity.getString(R.string.account_session_expired), Tone.ERROR)
                }
                toggle.setOnCheckedChangeListener { _, checked -> listener.onToggleEnabled(checked) }

                val studentPrefs = pl.vistula.checker.StudentPrefs(activity)
                val platonToggle = UiHelper.switchRow(
                    activity,
                    box,
                    activity.getString(R.string.tasks_platon_setting_sync_enabled),
                    studentPrefs.platonLinked && studentPrefs.platonSyncEnabled
                )
                platonToggle.setOnCheckedChangeListener { _, checked ->
                    if (checked && !studentPrefs.platonLinked) {
                        platonToggle.isChecked = false
                        activity.connectPlaton()
                    } else {
                        studentPrefs.platonSyncEnabled = checked
                        studentPrefs.platonAutoRefresh = checked
                    }
                }

                val frequency = LayoutInflater.from(activity).inflate(R.layout.view_sync_frequency, box, false)
                val interval = frequency.findViewById<Spinner>(R.id.sync_interval)
                val values = activity.resources.getIntArray(R.array.sync_interval_minutes).map { it.toLong() }
                interval.setSelection(values.indexOf(state.optLong("interval", 30L)).takeIf { it >= 0 } ?: 1)
                frequency.findViewById<View>(R.id.sync_interval_save).setOnClickListener {
                    listener.onUpdateInterval(values[interval.selectedItemPosition])
                }
                box.addView(frequency)
                accountControls.addView(
                    UiHelper.button(
                        activity,
                        activity.getString(R.string.btn_disconnect_account),
                        {
                            var revoke = false
                            val revokable = savedKeyPair(state)
                            val dialog = MaterialAlertDialogBuilder(activity)
                                .setTitle(activity.getString(R.string.account_disconnect_title))
                                .setNegativeButton(activity.getString(R.string.btn_cancel), null)
                                .setPositiveButton(activity.getString(R.string.account_disconnect_btn)) { _, _ ->
                                    if (revoke && revokable != null) revokeKey(activity, revokable.first, revokable.second)
                                    listener.onDisconnect()
                                }
                            if (revokable != null) {
                                dialog.setMultiChoiceItems(
                                    arrayOf(activity.getString(R.string.account_revoke_key_option)), booleanArrayOf(false)
                                ) { _, _, checked -> revoke = checked }
                            } else {
                                dialog.setMessage(activity.getString(R.string.account_disconnect_message))
                            }
                            dialog.show()
                        },
                        false
                    )
                )
            } else if (!demo) {
                val box = pages.page("settings.connection", R.string.connect_usos_title)
                renderConnection(activity, box, state, detectedPin, listener)
            }

            if (!demo) renderPermissions(activity, pages.page("settings.access", R.string.settings_access), state, listener)
            renderNotifications(activity, pages.page("settings.notifications", R.string.account_notices_heading), listener)
            renderWidgets(activity, pages.page("settings.widgets", R.string.account_widgets_heading))

            val about = pages.page("settings.about", R.string.settings_about)
            about.addView(
                UiHelper.button(
                    activity,
                    activity.getString(R.string.account_btn_open_usosapps),
                    { UiHelper.browser(activity, "https://usosapps.vistula.edu.pl/") },
                    false
                )
            )
            AppInfo.render(activity, about)
            val pendingLogin = !demo && !connected && state.optString("requestToken").isNotEmpty()
            pages.finish(if (pendingLogin) "settings.connection" else null) {
                if (demo) {
                    content.addView(UiHelper.button(activity, activity.getString(R.string.btn_simulate_changes), { activity.sync() }, false))
                    content.addView(UiHelper.button(activity, activity.getString(R.string.btn_end_demo), { listener.onEndDemo() }, true))
                } else if (!connected) {
                    content.addView(UiHelper.button(activity, activity.getString(R.string.btn_start_demo), { listener.onStartDemo() }, false))
                }
            }
        }

        /** Notification status, test button and class reminders (`view_account_notifications`). */
        private fun renderNotifications(activity: MainActivity, page: LinearLayout, listener: AccountListener) {
            val view = LayoutInflater.from(activity).inflate(R.layout.view_account_notifications, page, false)
            val allowed = NotificationManagerCompat.from(activity).areNotificationsEnabled()
            view.findViewById<TextView>(R.id.notif_status).apply {
                setText(if (allowed) R.string.account_notif_system_allowed else R.string.account_notif_system_blocked)
                if (!allowed) setTone(Tone.WARNING)
            }
            view.findViewById<View>(R.id.notif_settings).setOnClickListener { listener.onRequestNotifications() }
            view.findViewById<View>(R.id.notif_test).setOnClickListener {
                val message = if (NotificationHelper.sendTestNotification(activity)) {
                    R.string.account_toast_test_notif_sent
                } else {
                    R.string.settings_test_not_sent
                }
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }

            val prefs = activity.getSharedPreferences("student_tools", Context.MODE_PRIVATE)
            val detail = view.findViewById<View>(R.id.reminders_detail)
            val permission = view.findViewById<View>(R.id.reminders_permission)
            fun showDetail(on: Boolean) {
                detail.visibility = if (on) View.VISIBLE else View.GONE
                permission.visibility = if (on && !ClassReminderReceiver.canNotify(activity)) View.VISIBLE else View.GONE
            }
            val switch = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.reminders_switch)
            switch.isChecked = prefs.getBoolean(ClassReminderReceiver.PREF_REMINDERS_ENABLED, false)
            showDetail(switch.isChecked)

            val lead = view.findViewById<com.google.android.material.chip.ChipGroup>(R.id.reminders_lead)
            val chips = mapOf(R.id.lead_15 to 15, R.id.lead_30 to 30, R.id.lead_45 to 45)
            val saved = prefs.getInt(ClassReminderReceiver.PREF_REMINDER_MINUTES, 15)
            lead.check(chips.entries.firstOrNull { it.value == saved }?.key ?: R.id.lead_15)
            lead.setOnCheckedStateChangeListener { _, ids ->
                val minutes = ids.firstOrNull()?.let { chips[it] } ?: return@setOnCheckedStateChangeListener
                prefs.edit { putInt(ClassReminderReceiver.PREF_REMINDER_MINUTES, minutes) }
                val app = activity.applicationContext
                activity.runInBackground { ClassReminderReceiver.scheduleNext(app) }
            }
            switch.setOnCheckedChangeListener { _, checked ->
                prefs.edit { putBoolean(ClassReminderReceiver.PREF_REMINDERS_ENABLED, checked) }
                val app = activity.applicationContext
                if (checked) {
                    activity.runInBackground { ClassReminderReceiver.scheduleNext(app) }
                    if (ClassReminderReceiver.canNotify(activity)) {
                        Toast.makeText(activity, R.string.account_toast_reminders_enabled, Toast.LENGTH_SHORT).show()
                    } else {
                        listener.onRequestNotifications()
                    }
                } else {
                    activity.runInBackground { ClassReminderReceiver.cancel(app) }
                    Toast.makeText(activity, R.string.account_toast_reminders_disabled, Toast.LENGTH_SHORT).show()
                }
                showDetail(checked)
            }
            page.addView(view)
            for (kind in DeadlineReminders.Kind.entries) {
                val label = when (kind) {
                    DeadlineReminders.Kind.TASKS -> R.string.settings_task_deadlines
                    DeadlineReminders.Kind.PAYMENTS -> R.string.settings_payment_deadlines
                }
                val toggle = UiHelper.switchRow(activity, page, activity.getString(label), prefs.getBoolean(kind.key, true))
                toggle.setOnCheckedChangeListener { _, enabled ->
                    prefs.edit { putBoolean(kind.key, enabled) }
                    if (enabled && !ClassReminderReceiver.canNotify(activity)) listener.onRequestNotifications()
                    if (!enabled) NotificationManagerCompat.from(activity).cancel(kind.id)
                    DeadlineWorker.refresh(activity)
                }
            }
            UiHelper.note(activity, page, activity.getString(R.string.settings_deadline_hint), Tone.MUTED)
        }

        private fun renderWidgets(activity: MainActivity, page: LinearLayout) {
            val view = LayoutInflater.from(activity).inflate(R.layout.view_account_widgets, page, false)
            view.findViewById<View>(R.id.widgets_update).setOnClickListener {
                val app = activity.applicationContext
                activity.runInBackground {
                    TodayScheduleWidget.updateAll(app)
                    QuickStatusWidget.updateAll(app)
                }
                Toast.makeText(activity, R.string.account_toast_widgets_updated, Toast.LENGTH_SHORT).show()
            }
            page.addView(view)
        }

        /** The permissions the next sign-in asks for: the single selection kept on the Permissions page. */
        private fun desiredScopes(activity: MainActivity, state: JSONObject): String =
            activity.getSharedPreferences("permissions", Context.MODE_PRIVATE).getString("desired", null)
                ?: state.optString("scopes").ifEmpty { FeatureAccess.DEFAULT_SCOPES }

        /** The only place where permissions are chosen. Connected accounts apply a change by signing in again. */
        private fun renderPermissions(activity: MainActivity, page: LinearLayout, state: JSONObject, listener: AccountListener) {
            val prefs = activity.getSharedPreferences("permissions", Context.MODE_PRIVATE)
            val authorized = state.optString("scopes")
            val connected = state.optString("token").isNotEmpty()
            UiHelper.note(activity, page, activity.getString(R.string.settings_access_hint), Tone.MUTED)
            if (connected) UiHelper.add(activity, page, activity.getString(R.string.account_oauth_consent, authorized), 14, Tone.MUTED, false)
            val coreBox = UiHelper.section(activity, page)
            UiHelper.add(activity, coreBox, activity.getString(R.string.settings_core_access_title), 14, Tone.INK, true)
            UiHelper.note(activity, coreBox, activity.getString(R.string.settings_core_access_desc), Tone.MUTED)
            val hasProxy = state.optString("proxyUrl").isNotEmpty()
            val apply = UiHelper.button(activity, activity.getString(R.string.permissions_apply), {
                val scopes = FeatureAccess.withCoreScopes(desiredScopes(activity, state))
                if (state.optString("key").isNotEmpty() && state.optString("secret").isNotEmpty()) {
                    listener.onReconnect(state.optString("key"), state.optString("secret"), scopes)
                } else if (hasProxy) {
                    listener.onReconnectExternalHost(state.optString("proxyUrl"), state.optString("proxyToken"), scopes)
                }
            }, true)
            fun refreshApply() {
                val differs = StudentServices.normalizeScopes(FeatureAccess.withCoreScopes(desiredScopes(activity, state))) !=
                    StudentServices.normalizeScopes(authorized)
                val hasAuth = (state.optString("key").isNotEmpty() && state.optString("secret").isNotEmpty()) || hasProxy
                apply.visibility = if (connected && differs && hasAuth) View.VISIBLE else View.GONE
            }
            UiHelper.sectionLabel(activity, page, activity.getString(R.string.settings_optional_access_title))
            val rawScopes = UiHelper.disclosure(activity, page, "settings.rawScopes", R.string.settings_scope_advanced)
            val scopes = UiHelper.field(
                activity, rawScopes, activity.getString(R.string.settings_scope_advanced),
                desiredScopes(activity, state), false
            )
            val isLecturer = pl.vistula.checker.core.AccountRole.lecturer(state)
            val features = linkedMapOf<String, Int>().apply {
                put("payments", R.string.settings_payments_access)
                put("cards", R.string.settings_cards_access)
                put("documents", R.string.settings_documents_access)
                put("tests", R.string.settings_tests_access)
                put("profile", R.string.settings_profile_access)
                put("mailclient", R.string.settings_mailclient_access)
                put("events", R.string.settings_events_access)
                put("surveys", R.string.settings_surveys_access)
                put("placement_tests", R.string.settings_placement_access)
                put("slips", R.string.settings_slips_access)
                if (!connected || isLecturer || FeatureAccess.selected(authorized, "lecturer")) {
                    put("lecturer", R.string.settings_lecturer_access)
                }
                if (!connected || isLecturer || FeatureAccess.selected(authorized, "lecturer_surveys")) {
                    put("lecturer_surveys", R.string.settings_lecturer_surveys_access)
                }
            }
            val accessBody = page
            val choicesHost = LinearLayout(activity).apply {
                id = R.id.connection_choices
                orientation = LinearLayout.VERTICAL
            }
            accessBody.addView(choicesHost)
            var updatingChoices = false
            val choices = linkedMapOf<String, MaterialSwitch>()
            for ((feature, title) in features) {
                val choice = UiHelper.switchRow(activity, choicesHost, activity.getString(title), FeatureAccess.selected(scopes.text.toString(), feature))
                choices[feature] = choice
                choice.setOnCheckedChangeListener { _, enabled ->
                    if (!updatingChoices) {
                        val next = FeatureAccess.change(scopes.text.toString(), feature, enabled)
                        if (next != scopes.text.toString()) scopes.setText(next)
                    }
                }
            }
            UiHelper.watchSearch(scopes) { value ->
                prefs.edit { putString("desired", value.trim()) }
                refreshApply()
                updatingChoices = true
                for ((feature, choice) in choices) {
                    val selected = FeatureAccess.selected(value, feature)
                    if (choice.isChecked != selected) choice.isChecked = selected
                }
                updatingChoices = false
            }

            page.addView(apply)
            refreshApply()
        }

        private fun savedKeyPair(state: JSONObject): Pair<String, String>? {
            val key = state.optString("key")
            val secret = state.optString("secret")
            return if (key.isNotEmpty() && secret.isNotEmpty()) key to secret else null
        }

        /** Revokes the saved consumer key in the background; the university then emails a confirmation link. */
        private fun revokeKey(activity: MainActivity, key: String, secret: String) {
            val app = activity.applicationContext
            val textContext = Language.localizedContext(app)
            Thread {
                val message = runCatching { pl.vistula.checker.KeyRegistration.revoke(key, secret) }.fold(
                    { if (it) R.string.account_revoke_check_mail else R.string.account_revoke_unknown },
                    { R.string.account_revoke_failed }
                )
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(textContext, message, Toast.LENGTH_LONG).show()
                }
            }.start()
        }

        /** Sign-in setup (`view_account_connection`): credentials, access scopes, browser login and PIN confirmation. */
        private fun renderConnection(activity: MainActivity, box: LinearLayout, state: JSONObject, detectedPin: String?, listener: AccountListener) {
            val view = LayoutInflater.from(activity).inflate(R.layout.view_account_connection, box, false)
            val buildKey = BuildConfig.USOS_KEY.trim()
            val buildSecret = BuildConfig.USOS_SECRET.trim()
            val defaultKey = state.optString("key", buildKey).ifEmpty { buildKey }
            val defaultSecret = state.optString("secret", buildSecret).ifEmpty { buildSecret }
            val savedProxyUrl = state.optString("proxyUrl").trim()
            val savedProxyToken = state.optString("proxyToken").trim()
            val pending = state.optString("requestToken").isNotEmpty()
            val localCredentialsReady = defaultKey.isNotEmpty() && defaultSecret.isNotEmpty()
            val proxyReady = savedProxyUrl.isNotEmpty() && !localCredentialsReady
            val credentialsReady = localCredentialsReady || proxyReady

            view.findViewById<View>(R.id.connection_reopen).setOnClickListener { UiHelper.browser(activity, "https://usosapps.vistula.edu.pl/developers/") }
            view.findViewById<TextView>(R.id.connection_desc).setText(R.string.connect_usos_desc)
            view.findViewById<TextView>(R.id.connection_status).setText(
                when {
                    pending -> R.string.login_step_pin
                    credentialsReady -> R.string.login_ready
                    else -> R.string.login_setup
                }
            )
            val status = view.findViewById<View>(R.id.connection_status)
            val setup = view.findViewById<View>(R.id.connection_setup)
            val keyStep = view.findViewById<View>(R.id.connection_key_step)
            val advanced = view.findViewById<View>(R.id.connection_advanced)
            val externalPanel = view.findViewById<View>(R.id.connection_external_panel)
            setup.visibility = if (pending) View.GONE else View.VISIBLE
            // A saved or built-in key makes step 1 pointless; manual entry is always optional and starts collapsed.
            keyStep.visibility = if (credentialsReady) View.GONE else View.VISIBLE
            advanced.visibility = View.GONE
            externalPanel.visibility = if (proxyReady) View.VISIBLE else View.GONE
            status.visibility = if (pending || credentialsReady) View.VISIBLE else View.GONE
            view.findViewById<TextView>(R.id.connection_toggle).setText(if (pending) R.string.login_settings else R.string.login_manual_key)
            view.findViewById<View>(R.id.connection_toggle).setOnClickListener {
                if (setup.isGone) {
                    setup.visibility = View.VISIBLE
                } else {
                    advanced.visibility = if (advanced.isVisible) View.GONE else View.VISIBLE
                }
            }
            view.findViewById<View>(R.id.connection_external_toggle).setOnClickListener {
                externalPanel.visibility = if (externalPanel.isVisible) View.GONE else View.VISIBLE
            }
            view.findViewById<View>(R.id.connection_help).setOnClickListener { showApiKeyHelpDialog(activity) }

            val keyLayout = UiHelper.fieldLayout(activity, view.findViewById(R.id.connection_key_host), activity.getString(R.string.login_consumer_key), defaultKey, false)
            val secretLayout = UiHelper.fieldLayout(activity, view.findViewById(R.id.connection_secret_host), activity.getString(R.string.login_consumer_secret), defaultSecret, true)
            val key = keyLayout.findViewById<TextInputEditText>(R.id.field_input)
            val secret = secretLayout.findViewById<TextInputEditText>(R.id.field_input).apply {
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
            if (buildKey.isNotEmpty()) view.findViewById<View>(R.id.connection_debug).visibility = View.VISIBLE

            val externalUrlLayout = UiHelper.fieldLayout(
                activity,
                view.findViewById(R.id.connection_external_url_host),
                activity.getString(R.string.external_key_host_url_hint),
                savedProxyUrl,
                false
            )
            val externalTokenLayout = UiHelper.fieldLayout(
                activity,
                view.findViewById(R.id.connection_external_token_host),
                activity.getString(R.string.external_key_host_token_hint),
                savedProxyToken,
                true
            )
            val externalUrl = externalUrlLayout.findViewById<TextInputEditText>(R.id.field_input).apply {
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                isSingleLine = true
                isSaveEnabled = false
            }
            val externalToken = externalTokenLayout.findViewById<TextInputEditText>(R.id.field_input).apply {
                isSingleLine = true
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                transformationMethod = PasswordTransformationMethod.getInstance()
            }
            val externalStatus = view.findViewById<TextView>(R.id.connection_external_status)
            val externalTestBtn = view.findViewById<View>(R.id.connection_external_test)
            val externalLoginBtn = view.findViewById<View>(R.id.connection_external_login)
            view.findViewById<View>(R.id.connection_external_help).setOnClickListener { showExternalKeyHelpDialog(activity) }

            fun collectLoginScopes(): String {
                val clean = LinkedHashSet<String>()
                for (part in desiredScopes(activity, state).trim().split("|")) {
                    val trimmed = part.trim()
                    if (trimmed.isNotEmpty()) clean.add(trimmed)
                }
                clean.addAll(listOf("grades", "studies", "offline_access"))
                return clean.joinToString("|")
            }

            fun validatedExternalUrl(): String? {
                val raw = externalUrl.text.toString()
                return try {
                    val normalized = pl.vistula.checker.ExternalKeyHost.normalizeUrl(raw)
                    externalUrlLayout.error = null
                    normalized
                } catch (_: IllegalArgumentException) {
                    externalUrlLayout.error = activity.getString(R.string.external_key_host_invalid_url)
                    null
                }
            }

            externalTestBtn.setOnClickListener {
                val url = validatedExternalUrl() ?: return@setOnClickListener
                val token = externalToken.text.toString().trim()
                externalTestBtn.isEnabled = false
                externalStatus.visibility = View.VISIBLE
                externalStatus.setText(R.string.external_key_host_testing)
                Thread {
                    val outcome = runCatching { pl.vistula.checker.ExternalKeyHost.probe(url, token) }
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed || !view.isAttachedToWindow) return@runOnUiThread
                        externalTestBtn.isEnabled = true
                        externalStatus.visibility = View.VISIBLE
                        outcome.onSuccess { probe ->
                            externalStatus.text = when {
                                probe.ok && probe.configured -> activity.getString(R.string.external_key_host_ready)
                                probe.ok -> activity.getString(R.string.external_key_host_unconfigured)
                                probe.status == 401 -> activity.getString(R.string.external_key_host_unauthorized)
                                else -> activity.getString(R.string.external_key_host_error, probe.status)
                            }
                        }.onFailure { err ->
                            val msg = err.message ?: err.javaClass.simpleName
                            externalStatus.text = activity.getString(R.string.external_key_host_unreachable, msg)
                        }
                    }
                }.start()
            }
            externalLoginBtn.setOnClickListener {
                val url = validatedExternalUrl() ?: return@setOnClickListener
                val token = externalToken.text.toString().trim()
                listener.onBeginExternalHostOAuth(url, token, collectLoginScopes())
            }

            val emailLayout = UiHelper.fieldLayout(activity, view.findViewById(R.id.connection_email_host), activity.getString(R.string.auto_key_email_hint), state.optString("email"), false)
            val email = emailLayout.findViewById<TextInputEditText>(R.id.field_input)
            email.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            val autoKey = view.findViewById<View>(R.id.connection_auto_key)
            autoKey.setOnClickListener {
                val address = email.text.toString().trim()
                if (!android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
                    emailLayout.error = activity.getString(R.string.auto_key_bad_email)
                    return@setOnClickListener
                }
                emailLayout.error = null
                autoKey.isEnabled = false
                Toast.makeText(activity, R.string.auto_key_working, Toast.LENGTH_SHORT).show()
                Thread {
                    val result = runCatching {
                        pl.vistula.checker.KeyRegistration.register("USOS Checker", "", address)
                    }
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed || !view.isAttachedToWindow) return@runOnUiThread
                        autoKey.isEnabled = true
                        result.onSuccess { keys ->
                            key.setText(keys.key)
                            secret.setText(keys.secret)
                            keyLayout.error = null
                            secretLayout.error = null
                            view.findViewById<View>(R.id.connection_login).performClick()
                        }.onFailure { failure ->
                            val reason = (failure as? pl.vistula.checker.KeyRegistration.Rejected)?.message
                                ?: activity.getString(R.string.auto_key_unreachable)
                            Toast.makeText(activity, activity.getString(R.string.auto_key_failed, reason), Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            view.findViewById<View>(R.id.connection_paste_keys).setOnClickListener {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
                val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                val pair = KeyPaste.parse(text)
                if (pair == null) {
                    Toast.makeText(activity, R.string.paste_keys_not_found, Toast.LENGTH_LONG).show()
                } else {
                    key.setText(pair.first)
                    secret.setText(pair.second)
                    keyLayout.error = null
                    secretLayout.error = null
                    view.findViewById<View>(R.id.connection_login).performClick()
                }
            }
            view.findViewById<View>(R.id.connection_login).setOnClickListener {
                val k = key.text.toString().trim().ifEmpty { buildKey }
                val sec = secret.text.toString().trim().ifEmpty { buildSecret }
                if (k.isNotEmpty() && sec.isNotEmpty()) {
                    listener.onBeginOAuth(k, sec, collectLoginScopes())
                } else if (externalUrl.text.toString().trim().isNotEmpty()) {
                    externalPanel.visibility = View.VISIBLE
                    externalLoginBtn.performClick()
                } else {
                    advanced.visibility = View.VISIBLE
                    if (k.isEmpty()) keyLayout.error = activity.getString(R.string.login_key_required)
                    if (sec.isEmpty()) secretLayout.error = activity.getString(R.string.login_secret_required)
                }
            }
            if (pending) bindPinSection(activity, view, state, detectedPin, listener)
            box.addView(view)
        }

        private fun bindPinSection(activity: MainActivity, view: View, state: JSONObject, detectedPin: String?, listener: AccountListener) {
            view.findViewById<View>(R.id.connection_pin_section).visibility = View.VISIBLE
            val initialPin = detectedPin ?: ""
            val pinLayout = UiHelper.fieldLayout(activity, view.findViewById(R.id.connection_pin_host), activity.getString(R.string.account_pin_field_hint), initialPin, true)
            val pin = pinLayout.findViewById<TextInputEditText>(R.id.field_input)
            if (initialPin.isNotEmpty()) view.findViewById<View>(R.id.connection_pin_detected).visibility = View.VISIBLE
            val confirmPin = Runnable {
                val value = pin.text.toString().trim().replace(Regex("\\s+"), "")
                if (value.isEmpty()) pinLayout.error = activity.getString(R.string.account_toast_enter_pin) else listener.onConfirmPin(value)
            }
            pin.isSingleLine = true
            // setSingleLine replaces the password transformation on Android.
            pin.transformationMethod = PasswordTransformationMethod.getInstance()
            pin.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            pin.setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
                confirmPin.run()
                true
            }
            view.findViewById<View>(R.id.connection_paste).setOnClickListener {
                try {
                    val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
                    val text = clipboard?.primaryClip?.takeIf { clipboard.hasPrimaryClip() && it.itemCount > 0 }?.getItemAt(0)?.text
                    if (text != null) {
                        pin.setText(text.toString().trim().replace(Regex("\\s+"), ""))
                        Toast.makeText(activity, R.string.account_toast_pin_pasted, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    pl.vistula.checker.Diagnostics.swallowed("AccountScreenController", e)
                }
            }
            view.findViewById<View>(R.id.connection_confirm).setOnClickListener { confirmPin.run() }
            view.findViewById<View>(R.id.connection_return).setOnClickListener {
                UiHelper.browser(
                    activity,
                    "https://usosapps.vistula.edu.pl/services/oauth/authorize?oauth_token=" + OAuth.encode(state.optString("requestToken"))
                )
            }
        }

        /** Fills `view_account_profile`; empty values hide their line. */
        private fun bindProfile(
            activity: MainActivity, parent: LinearLayout, state: JSONObject, snapshot: Snapshot?, demo: Boolean,
            userName: String, studentNr: String, email: String, program: String, stage: String, admission: String
        ) {
            val view = LayoutInflater.from(activity).inflate(R.layout.view_account_profile, parent, false)
            fun line(id: Int, value: String) = view.findViewById<TextView>(id).apply {
                text = value
                visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
            }
            view.findViewById<TextView>(R.id.profile_avatar).text = UiHelper.initials(userName)
            view.findViewById<TextView>(R.id.profile_role).setText(
                if (pl.vistula.checker.core.AccountRole.lecturer(state)) R.string.lecturer_title else R.string.student_card_badge
            )
            view.findViewById<TextView>(R.id.profile_name).text = userName
            line(R.id.profile_student_number, if (studentNr.isEmpty()) "" else activity.getString(R.string.account_student_number_copy, activity.getString(R.string.cards_student_number, studentNr))).setOnClickListener {
                UiHelper.copyToClipboard(activity, activity.getString(R.string.cards_student_number, studentNr), studentNr)
            }
            if (email.isNotEmpty()) {
                view.findViewById<View>(R.id.profile_email_row).visibility = View.VISIBLE
                view.findViewById<TextView>(R.id.profile_email).text = activity.getString(R.string.account_email_line, email)
                view.findViewById<View>(R.id.profile_email_copy).setOnClickListener { UiHelper.copyToClipboard(activity, "Email", email) }
            }
            line(R.id.profile_program, if (program.isEmpty()) "" else activity.getString(R.string.account_program, program))
            line(R.id.profile_stage, if (stage.isEmpty()) "" else activity.getString(R.string.account_stage, stage))
            line(R.id.profile_admission, if (admission.isEmpty()) "" else activity.getString(R.string.account_admission_date, HistoryScreenController.formatFullDate(admission)))
            val thesis = snapshot?.thesis
            if (thesis != null && thesis.hasThesis()) {
                line(R.id.profile_thesis_header, activity.getString(R.string.account_thesis_header))
                line(R.id.profile_thesis_title, thesis.title)
                line(R.id.profile_thesis_status, if (thesis.status.isEmpty()) "" else activity.getString(R.string.account_thesis_status, thesis.status))
                line(R.id.profile_thesis_supervisor, if (thesis.supervisors.isEmpty()) "" else activity.getString(R.string.account_thesis_supervisor, thesis.supervisors))
                line(R.id.profile_thesis_reviewer, if (thesis.reviewers.isEmpty()) "" else activity.getString(R.string.account_thesis_reviewer, thesis.reviewers))
            } else if (snapshot?.serviceErrors?.containsKey("theses") == true) {
                line(R.id.profile_thesis_unavailable, activity.getString(R.string.account_thesis_unavailable))
            }
            parent.addView(view)
        }

        private fun renderAcademicTerm(activity: MainActivity, content: LinearLayout, data: JSONObject?) {
            val raw = data?.optJSONObject("snapshot") ?: return
            try {
                val snap = Snapshot.from(raw)
                val today = LocalDate.now(UsosClient.ZONE)
                var currentTerm: AcademicTerm? = null
                for (t in snap.terms.values) {
                    if (t.isCurrent(today)) {
                        currentTerm = t
                        break
                    }
                }
                if (currentTerm == null && snap.terms.isNotEmpty()) {
                    currentTerm = snap.terms.values.iterator().next()
                }
                if (currentTerm != null) {
                    val termBox = UiHelper.section(activity, content)
                    UiHelper.add(activity, termBox, activity.getString(R.string.academic_calendar_title), 11, Tone.INK, true)
                    UiHelper.add(activity, termBox, currentTerm.name, 17, Tone.INK, true)
                    val days = currentTerm.daysRemaining(today)
                    val termInfo = if (days >= 0) {
                        activity.getString(R.string.home_term_remaining, days, currentTerm.endDate)
                    } else {
                        activity.getString(R.string.home_term_ended, currentTerm.endDate)
                    }
                    UiHelper.add(activity, termBox, termInfo, 13, Tone.MUTED, false)
                }
            } catch (_: JSONException) {
                // Missing cached academic information must not block account settings.
            }
        }

        private fun showApiKeyHelpDialog(activity: MainActivity) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.api_key_help_title))
                .setMessage(activity.getString(R.string.api_key_help_message))
                .setPositiveButton(activity.getString(R.string.btn_register_usosapps)) { _, _ ->
                    UiHelper.browser(activity, "https://usosapps.vistula.edu.pl/developers/")
                }
                .setNegativeButton(activity.getString(R.string.btn_close), null)
                .show()
        }

        private fun showExternalKeyHelpDialog(activity: MainActivity) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.external_key_host_help_title))
                .setMessage(activity.getString(R.string.external_key_host_help_message))
                .setPositiveButton(activity.getString(R.string.btn_external_key_open_guide)) { _, _ ->
                    UiHelper.browser(activity, "https://github.com/a0w-svg/usoschecker-public/tree/main/server/cloudflare-worker")
                }
                .setNegativeButton(activity.getString(R.string.btn_close), null)
                .show()
        }
    }
}

