package pl.vistula.checker.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlinx.coroutines.delay
import org.json.JSONObject
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.*

/** Keep the schedule together. The history tab owns all change details. */
@Composable
internal fun StudentDashboard(
    state: JSONObject, snapshot: Snapshot?, strings: UiStrings, isWide: Boolean,
    onNavigateTool: (String) -> Unit, onOpenScheduleDate: (LocalDate) -> Unit,
    onEnableDemo: () -> Unit, onRefresh: () -> Unit = {}, onNavigateTab: (VistulaTab) -> Unit = {}
) {
    val t = VistulaDesign.tokens
    val language = strings.languageCode
    val locale = Locale.forLanguageTag(language)
    val tr = Translator(language)
    var now by remember { mutableStateOf(Instant.now()) }
    var showNotifications by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = Instant.now() } }
    val today = now.atZone(UsosClient.ZONE).toLocalDate()
    val notificationFeed = remember(state, snapshot, language, today) {
        NotificationCenter.build(state, snapshot, language, state.optString("token") == "demo", today)
    }
    val lessons = remember(snapshot) { LessonTime.sorted(snapshot?.records?.values ?: emptyList()) }
    val clock = DateTimeFormatter.ofPattern("HH:mm")
    val dayShort = DateTimeFormatter.ofPattern("EEE, d MMM", locale)
    val dueFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    val limit = if (isWide) 5 else 3

    val current = lessons.firstOrNull { !it.tentative() && it.current(now) }
    val next = current ?: lessons.firstOrNull { it.start.toInstant().isAfter(now) }
    val heroDate = next?.start?.toLocalDate() ?: today
    val todayCount = lessons.count { it.intersects(today) && !it.tentative() }
    val laterThatDay = if (next == null) emptyList() else lessons.filter {
        it !== next && it.intersects(heroDate) && it.end.toInstant().isAfter(now)
    }
    fun roomOf(l: LessonTime) = l.record.optMeta("room").let { if (it.isEmpty()) "" else tr("Sala ", "Room ", "Аудиторія ") + it }
    fun facts(l: LessonTime, withDate: Boolean): String = listOfNotNull(
        if (withDate) l.start.format(dayShort) else null,
        l.start.format(clock) + "–" + l.end.format(clock),
        roomOf(l).ifEmpty { null }
    ).joinToString(" · ")
    fun secondaryMeta(l: LessonTime): String = listOf(
        l.record.optMeta("classType").trim(),
        l.record.optMeta("lecturers").trim()
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    val hero: @Composable () -> Unit = {
        val label = if (current != null) strings.heroOngoingClass else tr("Najbliższe zajęcia", "Next class", "Наступне заняття")
        val heroShape = RoundedCornerShape(20.dp)
        Column(
            Modifier.fillMaxWidth().clip(heroShape).background(t.accentSoft)
                .border(BorderStroke(1.dp, t.accent.copy(alpha = 0.24f)), heroShape)
                .clickable(role = Role.Button) { onOpenScheduleDate(heroDate) }.padding(24.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(label.uppercase(locale), style = MaterialTheme.typography.labelLarge, color = t.accent)
            if (next == null) {
                Text(tr("Brak zaplanowanych zajęć", "None planned yet", "Поки нічого не заплановано"),
                    Modifier.padding(top = 10.dp).semantics { heading() }, fontSize = if (isWide) 30.sp else 26.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp, textAlign = TextAlign.Start, color = t.text)
                Text(if (snapshot == null) tr("Odśwież dane konta lub uruchom demo.", "Refresh your account or try demo.", "Оновіть дані або спробуйте демо.")
                    else tr("Sprawdzono zapisany plan", "Checked the saved plan", "Перевірено збережений план"),
                    Modifier.padding(top = 12.dp), fontSize = 15.sp, color = t.muted, textAlign = TextAlign.Start)
            } else {
                Text(next.record.title, Modifier.padding(top = 10.dp).semantics { heading() },
                    fontSize = if (isWide) 32.sp else 26.sp, lineHeight = if (isWide) 38.sp else 32.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp, textAlign = TextAlign.Start, color = t.text)
                Text(facts(next, next.start.toLocalDate() != today), Modifier.padding(top = 12.dp), fontSize = 15.sp,
                    letterSpacing = 0.3.sp, textAlign = TextAlign.Start, color = t.text)
                val meta = secondaryMeta(next)
                if (meta.isNotEmpty()) {
                    Text(meta, Modifier.padding(top = 4.dp), fontSize = 13.sp, color = t.muted, textAlign = TextAlign.Start)
                }
                val minutes = maxOf(1L, (Duration.between(now, if (current != null) next.end.toInstant() else next.start.toInstant()).seconds + 59) / 60)
                fun span(m: Long) = if (m < 60) "$m min" else "${m / 60} h" + if (m % 60 != 0L) " ${m % 60} min" else ""
                val days = ChronoUnit.DAYS.between(today, next.start.toLocalDate())
                val eta = when {
                    next.tentative() -> tr("Termin orientacyjny", "Tentative time", "Орієнтовний час")
                    current != null -> tr("Do końca: ${span(minutes)}", "Ends in ${span(minutes)}", "До кінця: ${span(minutes)}")
                    days == 0L -> tr("Początek za ${span(minutes)}", "Starts in ${span(minutes)}", "Початок за ${span(minutes)}")
                    days == 1L -> tr("Jutro", "Tomorrow", "Завтра")
                    else -> tr("Za $days dni", "In $days days", "Через $days дн.")
                }
                Surface(
                    modifier = Modifier.padding(top = 12.dp),
                    shape = RoundedCornerShape(999.dp),
                    color = t.surface,
                    border = BorderStroke(1.dp, t.line)
                ) {
                    Text(
                        text = eta,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = t.accent
                    )
                }
                if (current != null) {
                    val totalMs = Duration.between(next.start.toInstant(), next.end.toInstant()).toMillis()
                    if (totalMs > 0L) {
                        val elapsedMs = Duration.between(next.start.toInstant(), now).toMillis()
                        val fraction = (elapsedMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                            color = t.accent,
                            trackColor = t.surface,
                            gapSize = 0.dp,
                            drawStopIndicator = {}
                        )
                    }
                }
            }
        }
    }

    val later: @Composable () -> Unit = {
        val title = if (heroDate == today) tr("Dzisiaj później", "Later today", "Пізніше сьогодні")
        else tr("Później tego dnia", "Later that day", "Пізніше цього дня")
        if (next != null && laterThatDay.isNotEmpty()) {
            val shown = if (laterThatDay.size <= limit + 1) laterThatDay else laterThatDay.take(limit)
            val rest = laterThatDay.size - shown.size
            SectionHead(title, { onOpenScheduleDate(heroDate) })
            Tray {
                shown.forEachIndexed { i, l ->
                    if (i > 0) TrayDivider()
                    ItemRow(l.record.title, facts(l, false), onClick = { onOpenScheduleDate(heroDate) })
                }
                if (rest > 0) {
                    TrayDivider()
                    Text(tr("+$rest więcej", "+$rest more", "+$rest ще") + if (heroDate == today) tr(" dzisiaj", " today", " сьогодні") else "",
                        Modifier.fillMaxWidth().clickable { onOpenScheduleDate(heroDate) }.padding(horizontal = 16.dp, vertical = 13.dp),
                        fontSize = 13.sp, color = t.muted)
                }
            }
        }
    }

    val week: @Composable () -> Unit = {
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val title = tr("Dzisiaj", "Today", "Сьогодні") + "  ·  " + today.format(dayShort)
        val countLabel = if (snapshot != null && todayCount == 0) {
            tr("Wolny dzień", "Free day", "Вільний день")
        } else {
            tr("Zajęcia: $todayCount", "Classes: $todayCount", "Заняття: $todayCount")
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                title,
                Modifier.weight(1f, fill = false).padding(end = 8.dp)
                    .clickable(role = Role.Button) { onOpenScheduleDate(today) }
                    .semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = t.text
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val bellLabel = if (notificationFeed.badgeCount > 0) {
                    tr("Powiadomienia (${notificationFeed.badgeCount})", "Notifications (${notificationFeed.badgeCount})", "Сповіщення (${notificationFeed.badgeCount})")
                } else {
                    tr("Powiadomienia", "Notifications", "Сповіщення")
                }
                Surface(
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { showNotifications = true },
                    shape = RoundedCornerShape(10.dp),
                    color = if (notificationFeed.badgeCount > 0) t.accentSoft else t.surface,
                    border = BorderStroke(1.dp, if (notificationFeed.badgeCount > 0) t.accent.copy(alpha = 0.35f) else t.line)
                ) {
                    Text(
                        text = if (notificationFeed.badgeCount > 0) {
                            "${tr("Alert", "Alerts", "Сповіщ.")}: ${if (notificationFeed.badgeCount > 99) "99+" else notificationFeed.badgeCount}"
                        } else {
                            tr("Powiadomienia", "Alerts", "Сповіщ.")
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (notificationFeed.badgeCount > 0) t.accent else t.muted,
                        maxLines = 1
                    )
                }
                if (snapshot != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = t.surface,
                        border = BorderStroke(1.dp, t.line)
                    ) {
                        Text(
                            text = countLabel,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (todayCount > 0) t.accent else t.muted
                        )
                    }
                }
            }
        }
        Tray {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 4.dp)) {
                repeat(7) { index ->
                    val date = monday.plusDays(index.toLong())
                    val count = lessons.count { it.intersects(date) && !it.tentative() }
                    DayCell(
                        dow = date.format(DateTimeFormatter.ofPattern("EEE", locale)).trimEnd('.'), date = date.dayOfMonth, count = count,
                        today = date == today, selected = false, onClick = { onOpenScheduleDate(date) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    val deadlines = remember(state, snapshot, today, language) {
        data class DashDeadline(val title: String, val due: LocalDate?, val target: String)
        val all = ArrayList<DashDeadline>()
        val rows = state.optJSONArray("tasks")
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                if (!row.optBoolean("done")) {
                    val title = row.optString("title").trim()
                    if (title.isNotEmpty()) all.add(DashDeadline(title, TaskTools.dueDate(row), "tasks"))
                }
            }
        }
        val exams = state.optJSONObject("studentServices")?.optJSONObject("exams")?.optJSONObject("data")?.optJSONArray("exams")
        if (exams != null) {
            for (i in 0 until exams.length()) {
                val exam = exams.optJSONObject(i) ?: continue
                val due = runCatching { LocalDate.parse(exam.optString("registration_end").take(10)) }.getOrNull() ?: continue
                if (due.isBefore(today)) continue
                val course = ApiLanguage.text(exam.opt("course_name"), language).ifEmpty { exam.optString("code") }
                if (course.isNotEmpty()) {
                    all.add(DashDeadline(tr("Zapisy: $course", "Exam signup: $course", "Запис на іспит: $course"), due, "exams"))
                }
            }
        }
        all.sortedWith(compareBy<DashDeadline> { it.due == null }.thenBy { it.due }).take(3)
    }

    val shortcuts: @Composable () -> Unit = {
        val tiles = listOf(
            Triple(tr("Plan", "Timetable", "Розклад"), { onOpenScheduleDate(today) }, null),
            Triple(strings.tabGrades, { onNavigateTab(VistulaTab.GRADES) }, null),
            Triple(strings.sectionTasks, { onNavigateTool("tasks") }, null),
            Triple(tr("Aktualności", "News", "Новини"), { onNavigateTool("news") }, null)
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.forEach { (label, action, _) ->
                Surface(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = action),
                    shape = RoundedCornerShape(14.dp),
                    color = t.surface,
                    border = BorderStroke(1.dp, t.line)
                ) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = t.text,
                        textAlign = TextAlign.Center,
                        maxLines = 1
                    )
                }
            }
        }
    }

    val conflicts = remember(snapshot) {
        snapshot?.let { ScheduleConflictDetector.findConflicts(it.records.values) } ?: emptyList()
    }
    val payments = remember(state, snapshot, language) {
        ToolReadModels.payments(state, snapshot, language)
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = if (isWide) 0.dp else 16.dp)
            .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (isWide) 8.dp else 20.dp)
    ) {
        Column(
            Modifier.widthIn(max = if (isWide) 960.dp else 600.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.optString("token").isEmpty()) {
                OnboardingWelcomeCard(strings, onEnableDemo) { onNavigateTool("account") }
            }
            SyncHealthBanner(
                state = state,
                language = language,
                isDemo = state.optString("token") == "demo",
                onRetry = onRefresh,
                onOpenAccount = { onNavigateTool("account") }
            )
            Column { week() }
            if (isWide && laterThatDay.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1.2f)) { hero() }
                    Column(Modifier.weight(1f)) { later() }
                }
            } else {
                hero()
                if (laterThatDay.isNotEmpty()) Column { later() }
            }
            shortcuts()
            if (deadlines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHead(tr("Najbliższe terminy", "Upcoming deadlines", "Найближчі терміни"), { onNavigateTool("tasks") })
                    Tray {
                        deadlines.forEachIndexed { index, item ->
                            if (index > 0) TrayDivider()
                            val due = item.due
                            val dueText = if (due == null) {
                                tr("Bez terminu", "No due date", "Без терміну")
                            } else {
                                val days = ChronoUnit.DAYS.between(today, due).toInt()
                                val span = when {
                                    days == -1 -> tr("1 dzień temu", "1d overdue", "1 дн. тому")
                                    days < -1 -> tr("${-days} dni temu", "${-days}d overdue", "${-days} дн. тому")
                                    days == 0 -> tr("Dzisiaj", "Today", "Сьогодні")
                                    days == 1 -> tr("Jutro", "Tomorrow", "Завтра")
                                    else -> tr("Za $days dni", "In $days days", "Через $days дн.")
                                }
                                "$span · ${due.format(dueFmt)}"
                            }
                            ItemRow(
                                title = item.title,
                                sub = dueText,
                                onClick = { onNavigateTool(item.target) }
                            )
                        }
                    }
                }
            }
            if (payments != null && payments.hasOverdue()) {
                val payTitle = if (payments.hasUnknownSettlement()) {
                    tr("Wymagana weryfikacja płatności", "Payment check needed", "Потрібна перевірка платежів")
                } else {
                    tr(
                        "Zaległe płatności: ${PaymentAmounts.unpaid(payments, language)}",
                        "Overdue payments: ${PaymentAmounts.unpaid(payments, language)}",
                        "Прострочені платежі: ${PaymentAmounts.unpaid(payments, language)}"
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { onNavigateTool("payments") },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = payTitle,
                        modifier = Modifier.padding(14.dp),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            if (conflicts.isNotEmpty()) {
                val firstConflict = conflicts[0]
                val conflictDate = runCatching { LocalDate.parse(firstConflict.first.date) }.getOrDefault(today)
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { onOpenScheduleDate(conflictDate) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f))
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = tr(
                                "Kolizje w planie (${conflicts.size})",
                                "Timetable conflicts (${conflicts.size})",
                                "Накладання в розкладі (${conflicts.size})"
                            ),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = firstConflict.description(),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                        )
                    }
                }
            }
            if (showNotifications) {
                NotificationsCenterDialog(
                    feed = notificationFeed,
                    language = language,
                    onDismiss = { showNotifications = false },
                    onNavigateTab = onNavigateTab,
                    onNavigateTool = onNavigateTool
                )
            }
        }
    }
}

