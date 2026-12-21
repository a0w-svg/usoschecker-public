package pl.vistula.checker.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.vistula.checker.core.NotificationCenter

@Composable
internal fun NotificationsCenterDialog(
    feed: NotificationCenter.Feed,
    language: String,
    onDismiss: () -> Unit,
    onNavigateTab: (VistulaTab) -> Unit,
    onNavigateTool: (String) -> Unit,
) {
    val t = VistulaDesign.tokens
    val tr = Translator(language)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = t.surface,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("Powiadomienia", "Notifications", "Сповіщення"),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = t.text
                )
                TextButton(onClick = { onDismiss(); onNavigateTool("account.notifications") }) {
                    Text(tr("Ustawienia", "Settings", "Налаштування"))
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (feed.isAllCaughtUp) {
                    Surface(shape = RoundedCornerShape(14.dp), color = t.bg, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            tr("Wszystko na bieżąco.", "You're all caught up.", "Усе перевірено."),
                            modifier = Modifier.padding(16.dp),
                            fontSize = 14.sp,
                            color = t.muted
                        )
                    }
                }

                if (feed.totalPlatonCount > 0) {
                    SectionHead(
                        if (feed.unreadPlatonCount > 0)
                            tr("Platon (${feed.unreadPlatonCount} nieprzeczyt.)", "Platon (${feed.unreadPlatonCount} unread)", "Platon (${feed.unreadPlatonCount} непрочит.)")
                        else tr("Wiadomości Platon", "Platon messages", "Повідомлення Platon"),
                        { onDismiss(); onNavigateTool("tasks") }
                    )
                    Tray {
                        if (feed.platonMessages.isEmpty()) {
                            ItemRow(
                                tr("Wiadomości Platon", "Platon messages", "Повідомлення Platon"),
                                tr("Brak nieprzeczytanych", "No unread messages", "Немає непрочитаних"),
                                onClick = { onDismiss(); onNavigateTool("tasks") }
                            )
                        } else {
                            feed.platonMessages.forEachIndexed { idx, msg ->
                                if (idx > 0) TrayDivider()
                                val sub = listOf(msg.sender, msg.date).filter { it.isNotEmpty() }.joinToString(" · ")
                                ItemRow(
                                    msg.subject.ifEmpty { msg.sender },
                                    sub,
                                    onClick = { onDismiss(); onNavigateTool("tasks") }
                                )
                            }
                        }
                    }
                }

                if (feed.alerts.isNotEmpty()) {
                    SectionHead(tr("Terminy i alerty", "Deadlines & alerts", "Терміни та сповіщення"))
                    Tray {
                        feed.alerts.forEachIndexed { idx, alert ->
                            if (idx > 0) TrayDivider()
                            ItemRow(
                                alert.title,
                                alert.subtitle,
                                onClick = {
                                    onDismiss()
                                    val dest = when (alert.destination) {
                                        "payments" -> "payments"
                                        "cards" -> "cards"
                                        "academic_extras" -> "exams"
                                        else -> "tasks"
                                    }
                                    onNavigateTool(dest)
                                }
                            )
                        }
                    }
                }

                if (feed.recentChanges.isNotEmpty()) {
                    SectionHead(
                        tr("Ostatnie zmiany", "Recent changes", "Останні зміни"),
                        { onDismiss(); onNavigateTab(VistulaTab.HISTORY) }
                    )
                    Tray {
                        feed.recentChanges.forEachIndexed { idx, ch ->
                            if (idx > 0) TrayDivider()
                            ChangeRow(ch, language) {
                                onDismiss()
                                onNavigateTab(VistulaTab.HISTORY)
                            }
                        }
                    }
                }

                SectionHead(
                    tr("Aktualności", "News", "Новини"),
                    { onDismiss(); onNavigateTool("news") }
                )
                Tray {
                    if (feed.latestNews.isEmpty()) {
                        ItemRow(
                            tr("Aktualności uczelni", "University news", "Новини університету"),
                            tr("Otwórz wszystkie aktualności", "Open all news", "Відкрити всі новини"),
                            onClick = { onDismiss(); onNavigateTool("news") }
                        )
                    } else {
                        feed.latestNews.forEachIndexed { idx, article ->
                            if (idx > 0) TrayDivider()
                            val sub = listOf(article.date, article.source).filter { it.isNotEmpty() }.joinToString(" · ")
                            ItemRow(article.title, sub, onClick = { onDismiss(); onNavigateTool("news") })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("Zamknij", "Close", "Закрити"))
            }
        }
    )
}
