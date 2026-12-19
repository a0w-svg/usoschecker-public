package pl.vistula.checker.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import pl.vistula.checker.core.ApiStatusSummary
import pl.vistula.checker.core.SyncProgress

private fun trStatus(language: String, pl: String, en: String, uk: String): String =
    toolText(language, pl, en, uk)

@Composable
internal fun ServiceApiStatusCard(
    entry: JSONObject?,
    language: String,
    requiredScope: String? = null,
    grantedScopes: String = "",
    onRetry: (() -> Unit)? = null
) {
    val summary = ApiStatusSummary.fromServiceEntry(entry, grantedScopes, requiredScope)
    if (summary.level == ApiStatusSummary.Level.IDLE || summary.level == ApiStatusSummary.Level.FRESH) {
        return
    }
    val tr = { pl: String, en: String, uk: String -> trStatus(language, pl, en, uk) }
    val errorText = if (entry != null && entry.optString("error").isNotEmpty()) {
        SyncProgress.cachedError(entry, language)
    } else {
        ""
    }
    val isError = summary.level == ApiStatusSummary.Level.AUTH_EXPIRED || summary.level == ApiStatusSummary.Level.ERROR
    val badge: String
    val title: String
    val detail: String
    val showRetry: Boolean
    when (summary.level) {
        ApiStatusSummary.Level.PARTIAL -> {
            badge = tr("Częściowe", "Partial", "Частково")
            title = if (summary.partialFailedCount > 0) {
                tr(
                    "Załadowano część źródeł (${summary.loadedSources}/${summary.totalSources})",
                    "Loaded partial sources (${summary.loadedSources}/${summary.totalSources})",
                    "Завантажено частину джерел (${summary.loadedSources}/${summary.totalSources})"
                )
            } else {
                tr(
                    "Brak opcjonalnych zgód OAuth",
                    "Optional OAuth scopes unavailable",
                    "Необов'язкові дозволи OAuth недоступні"
                )
            }
            detail = if (summary.missingScopes.isNotEmpty()) {
                tr(
                    "Brakujące zakresy: ${summary.missingScopes.joinToString(", ")}",
                    "Missing scopes: ${summary.missingScopes.joinToString(", ")}",
                    "Відсутні дозволи: ${summary.missingScopes.joinToString(", ")}"
                )
            } else {
                ""
            }
            showRetry = summary.partialFailedCount > 0 && onRetry != null
        }
        ApiStatusSummary.Level.CACHED_ERROR -> {
            badge = tr("Z pamięci podręcznej", "Cached", "Із кешу")
            title = if (summary.fetchedAt > 0L) {
                tr(
                    "Wyświetlono zapisane dane (${ApiStatusSummary.formatCompactTime(summary.fetchedAt)})",
                    "Showing cached data (${ApiStatusSummary.formatCompactTime(summary.fetchedAt)})",
                    "Показано збережені дані (${ApiStatusSummary.formatCompactTime(summary.fetchedAt)})"
                )
            } else {
                tr("Wyświetlono zapisane dane", "Showing cached data", "Показано збережені дані")
            }
            detail = errorText
            showRetry = onRetry != null
        }
        ApiStatusSummary.Level.COOLDOWN -> {
            badge = tr("Limit zapytań", "Rate limit", "Ліміт запитів")
            title = tr(
                "Ponowna próba po ${ApiStatusSummary.formatCompactTime(summary.retryAt)}",
                "Retry after ${ApiStatusSummary.formatCompactTime(summary.retryAt)}",
                "Повтор після ${ApiStatusSummary.formatCompactTime(summary.retryAt)}"
            )
            detail = errorText
            showRetry = false
        }
        ApiStatusSummary.Level.AUTH_EXPIRED -> {
            badge = tr("Sesja wygasła", "Session expired", "Сесію завершено")
            title = errorText.ifEmpty { tr("Wymagane ponowne połączenie z USOS", "USOS reconnection required", "Потрібне повторне підключення до USOS") }
            detail = if (summary.hasData && summary.fetchedAt > 0L) {
                tr(
                    "Ostatnie pobranie: ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}",
                    "Last fetched: ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}",
                    "Останнє завантаження: ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}"
                )
            } else {
                ""
            }
            showRetry = false
        }
        ApiStatusSummary.Level.SCOPE_MISSING -> {
            badge = tr("Brak zgody", "Missing scope", "Немає дозволу")
            title = tr(
                "Brak wymaganego zakresu: ${summary.missingScopes.joinToString(", ")}",
                "Missing required scope: ${summary.missingScopes.joinToString(", ")}",
                "Немає необхідного дозволу: ${summary.missingScopes.joinToString(", ")}"
            )
            detail = ""
            showRetry = false
        }
        ApiStatusSummary.Level.ERROR -> {
            badge = tr("Błąd API", "API error", "Помилка API")
            title = errorText.ifEmpty { tr("Nie udało się pobrać danych", "Failed to fetch data", "Не вдалося завантажити дані") }
            detail = ""
            showRetry = onRetry != null
        }
        ApiStatusSummary.Level.IDLE, ApiStatusSummary.Level.FRESH -> return
    }

    ApiBannerSurface(
        badge = badge,
        title = title,
        detail = detail,
        isError = isError,
        actionLabel = if (showRetry) tr("Odśwież", "Refresh", "Оновити") else null,
        onAction = if (showRetry) onRetry else null
    )
}

