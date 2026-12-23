package pl.vistula.checker.ui

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import pl.vistula.checker.core.NotificationCenter
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import pl.vistula.checker.MainActivity
import pl.vistula.checker.R

object NotificationsCenterSheet {
    fun show(activity: MainActivity, feed: NotificationCenter.Feed): BottomSheetDialog {
        val dialog = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padH = UiHelper.dp(activity, 16)
            val padV = UiHelper.dp(activity, 16)
            setPadding(padH, padV, padH, padV)
        }

        root.addView(UiHelper.text(activity, activity.getString(R.string.notifications_center_title), 18, Tone.INK, true))
        val scroll = NestedScrollView(activity)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiHelper.dp(activity, 8), 0, UiHelper.dp(activity, 8))
        }
        scroll.addView(body)
        body.addView(UiHelper.actionRow(activity, activity.getString(R.string.notifications_center_settings)) {
            dialog.dismiss()
            activity.openAccountSection("settings.notifications")
        })

        fun sectionHeader(label: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiHelper.dp(activity, 12), 0, UiHelper.dp(activity, 6))
            }
            row.addView(
                UiHelper.text(activity, label, 14, Tone.MUTED, true).apply { isAccessibilityHeading = true },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (actionLabel != null && onAction != null) {
                val link = UiHelper.text(activity, actionLabel, 13, Tone.INK, true).apply {
                    setTextColor(activity.getColor(R.color.app_accent))
                    minimumHeight = UiHelper.dp(activity, 48)
                    gravity = Gravity.CENTER_VERTICAL or Gravity.END
                    isClickable = true
                    isFocusable = true
                    setPadding(UiHelper.dp(activity, 8), UiHelper.dp(activity, 4), UiHelper.dp(activity, 4), UiHelper.dp(activity, 4))
                    setOnClickListener {
                        dialog.dismiss()
                        onAction()
                    }
                }
                // UiHelper.text inherits match_parent. Reserve space for both labels at large font scales.
                row.addView(link, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f))
            }
            body.addView(row)
        }

        fun addCardRow(headline: String, subtitle: String, urgent: Boolean = false, onClick: () -> Unit) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = UiHelper.dp(activity, 48)
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val p = UiHelper.dp(activity, 12)
                setPadding(p, p, p, p)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
            val top = UiHelper.text(activity, headline, 14, if (urgent) Tone.ERROR else Tone.INK, true)
            card.addView(top)
            if (subtitle.isNotEmpty()) {
                val sub = UiHelper.text(activity, subtitle, 12, Tone.MUTED, false)
                sub.setPadding(0, UiHelper.dp(activity, 2), 0, 0)
                card.addView(sub)
            }
            body.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiHelper.dp(activity, 6)
            })
        }

        if (feed.isAllCaughtUp) {
            val empty = UiHelper.text(activity, activity.getString(R.string.notifications_center_empty), 14, Tone.MUTED, false).apply {
                gravity = Gravity.CENTER
                setPadding(0, UiHelper.dp(activity, 20), 0, UiHelper.dp(activity, 16))
            }
            body.addView(empty)
        }

        sectionHeader(activity.getString(R.string.statements_title), activity.getString(R.string.notifications_center_view_all)) {
            activity.navigate(Tabs.STATEMENTS)
        }
        if (feed.failedMail > 0) {
            addCardRow(activity.getString(R.string.mail_fail_count, feed.failedMail),
                activity.getString(R.string.usosmail_title), urgent = true) { activity.openFailedMail() }
        }
        for (notice in feed.notices.take(3)) {
            addCardRow(notice.title.take(130), notice.date) {
                SeparatedScreensController.showNotice(activity, notice)
            }
        }
        body.addView(UiHelper.actionRow(activity, activity.getString(R.string.usosmail_title)) {
            dialog.dismiss()
            activity.navigate(Tabs.USOSMAIL)
        })

        // 1. Platon Messages
        if (feed.totalPlatonCount > 0) {
            val platonHeader = if (feed.unreadPlatonCount > 0) {
                activity.getString(R.string.home_platon_unread, feed.unreadPlatonCount)
            } else {
                activity.getString(R.string.tasks_platon_messages_menu)
            }
            sectionHeader(platonHeader, activity.getString(R.string.notifications_center_open)) {
                activity.openPlatonMessages()
            }
            if (feed.platonMessages.isEmpty()) {
                addCardRow(
                    activity.getString(R.string.tasks_platon_messages_menu),
                    activity.getString(R.string.notifications_center_no_unread_platon),
                    onClick = { activity.openPlatonMessages() }
                )
            } else {
                for (msg in feed.platonMessages) {
                    val sub = listOf(msg.sender, msg.date).filter { it.isNotEmpty() }.joinToString(" · ")
                    addCardRow(msg.subject.ifEmpty { msg.sender }, sub, urgent = true) {
                        activity.openPlatonMessages()
                    }
                }
            }
        }

        // 2. Deadlines & Alerts
        if (feed.alerts.isNotEmpty()) {
            sectionHeader(activity.getString(R.string.notifications_center_alerts))
            for (alert in feed.alerts) {
                val destTab = when (alert.destination) {
                    "payments" -> Tabs.PAYMENTS
                    "cards" -> Tabs.CARDS
                    "exams", "academic_extras" -> Tabs.EXAMS
                    else -> Tabs.TASKS
                }
                addCardRow(alert.title, alert.subtitle, urgent = alert.urgent) {
                    if (destTab == Tabs.TASKS) activity.openTasks(TasksUiState.FILTER_ALL)
                    else activity.navigate(destTab)
                }
            }
        }

        // 3. Recent USOS/Platon Changes
        if (feed.recentChanges.isNotEmpty()) {
            sectionHeader(
                activity.getString(R.string.notifications_center_changes),
                activity.getString(R.string.notifications_center_view_all)
            ) {
                activity.navigate(Tabs.HISTORY)
            }
            for (ch in feed.recentChanges) {
                val sub = listOf(ch.action, ch.after.split(" · ").firstOrNull().orEmpty())
                    .filter { it.isNotEmpty() }.joinToString(" · ")
                addCardRow(ch.title, sub) {
                    activity.navigate(Tabs.HISTORY)
                }
            }
        }

        // 4. University News
        sectionHeader(
            activity.getString(R.string.tool_news_title),
            activity.getString(R.string.notifications_center_view_all)
        ) {
            activity.navigate(Tabs.NEWS)
        }
        if (feed.latestNews.isEmpty()) {
            addCardRow(
                activity.getString(R.string.tool_news_title),
                activity.getString(R.string.notifications_center_open_news)
            ) {
                activity.navigate(Tabs.NEWS)
            }
        } else {
            for (article in feed.latestNews) {
                val sub = listOf(article.date, article.source).filter { it.isNotEmpty() }.joinToString(" · ")
                addCardRow(article.title, sub) {
                    activity.navigate(Tabs.NEWS)
                }
            }
        }

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val closeBtn = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = activity.getString(R.string.btn_close)
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = UiHelper.dp(activity, 8)
        })

        dialog.setContentView(root)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
        return dialog
    }
}