/** A change as a tray row: subject, what kind of change, and the new value on the right. */
@Composable
internal fun ChangeRow(change: Change, language: String, onClick: (() -> Unit)? = null) {
    val t = VistulaDesign.tokens
    val tr = Translator(language)
    val diff = listOf("diffRoom", "diffTime", "diffGrade", "diffLecturers", "diffDate").map { it to change.optMeta(it) }
        .firstOrNull { it.second.isNotEmpty() }
    val kind = when (diff?.first) {
        "diffRoom" -> tr("Zmiana sali", "Room changed", "Зміна аудиторії")
        "diffTime" -> tr("Zmiana godziny", "Time changed", "Зміна часу")
        "diffGrade" -> tr("Zmiana oceny", "Grade changed", "Зміна оцінки")
        "diffLecturers" -> tr("Zmiana prowadzącego", "Teacher changed", "Зміна викладача")
        "diffDate" -> tr("Zmiana terminu", "Date changed", "Зміна дати")
        else -> when (change.kind) {
            "ocena" -> when (change.action) {
                "Dodano" -> tr("Nowa ocena", "New grade", "Нова оцінка")
                "Usunięto" -> tr("Usunięto ocenę", "Grade removed", "Оцінку видалено")
                else -> tr("Zmieniono ocenę", "Grade changed", "Зміна оцінки")
            }
            "platon" -> when (change.optMeta("platonEvent")) {
                "task" -> tr("Zadanie Platon", "Platon task", "Завдання Platon")
                "grade" -> tr("Ocena Platon", "Platon grade", "Оцінка Platon")
                "message" -> tr("Wiadomość Platon", "Platon message", "Повідомлення Platon")
                else -> change.optMeta("summary").ifEmpty { tr("Aktualizacja Platon", "Platon update", "Оновлення Platon") }
            }
            else -> when (change.action) {
                "Dodano" -> tr("Dodano", "Added", "Додано")
                "Usunięto" -> tr("Odwołane", "Cancelled", "Скасовано")
                else -> tr("Zmieniono", "Changed", "Змінено")
            }
        }
    }
    val value = diff?.second ?: if (change.kind == "ocena") change.after.split(" · ").firstOrNull().orEmpty() else ""
    ItemRow(change.title, kind, onClick = onClick) {
        if (value.isNotEmpty()) {
            val parts = value.split(" → ")
            if (parts.size == 2) {
                Row {
                    Text(parts[0], fontSize = 15.sp, color = t.muted, maxLines = 1)
                    Text(" → ", fontSize = 15.sp, color = t.quiet)
                    Text(parts[1], fontSize = 15.sp, fontWeight = FontWeight.Medium, color = t.text, maxLines = 1)
                }
            } else Text(value, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = t.text, maxLines = 1)
        }
    }
}
