package pl.vistula.checker.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import pl.vistula.checker.BuildConfig
import pl.vistula.checker.R
import pl.vistula.checker.ReleaseUpdates
import pl.vistula.checker.core.AppRelease

class ReleaseUpdatesDialog private constructor() {
    companion object {
        @JvmStatic
        fun show(activity: AppCompatActivity) {
            if (activity.isFinishing || activity.isDestroyed) return
            val application = activity.applicationContext
            val layout = LinearLayout(activity)
            layout.orientation = LinearLayout.VERTICAL
            val padding = (24 * activity.resources.displayMetrics.density).roundToInt()
            layout.setPadding(padding, 0, padding, padding)
            val status = UiHelper.text(activity, "", 15, Tone.INK, false)
            layout.addView(status)
            status.setTextIsSelectable(true)
            var latest: AppRelease? = ReleaseUpdates.cached(application)
            render(activity, status, latest, false)
            val download = UiHelper.button(
                activity,
                activity.getString(
                    if (latest != null && latest.newerThan(BuildConfig.VERSION_NAME)) {
                        R.string.updates_download
                    } else {
                        R.string.updates_release_history
                    }
                ),
                {
                    val release = latest
                    UiHelper.browser(
                        activity,
                        if (release != null && release.newerThan(BuildConfig.VERSION_NAME)) {
                            release.apkUrl
                        } else {
                            AppRelease.REPOSITORY + "/releases/latest"
                        }
                    )
                },
                false
            )
            layout.addView(download)
            val enabled = MaterialSwitch(activity)
            enabled.setText(R.string.updates_notify_enabled)
            enabled.isChecked = ReleaseUpdates.enabled(application)
            layout.addView(enabled)
            enabled.setOnCheckedChangeListener { _, checked ->
                ReleaseUpdates.setEnabled(application, checked)
                if (checked && Build.VERSION.SDK_INT >= 33 &&
                    activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
                }
            }
            layout.addView(
                UiHelper.button(
                    activity,
                    activity.getString(R.string.updates_notification_settings),
                    {
                        try {
                            activity.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
                            )
                        } catch (_: android.content.ActivityNotFoundException) {
                            try {
                                activity.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(android.net.Uri.fromParts("package", activity.packageName, null))
                                )
                            } catch (_: android.content.ActivityNotFoundException) {
                                android.widget.Toast.makeText(activity, R.string.toast_cant_open_browser, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    false
                )
            )
            UiHelper.note(activity, layout, activity.getString(R.string.updates_background_note), Tone.MUTED)
            UiHelper.add(
                activity,
                layout,
                activity.getString(R.string.updates_installed_notes, BuildConfig.VERSION_NAME),
                16,
                Tone.INK,
                true
            )
            UiHelper.note(activity, layout, installedNotes(activity), Tone.MUTED)
            val scroll = ScrollView(activity)
            scroll.addView(layout)
            val dialog = MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.updates_title)
                .setView(scroll)
                .setPositiveButton(R.string.updates_check, null)
                .setNegativeButton(R.string.btn_close, null)
                .create()
            val executor = Executors.newSingleThreadExecutor()
            val lifecycle = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_DESTROY) dialog.dismiss()
            }
            activity.lifecycle.addObserver(lifecycle)
            dialog.setOnDismissListener {
                executor.shutdownNow()
                activity.lifecycle.removeObserver(lifecycle)
            }
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                    status.setText(R.string.updates_checking)
                    executor.execute {
                        var result: AppRelease? = null
                        try {
                            result = ReleaseUpdates.check(application, true)
                        } catch (e: Exception) {
                            pl.vistula.checker.Diagnostics.swallowed("ReleaseUpdatesDialog", e)
                        }
                        val checked = result
                        Handler(Looper.getMainLooper()).post {
                            if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            if (checked != null) latest = checked
                            download.setText(
                                if (latest != null && latest.newerThan(BuildConfig.VERSION_NAME)) {
                                    R.string.updates_download
                                } else {
                                    R.string.updates_release_history
                                }
                            )
                            render(activity, status, latest, checked != null)
                            if (checked == null) {
                                status.text = activity.getString(R.string.design_paragraphs, activity.getString(R.string.updates_error), status.text)
                            }
                        }
                    }
                }
            }
            dialog.show()
        }

        private fun render(context: Context, status: TextView, release: AppRelease?, fresh: Boolean) {
            if (release != null && release.newerThan(BuildConfig.VERSION_NAME)) {
                val notes = release.notes.ifBlank { context.getString(R.string.updates_notes_missing) }
                val message = context.getString(R.string.design_paragraphs,
                    context.getString(R.string.updates_available, release.version), notes)
                status.text = if (fresh) message else context.getString(R.string.design_paragraphs,
                    message, context.getString(R.string.updates_cached))
            } else {
                status.text = context.getString(if (fresh) R.string.updates_current else R.string.updates_not_checked)
            }
        }

        private fun installedNotes(context: Context): String {
            return try {
                context.resources.openRawResource(R.raw.whats_new).use { input ->
                    String(input.readBytes(), StandardCharsets.UTF_8)
                }
            } catch (_: Exception) {
                context.getString(R.string.updates_notes_missing)
            }
        }
    }
}

