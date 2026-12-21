package pl.vistula.checker.ui

import android.view.View
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R

/** Settings uses the same section labels, trays and dividers as the tools directory. */
class SettingsPages(private val activity: MainActivity, private val content: LinearLayout) {
    private data class Page(val key: String, val title: Int, val body: LinearLayout)
    private val pages = mutableListOf<Page>()

    fun page(key: String, title: Int): LinearLayout {
        val body = UiHelper.inflate(activity, R.layout.view_settings_body, content) as LinearLayout
        pages.add(Page(key, title, body))
        return body
    }

    private fun group(label: Int, items: List<Page>) {
        if (items.isEmpty()) return
        UiHelper.sectionLabel(activity, content, activity.getString(label))
        val tray = UiHelper.tray(activity, content)
        items.forEachIndexed { index, page ->
            if (index > 0) UiHelper.trayDivider(activity, tray)
            val row = UiHelper.inflate(activity, R.layout.item_settings_page, tray) as MaterialButton
            row.setText(page.title)
            row.setOnClickListener { activity.openAccountPage(page.key) }
            tray.addView(row)
        }
    }

    fun finish(preferred: String? = null, overviewActions: () -> Unit) {
        val requested = activity.accountPage() ?: preferred
        val selected = pages.firstOrNull { it.key == requested }
        if (selected == null) {
            // A saved destination can disappear after login, logout or leaving demo mode.
            if (requested != null) activity.rememberAccountPage("overview")
            val accountOrder = listOf("settings.profile", "settings.campus", "settings.account", "settings.access", "settings.lecturer")
            val appOrder = listOf("settings.appearance", "settings.notifications", "settings.sync", "settings.backup", "settings.widgets", "settings.about")
            val (account, app) = pages.filterNot { it.key == "settings.connection" }
                .partition { it.key in accountOrder }
            pages.firstOrNull { it.key == "settings.connection" }?.let { page ->
                content.addView(UiHelper.button(activity, activity.getString(page.title), {
                    activity.openAccountPage(page.key)
                }, true))
            }
            group(R.string.settings_group_account, account.sortedBy { accountOrder.indexOf(it.key) })
            group(R.string.section_app, app.sortedBy { appOrder.indexOf(it.key) })
            overviewActions()
            pages.forEach { content.addView(it.body) }
            return
        }

        activity.rememberAccountPage(selected.key)
        UiHelper.clearPreservingBanner(content)
        val back = UiHelper.actionRow(activity, activity.getString(R.string.settings_back)) {
            activity.openAccountPage(null)
        } as MaterialButton
        back.setIconResource(R.drawable.ic_settings_back)
        back.iconTint = activity.getColorStateList(R.color.app_accent)
        back.setTextColor(activity.getColor(R.color.app_accent))
        content.addView(back)
        ToolScreenUi.header(activity, content, selected.title, null)
        selected.body.visibility = View.VISIBLE
        // About already contains its own app information card.
        if (selected.key == "settings.about") content.addView(selected.body)
        else UiHelper.card(activity, content).addView(selected.body)
    }
}
