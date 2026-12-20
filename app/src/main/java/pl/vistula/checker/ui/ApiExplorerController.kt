package pl.vistula.checker.ui

import androidx.core.content.edit
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import android.widget.TextView
import android.view.LayoutInflater
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.nio.charset.StandardCharsets
import java.util.HashSet
import java.util.LinkedHashMap
import java.util.function.Consumer
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.ApiCatalog
import pl.vistula.checker.core.ApiReadMethods
import pl.vistula.checker.core.ApiResultText
import pl.vistula.checker.core.WebLinks

/**
 * Controller for rendering the USOS API interactive catalog and tester.
 */
class ApiExplorerController private constructor() {

    interface ApiCallback {
        fun onExecuteRequest(
            metadata: JSONObject,
            values: Map<String, String>,
            method: String,
            uploadBytes: ByteArray?,
            onSuccess: Consumer<UsosClient.Response>,
            onFailure: Consumer<String>
        )

        fun onSelectUploadFile(currentMethod: String)
        fun onSaveResponse(response: UsosClient.Response)
    }

    companion object {
        @JvmStatic
        fun renderCatalog(
            activity: MainActivity,
            content: LinearLayout,
            catalog: JSONArray,
            apiQuery: String,
            apiLimit: Int,
            readsOnly: Boolean,
            onReadsChanged: Consumer<Boolean>,
            favoritesOnly: Boolean,
            favorites: Set<String>,
            onQueryChanged: Consumer<String>,
            onLimitChanged: Consumer<Int>,
            onFavoritesChanged: Consumer<Boolean>,
            onShowMethod: Consumer<String>
        ) {
            ToolScreenUi.header(activity, content, R.string.tool_api_title) { menu ->
                ToolScreenUi.action(menu, if (favoritesOnly) R.string.api_all_methods else R.string.api_fav_filter) {
                    onFavoritesChanged.accept(!favoritesOnly)
                }
                val quick = menu.addSubMenu(R.string.api_key_services_heading)
                val methods = arrayOf(
                    "services/users/user",
                    "services/grades/terms2",
                    "services/tt/student",
                    "services/payments/user_accounts",
                    "services/payments/user_payments",
                    "services/theses/user",
                    "services/crstests/participant2",
                    "services/terms/terms",
                    "services/cards/mcard2",
                    "services/adm_documents/user_documents",
                    "services/news/search"
                )
                val labels = intArrayOf(
                    R.string.api_quick_profile,
                    R.string.api_quick_grades,
                    R.string.api_quick_schedule,
                    R.string.api_quick_accounts,
                    R.string.api_quick_payments,
                    R.string.api_quick_theses,
                    R.string.api_quick_tests,
                    R.string.api_quick_terms,
                    R.string.cards_title,
                    R.string.documents_title,
                    R.string.tool_news_title
                )
                for (i in methods.indices) {
                    val method = methods[i]
                    if (readsOnly && method !in ApiReadMethods.names) continue
                    ToolScreenUi.action(quick, labels[i]) { onShowMethod.accept(method) }
                }
                ToolScreenUi.action(menu, R.string.api_offline_note) {
                    MaterialAlertDialogBuilder(activity)
                        .setMessage(
                            activity.getString(R.string.api_subtitle_methods, catalog.length()) +
                                "\n\n" + activity.getString(R.string.api_offline_note)
                        )
                        .setPositiveButton(R.string.btn_close, null)
                        .show()
                }
            }
            val screen = LayoutInflater.from(activity).inflate(R.layout.screen_api_catalog, content, false)
            content.addView(screen)
            if (favoritesOnly) screen.findViewById<View>(R.id.api_filter_note).visibility = View.VISIBLE
            screen.findViewById<android.widget.CompoundButton>(R.id.api_reads_only).apply {
                isChecked = readsOnly
                setOnCheckedChangeListener { _, checked -> onReadsChanged.accept(checked) }
            }
            val account = activity.serviceAccountState()
            val roleMethods = if (readsOnly) ApiReadMethods.filter(catalog) else catalog
            val methods = JSONArray().apply {
                for (i in 0 until roleMethods.length()) {
                    val entry = roleMethods.optJSONObject(i) ?: continue
                    if (ApiCatalog.visibleForAccount(entry.optString("name"), account)) put(entry)
                }
            }
            val modules = ApiCatalog.modules(methods)
            screen.findViewById<TextView>(R.id.api_modules_note).text =
                activity.getString(R.string.api_modules_count, modules.size, methods.length())

            val moduleValues = ArrayList<String>()
            val moduleLabels = ArrayList<String>()
            moduleValues.add("")
            moduleLabels.add(activity.getString(R.string.api_modules_all))
            for ((key, value) in modules) {
                moduleValues.add(key)
                moduleLabels.add(activity.getString(R.string.api_module_label, ApiCatalog.label(key), key, value))
            }
            val modulePicker = screen.findViewById<Spinner>(R.id.api_module_picker)
            modulePicker.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, moduleLabels)
            modulePicker.setSelection(max(0, moduleValues.indexOf(activity.getApiModule())))
            modulePicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (modulePicker.isAttachedToWindow && moduleValues[position] != activity.getApiModule()) {
                        activity.setApiModule(moduleValues[position])
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            val searchLayout = screen.findViewById<TextInputLayout>(R.id.api_search)
            searchLayout.hint = activity.getString(R.string.api_search_hint)
            val search = searchLayout.findViewById<TextInputEditText>(R.id.field_input)
            search.setText(apiQuery)
            val list = screen.findViewById<LinearLayout>(R.id.api_list)
            var currentLimit = apiLimit
            populateMethods(activity, list, methods, apiQuery, currentLimit, favoritesOnly, favorites, onShowMethod, onLimitChanged)
            UiHelper.watchSearch(search) { value ->
                onQueryChanged.accept(value)
                currentLimit = 60
                onLimitChanged.accept(currentLimit)
                populateMethods(activity, list, methods, value, currentLimit, favoritesOnly, favorites, onShowMethod, onLimitChanged)
            }
        }

        private fun populateMethods(
            activity: MainActivity,
            list: LinearLayout,
            catalog: JSONArray,
            search: String,
            apiLimit: Int,
            favoritesOnly: Boolean,
            favorites: Set<String>,
            onShowMethod: Consumer<String>,
            onLimitChanged: Consumer<Int>
        ) {
            list.removeAllViews()
            var count = 0
            var shown = 0
            val account = activity.serviceAccountState()
            val module = activity.getApiModule()
            val inflater = LayoutInflater.from(activity)
            for (i in 0 until catalog.length()) {
                val entry = catalog.optJSONObject(i) ?: continue
                val name = entry.optString("name")
                if (name.isEmpty()) continue
                if (!ApiCatalog.visibleForAccount(name, account) || (favoritesOnly && !favorites.contains(name)) ||
                    !ApiCatalog.matches(entry, module, search)) continue
                count++
                if (shown++ >= apiLimit) continue
                val row = inflater.inflate(R.layout.item_api_method, list, false)
                row.findViewById<TextView>(R.id.api_method_name).text = name.removePrefix("services/")
                row.findViewById<TextView>(R.id.api_method_brief).apply {
                    showIfNotEmpty(entry.optString("brief_description").trim())
                }
                val methodModule = name.removePrefix("services/").substringBefore("/", "")
                val favPrefix = if (favorites.contains(name)) "★ · " else ""
                row.findViewById<TextView>(R.id.api_method_meta).apply {
                    showIfNotEmpty("$favPrefix$methodModule")
                }
                row.findViewById<View>(R.id.api_method_row).setOnClickListener { onShowMethod.accept(name) }
                list.addView(row)
            }

            UiHelper.note(
                activity,
                list,
                if (count == 0) {
                    activity.getString(R.string.api_count_none)
                } else {
                    activity.getString(R.string.api_count_match, min(count, apiLimit), count)
                },
                Tone.MUTED
            )

            if (count > apiLimit) {
                list.addView(
                    UiHelper.button(
                        activity,
                        activity.getString(R.string.api_btn_show_more),
                        {
                            onLimitChanged.accept(apiLimit + 60)
                            populateMethods(activity, list, catalog, search, apiLimit + 60, favoritesOnly, favorites, onShowMethod, onLimitChanged)
                        },
                        false
                    )
                )
            }
        }

        @JvmStatic
        @Throws(Exception::class)
        fun renderMethodDetails(
            activity: MainActivity,
            content: LinearLayout,
            scroll: ScrollView,
            metadata: JSONObject,
            favorites: MutableSet<String>,
            uploadBytes: ByteArray?,
            onBack: Runnable,
            callback: ApiCallback
        ) {
            val methodName = metadata.getString("name"); if (!ApiCatalog.visibleForAccount(methodName, activity.serviceAccountState())) { onBack.run(); return }
            UiHelper.clearPreservingBanner(content)
            scroll.smoothScrollTo(0, 0)

            content.addView(UiHelper.button(activity, activity.getString(R.string.api_btn_back_catalog), onBack, false))
            UiHelper.add(activity, content, methodName.substring("services/".length), 20, Tone.INK, true)
            UiHelper.note(activity, content, UiHelper.plain(metadata.optString("brief_description")), Tone.MUTED)

            val favorite = UiHelper.button(
                activity,
                if (favorites.contains(methodName)) activity.getString(R.string.api_btn_fav_remove) else activity.getString(R.string.api_btn_fav_add),
                {},
                false
            )
            favorite.setOnClickListener {
                if (!favorites.remove(methodName)) favorites.add(methodName)
                activity.getSharedPreferences("api_catalog", Context.MODE_PRIVATE)
                    .edit {
                        putStringSet("favorites", HashSet(favorites))
                    }
                favorite.text = if (favorites.contains(methodName)) {
                    activity.getString(R.string.api_btn_fav_remove)
                } else {
                    activity.getString(R.string.api_btn_fav_add)
                }
            }
            content.addView(favorite)

            val auth = metadata.getJSONObject("auth_options")
            val docs = UiHelper.section(activity, content)
            UiHelper.add(activity, docs, activity.getString(R.string.api_access_heading), 17, Tone.INK, true)
            val missing = ApiCatalog.missingScopes(metadata, activity.serviceAccountState().optString("scopes"))
            val badgeRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = UiHelper.dp(activity, 6)
                    bottomMargin = UiHelper.dp(activity, 4)
                }
            }
            val authBadgeText = when {
                auth.optString("consumer") == "ignored" -> activity.getString(R.string.api_meta_public)
                auth.optString("token") == "ignored" -> activity.getString(R.string.api_meta_consumer)
                else -> activity.getString(R.string.api_meta_oauth)
            }
            UiHelper.badge(activity, badgeRow, authBadgeText, Surface.ACCENT, Tone.INK).apply {
                (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = UiHelper.dp(activity, 6)
            }
            if (missing.isNotEmpty()) {
                UiHelper.badge(activity, badgeRow, activity.getString(R.string.api_meta_scope_missing), Surface.WARNING, Tone.WARNING).apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = UiHelper.dp(activity, 6)
                }
            } else if ((auth.optJSONArray("scopes")?.length() ?: 0) > 0 && activity.connected() && !activity.isDemo()) {
                UiHelper.badge(activity, badgeRow, activity.getString(R.string.api_meta_scope_ok), Surface.SUCCESS, Tone.INK).apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = UiHelper.dp(activity, 6)
                }
            }
            if (metadata.optBoolean("beta")) {
                UiHelper.badge(activity, badgeRow, activity.getString(R.string.api_status_beta), Surface.WARNING, Tone.WARNING).apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = UiHelper.dp(activity, 6)
                }
            }
            if (!metadata.isNull("deprecated")) {
                UiHelper.badge(activity, badgeRow, activity.getString(R.string.api_status_deprecated), Surface.ERROR, Tone.ERROR)
            }
            docs.addView(badgeRow)
            UiHelper.add(
                activity,
                docs,
                activity.getString(
                    R.string.api_auth_details,
                    auth.optString("consumer"),
                    auth.optString("token"),
                    (auth.optJSONArray("scopes") ?: JSONArray()).toString(),
                    if (auth.optBoolean("administrative_only")) activity.getString(R.string.api_admin_key_required) else ""
                ),
                13,
                Tone.MUTED,
                false
            )
            if (missing.isNotEmpty()) {
                UiHelper.note(
                    activity,
                    docs,
                    activity.getString(R.string.api_missing_scopes, missing.joinToString(" | ")),
                    Tone.WARNING
                )
            } else if (activity.connected() && !activity.isDemo()) {
                UiHelper.note(activity, docs, activity.getString(R.string.api_access_available), Tone.INK)
            }
            if (metadata.optBoolean("beta")) {
                UiHelper.note(activity, docs, activity.getString(R.string.api_beta_note), Tone.INK)
            }
            if (!metadata.isNull("deprecated")) {
                UiHelper.note(
                    activity,
                    docs,
                    activity.getString(R.string.api_deprecated_note, UiHelper.plain(metadata.opt("deprecated")?.toString().orEmpty())),
                    Tone.WARNING
                )
            }
            val documentation = UiHelper.disclosure(activity, docs, "api.documentation", R.string.api_documentation)
            UiHelper.add(activity, documentation, UiHelper.plain(metadata.optString("description")), 14, Tone.INK, false)

            val inputs = LinkedHashMap<String, EditText>()
            val defaults = LinkedHashMap<String, String>()
            val draft = activity.apiDraft(methodName)
            val required = HashSet<String>()
            val params = UiHelper.section(activity, content)
            UiHelper.add(activity, params, activity.getString(R.string.api_params_heading), 18, Tone.INK, true)

            for (arg in ApiCatalog.formArguments(metadata)) {
                val key = arg.getString("name")
                val needed = arg.optBoolean("is_required")
                if (needed) required.add(key)
                val defaultValue = if (arg.isNull("default_value")) "" else arg.optString("default_value")
                UiHelper.add(
                    activity,
                    params,
                    key + (if (needed) " *" else "") +
                        (if (defaultValue.isEmpty()) "" else activity.getString(R.string.api_param_default_val, defaultValue)),
                    13,
                    Tone.INK,
                    true
                )
                if (key == "data" && arg.optString("description").contains("multipart/form-data")) {
                    val uploadBtn = UiHelper.button(
                        activity,
                        activity.getString(R.string.api_btn_select_file),
                        { callback.onSelectUploadFile(methodName) },
                        false
                    )
                    params.addView(uploadBtn)
                    UiHelper.add(activity, params, UiHelper.plain(arg.optString("description")), 12, Tone.MUTED, false)
                } else {
                    val input = UiHelper.field(
                        activity,
                        params,
                        key + (if (needed) " *" else ""),
                        draft.optString(key),
                        ApiCatalog.sensitiveParameter(key)
                    )
                    inputs[key] = input
                    if (defaultValue.isNotEmpty() && !defaultValue.startsWith("(")) {
                        defaults[key] = defaultValue
                    }
                    UiHelper.watchSearch(input) { value ->
                        try {
                            draft.put(key, value)
                        } catch (_: JSONException) {
                        }
                    }
                    UiHelper.add(activity, params, UiHelper.plain(arg.optString("description")), 12, Tone.MUTED, false)
                }
            }
            if (defaults.isNotEmpty()) {
                params.addView(
                    UiHelper.button(
                        activity,
                        activity.getString(R.string.api_defaults_fill),
                        {
                            for ((k, v) in defaults) {
                                val field = inputs[k]
                                if (field != null && field.text.toString().isEmpty()) {
                                    field.setText(v)
                                }
                            }
                        },
                        false
                    )
                )
            }
            if (required.isEmpty()) {
                UiHelper.note(activity, params, activity.getString(R.string.api_no_required_params), Tone.MUTED)
            }

            UiHelper.add(activity, params, activity.getString(R.string.api_transport), 13, Tone.INK, true)
            val transport = Spinner(activity)
            transport.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, arrayOf("GET", "POST"))
            val multipart = methodName == "services/blobbox/put" || methodName == "services/blobbox/put_unsigned"
            transport.setSelection(draft.optInt("__transport", if (multipart) 1 else 0))
            transport.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    try {
                        draft.put("__transport", position)
                    } catch (_: JSONException) {
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
            params.addView(transport)
            UiHelper.note(activity, params, activity.getString(R.string.api_transport_hint), Tone.MUTED)
            val currentUpload = activity.apiUpload(methodName)
            if (currentUpload != null) {
                UiHelper.note(
                    activity,
                    params,
                    activity.getString(R.string.api_upload_selected, currentUpload.size),
                    Tone.INK
                )
            }

            val telemetry = UiHelper.text(activity, "", 12, Tone.MUTED, false).apply {
                visibility = View.GONE
            }
            val result = UiHelper.text(activity, activity.getString(R.string.api_response_placeholder), 12, Tone.INK, false)
            result.setTextIsSelectable(true)
            result.typeface = Typeface.MONOSPACE
            val rawToggle = com.google.android.material.checkbox.MaterialCheckBox(activity).apply {
                setText(R.string.api_raw_json)
                visibility = View.GONE
            }
            var lastResponse: UsosClient.Response? = null
            val saveResponse = UiHelper.button(
                activity,
                activity.getString(R.string.api_export_response),
                { lastResponse?.let { callback.onSaveResponse(it) } },
                false
            )
            saveResponse.isEnabled = false
            val copyResponse = UiHelper.button(
                activity,
                activity.getString(R.string.api_copy_response),
                { UiHelper.copyToClipboard(activity, methodName, result.text.toString()) },
                false
            )
            copyResponse.isEnabled = false

            params.addView(
                UiHelper.button(
                    activity,
                    activity.getString(R.string.api_execute_btn),
                    exec@{
                        val values = LinkedHashMap<String, String>()
                        for ((key, field) in inputs) {
                            val value = field.text.toString()
                            if (value.trim().isEmpty()) {
                                if (required.contains(key)) {
                                    field.error = activity.getString(R.string.api_param_required_hint)
                                    field.requestFocus()
                                    Toast.makeText(activity, activity.getString(R.string.api_toast_fill_param, key), Toast.LENGTH_SHORT).show()
                                    return@exec
                                }
                            } else {
                                values[key] = value
                            }
                        }

                        val method = if (transport.selectedItemPosition == 0) "GET" else "POST"
                        val endpoint = metadata.optString("name")
                        val selectedFile = activity.apiUpload(methodName)
                        if (multipart && (selectedFile == null || method != "POST")) {
                            Toast.makeText(activity, R.string.api_upload_post_required, Toast.LENGTH_LONG).show()
                            return@exec
                        }

                        MaterialAlertDialogBuilder(activity)
                            .setTitle(activity.getString(R.string.api_confirm_title, method))
                            .setMessage(activity.getString(R.string.api_confirm_msg, endpoint))
                            .setNegativeButton(activity.getString(R.string.btn_cancel), null)
                            .setPositiveButton(activity.getString(R.string.api_btn_execute)) { _, _ ->
                                rawToggle.setOnCheckedChangeListener(null)
                                rawToggle.visibility = View.GONE
                                lastResponse = null
                                saveResponse.isEnabled = false
                                copyResponse.isEnabled = false
                                telemetry.visibility = View.GONE
                                result.setText(R.string.api_sending)
                                callback.onExecuteRequest(
                                    metadata,
                                    values,
                                    method,
                                    selectedFile,
                                    { response ->
                                        if (ApiCatalog.credentialResponse(endpoint)) {
                                            result.setText(
                                                if (endpoint.startsWith("services/cards/")) {
                                                    R.string.api_activation_hidden
                                                } else {
                                                    R.string.api_oauth_hidden
                                                }
                                            )
                                            return@onExecuteRequest
                                        }
                                        var formatted = if (response.binary()) {
                                            activity.getString(R.string.api_binary_response, response.mime, response.bytes.size)
                                        } else {
                                            String(response.bytes, 0, min(response.bytes.size, 100000), StandardCharsets.UTF_8)
                                        }
                                        try {
                                            val parsed = if (response.binary() || response.bytes.size > 100000) {
                                                null
                                            } else {
                                                JSONTokener(formatted).nextValue()
                                            }
                                            if (parsed is JSONObject) formatted = parsed.toString(2)
                                            else if (parsed is JSONArray) formatted = parsed.toString(2)
                                        } catch (_: JSONException) {
                                        }
                                        lastResponse = response
                                        saveResponse.isEnabled = true
                                        copyResponse.isEnabled = !response.binary()
                                        telemetry.text = activity.getString(
                                            R.string.api_response_telemetry,
                                            response.status,
                                            response.mime.ifEmpty { "—" },
                                            pl.vistula.checker.core.ApiStatusSummary.formatByteSize(response.bytes.size),
                                            response.durationMs
                                        )
                                        telemetry.visibility = View.VISIBLE
                                        if (!response.binary() && (response.bytes.size > 100000 || formatted.length > 100000)) {
                                            formatted = formatted.substring(0, min(100000, formatted.length)) +
                                                activity.getString(R.string.api_preview_limited)
                                        }
                                        val preview = if (!response.binary() && response.bytes.size <= 100000) {
                                            ApiResultText.readable(formatted, Language.currentLocale(activity).language)
                                        } else null
                                        result.text = preview ?: formatted
                                        if (preview != null) {
                                            rawToggle.isChecked = false
                                            rawToggle.visibility = View.VISIBLE
                                            rawToggle.setOnCheckedChangeListener { _, checked ->
                                                result.text = if (checked) formatted else preview
                                            }
                                        }
                                    },
                                    { message ->
                                        telemetry.visibility = View.GONE
                                        result.text = activity.getString(R.string.api_failed, message)
                                    }
                                )
                            }
                            .show()
                    },
                    true
                )
            )

            val output = UiHelper.section(activity, content)
            UiHelper.add(activity, output, activity.getString(R.string.api_response_title), 17, Tone.INK, true)
            output.addView(telemetry)
            output.addView(rawToggle)
            output.addView(result)
            val actionRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiHelper.dp(activity, 8) }
            }
            saveResponse.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiHelper.dp(activity, 4)
            }
            copyResponse.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiHelper.dp(activity, 4)
            }
            actionRow.addView(saveResponse)
            actionRow.addView(copyResponse)
            output.addView(actionRow)
            if (metadata.optString("returns").isNotEmpty()) {
                val fields = UiHelper.disclosure(activity, content, "api.resultFields", R.string.api_result_fields)
                UiHelper.add(activity, fields, UiHelper.plain(metadata.optString("returns")), 14, Tone.MUTED, false)
            }
            if (metadata.optString("errors").isNotEmpty()) {
                val errors = UiHelper.disclosure(activity, content, "api.errors", R.string.api_errors_reference)
                UiHelper.add(activity, errors, UiHelper.plain(metadata.optString("errors")), 14, Tone.MUTED, false)
            }

            content.addView(
                UiHelper.button(
                    activity,
                    activity.getString(R.string.api_btn_online_docs),
                    { UiHelper.browser(activity, WebLinks.apiDocumentation(metadata.optString("name"))) },
                    false
                )
            )

            UiHelper.note(
                activity,
                content,
                activity.getString(R.string.api_limits_note),
                Tone.MUTED
            )
        }
    }
}

