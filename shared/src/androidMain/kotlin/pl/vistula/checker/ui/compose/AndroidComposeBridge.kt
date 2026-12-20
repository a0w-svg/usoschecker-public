package pl.vistula.checker.ui.compose

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.compose.ui.platform.ComposeView
import pl.vistula.checker.AndroidKeyValueStore
import pl.vistula.checker.ChangeNotifier
import pl.vistula.checker.SharedRepository
import pl.vistula.checker.SyncScheduler
import pl.vistula.checker.Vault

object AndroidComposeBridge {
    @JvmStatic
    @JvmOverloads
    fun createComposeView(
        context: Context,
        notifier: ChangeNotifier? = null,
        syncScheduler: SyncScheduler? = null,
        languageProvider: () -> String = { "pl" }
    ): View {
        val appContext = context.applicationContext
        val attendancePrefs = appContext.getSharedPreferences("attendance_tracker", Context.MODE_PRIVATE)
        val preferences = AndroidKeyValueStore(
            appContext.getSharedPreferences("student_tools", Context.MODE_PRIVATE)
        )
        val repository = SharedRepository(
            vault = Vault(appContext),
            languageProvider = java.util.function.Supplier { languageProvider() },
            onClearAttendance = Runnable {
                attendancePrefs.edit().clear().apply()
                preferences.putString("attendance_data", "{}")
                preferences.putString(pl.vistula.checker.LecturerWriteActions.PREF_AUDIT_LOG, "[]")
                preferences.putBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES_ACK, false)
                preferences.putBoolean(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES, false)
                preferences.putString("api_catalog_favorites", "[]")
            },
            changeNotifier = notifier ?: ChangeNotifier {}
        )
        val assetLoader: (String) -> String? = { path ->
            try {
                appContext.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: Exception) {
                null
            }
        }
        return ComposeView(context).apply {
            setContent {
                VistulaApp(
                    repository = repository,
                    preferences = preferences,
                    notifier = notifier,
                    syncScheduler = syncScheduler,
                    loadAsset = assetLoader,
                    onOpenUrl = { url ->
                        try {
                            require(pl.vistula.checker.core.WebLinks.isWebUrl(url))
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    },
                    onExportText = { filename, mimeType, content ->
                        try {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = mimeType
                                putExtra(Intent.EXTRA_TEXT, content)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, filename).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                            true
                        } catch (_: Exception) {
                            false
                        }
                    }
                )
            }
        }
    }
}