@Composable
internal fun SyncHealthBanner(
    state: JSONObject,
    language: String,
    isDemo: Boolean,
    onRetry: () -> Unit,
    onOpenAccount: () -> Unit
) {
    if (isDemo || state.optString("token").isEmpty()) return
    val summary = ApiStatusSummary.fromSyncState(state)
    val tr = { pl: String, en: String, uk: String -> trStatus(language, pl, en, uk) }
    val cachedError = SyncProgress.cachedError(state, language)
    when (summary.level) {
        ApiStatusSummary.Level.IDLE,
        ApiStatusSummary.Level.FRESH,
        ApiStatusSummary.Level.PARTIAL,
        ApiStatusSummary.Level.SCOPE_MISSING -> return
        ApiStatusSummary.Level.AUTH_EXPIRED -> ApiBannerSurface(
            badge = tr("Sesja wygasła", "Session expired", "Сесію завершено"),
            title = cachedError.ifEmpty { tr("Połącz konto USOS ponownie", "Reconnect USOS account", "Підключіть обліковий запис USOS повторно") },
            detail = if (summary.hasData && summary.fetchedAt > 0L) {
                tr(
                    "Wyświetlono zapisany stan z ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}",
                    "Showing cached state from ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}",
                    "Показано збережений стан від ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}"
                )
            } else {
                ""
            },
            isError = true,
            actionLabel = tr("Konto", "Account", "Акаунт"),
            onAction = onOpenAccount
        )
        ApiStatusSummary.Level.COOLDOWN -> ApiBannerSurface(
            badge = tr("Limit zapytań", "Rate limit", "Ліміт запитів"),
            title = if (summary.hasData && summary.fetchedAt > 0L) {
                tr(
                    "Zapisane dane · ostatnia synchronizacja: ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}",
                    "Saved data · last synced: ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}",
                    "Збережені дані · остання синхронізація: ${ApiStatusSummary.formatCompactTime(summary.fetchedAt)}"
                )
            } else if (state.optString("error").isNotEmpty()) {
                cachedError
            } else {
                tr(
                    "USOS prosi o przerwę w zapytaniach",
                    "USOS requested a rate-limit pause",
                    "USOS просить зробити паузу між запитами"
                )
            },
            detail = tr(
                "Ponowna synchronizacja po ${ApiStatusSummary.formatCompactTime(summary.retryAt)}",
                "Next retry allowed after ${ApiStatusSummary.formatCompactTime(summary.retryAt)}",
                "Повторна синхронізація після ${ApiStatusSummary.formatCompactTime(summary.retryAt)}"
            ),
            isError = false,
            actionLabel = null,
            onAction = null
        )
        ApiStatusSummary.Level.CACHED_ERROR -> ApiBannerSurface(
            badge = tr("Z pamięci podręcznej", "Cached", "Із кешу"),
            title = if (summary.fetchedAt > 0L) {
                tr(
                    "Zapisany plan i oceny (${ApiStatusSummary.formatCompactTime(summary.fetchedAt)})",
                    "Saved timetable and grades (${ApiStatusSummary.formatCompactTime(summary.fetchedAt)})",
                    "Збережений розклад і оцінки (${ApiStatusSummary.formatCompactTime(summary.fetchedAt)})"
                )
            } else {
                tr("Wyświetlono zapisane dane", "Showing cached data", "Показано збережені дані")
            },
            detail = cachedError,
            isError = false,
            actionLabel = tr("Odśwież", "Refresh", "Оновити"),
            onAction = onRetry
        )
        ApiStatusSummary.Level.ERROR -> ApiBannerSurface(
            badge = tr("Błąd API", "API error", "Помилка API"),
            title = cachedError.ifEmpty { tr("Synchronizacja nie powiodła się", "Sync failed", "Помилка синхронізації") },
            detail = "",
            isError = true,
            actionLabel = tr("Odśwież", "Refresh", "Оновити"),
            onAction = onRetry
        )
    }
}

@Composable
private fun ApiBannerSurface(
    badge: String,
    title: String,
    detail: String,
    isError: Boolean,
    actionLabel: String?,
    onAction: (() -> Unit)?
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (isError) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val accentColor = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accentColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = badge,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor
                    )
                }
            }
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!actionLabel.isNullOrEmpty() && onAction != null) {
                OutlinedButton(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}
