package pl.vistula.checker.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unified read model behind the Today Bell Notifications Center on both Android and Desktop/Compose.
 * Aggregates unread Platon messages, urgent deadlines/alerts, recent USOS/Platon changes, and top news.
 */
object NotificationCenter {
    const val TASK_WINDOW_DAYS = 3L
    const val PAYMENT_WINDOW_DAYS = 3L
    const val EXAM_WINDOW_DAYS = 7L
    const val CARD_EXPIRY_WINDOW_DAYS = 30L
    const val MAX_PLATON_ITEMS = 10
    const val MAX_ALERTS = 12
    const val MAX_CHANGES = 5
    const val MAX_NEWS = 3

    data class PlatonItem(
        val id: String,
        val sender: String,
        val subject: String,
        val date: String,
        val unread: Boolean
    )

    data class AlertItem(
        val kind: String,
        val title: String,
        val subtitle: String,
        val destination: String,
        val urgent: Boolean,
        val sortDay: LocalDate
    )

    data class NewsItem(
        val title: String,
        val date: String,
        val source: String
    )

    data class Feed(
        val unreadPlatonCount: Int,
        val totalPlatonCount: Int,
        val platonMessages: List<PlatonItem>,
        val alerts: List<AlertItem>,
        val recentChanges: List<Change>,
        val latestNews: List<NewsItem>,
        val badgeCount: Int,
        val notices: List<UsosNotices.Item> = emptyList(),
        val failedMail: Int = 0
    ) {
        val isAllCaughtUp: Boolean
            get() = unreadPlatonCount == 0 && alerts.isEmpty() && recentChanges.isEmpty() && latestNews.isEmpty() && notices.isEmpty() && failedMail == 0
    }

    @JvmStatic
    @JvmOverloads
    fun build(
        state: JSONObject,
        snapshot: Snapshot?,
        language: String?,
        demo: Boolean,
        today: LocalDate = LocalDate.now(),
        extraTasks: JSONArray? = null
    ): Feed {
        val lang = ApiLanguage.normalize(language)

        // 1. Platon messages (never show synthetic unread counts in demo mode)
        val rawMessages = if (demo) null else state.optJSONArray("platonMessages")
        val totalPlaton = rawMessages?.length() ?: 0
        var unreadPlaton = 0
        val unreadItems = ArrayList<PlatonItem>()
        if (rawMessages != null) {
            for (i in 0 until rawMessages.length()) {
                val obj = rawMessages.optJSONObject(i) ?: continue
                val unread = obj.optBoolean("unread")
                if (unread) {
                    unreadPlaton++
                    if (unreadItems.size < MAX_PLATON_ITEMS) {
                        unreadItems.add(
                            PlatonItem(
                                id = obj.optString("id"),
                                sender = obj.optString("sender").trim(),
                                subject = obj.optString("subject").trim().ifEmpty { obj.optString("title").trim() },
                                date = obj.optString("date").trim(),
                                unread = true
                            )
                        )
                    }
                }
            }
        }

        // 2. Actionable alerts & deadlines
        val alerts = ArrayList<AlertItem>()
        val taskSources = listOfNotNull(extraTasks ?: state.optJSONArray(StateKeys.TASKS))
        for (arr in taskSources) {
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                if (row.optBoolean("done") || !row.optBoolean("reminderEnabled", true)) continue
                val due = TaskTools.dueDate(row) ?: continue
                val days = ChronoUnit.DAYS.between(today, due)
                if (days <= TASK_WINDOW_DAYS) {
                    val title = row.optString("title").trim()
                    if (title.isEmpty()) continue
                    val subtitle = when {
                        days < 0 -> localizedDaysLabel(lang, "Zaległe", "Overdue", "Прострочено", due)
                        days == 0L -> localizedText(lang, "Termin dzisiaj", "Due today", "Сьогодні")
                        days == 1L -> localizedText(lang, "Termin jutro", "Due tomorrow", "Завтра")
                        else -> localizedText(lang, "Za $days dni · $due", "In $days days · $due", "Через $days дн. · $due")
                    }
                    val deadline = TaskTools.dueTime(row)?.let { "$subtitle · $it" } ?: subtitle
                    alerts.add(AlertItem("task", title, deadline, "tasks", days <= TASK_WINDOW_DAYS, due))
                }
            }
        }

        // Payments
        val payEntry = state.optJSONObject("studentServices")?.optJSONObject("payments")
        val servicePayments = runCatching {
            val raw = payEntry?.optJSONObject("data") ?: return@runCatching null
            val localized = raw.optJSONObject(lang)
                ?: raw.optJSONObject("pl")
                ?: raw.takeIf { it.has("installments") || it.has("accounts") }
            localized?.let { PaymentInfo.from(it) }
        }.getOrNull()
        val useServicePayments = servicePayments != null &&
            (snapshot?.payments == null || (payEntry?.optLong("fetchedAt") ?: 0L) >= state.optLong("successAt"))
        val paymentInfo = if (useServicePayments) servicePayments else snapshot?.payments
        if (paymentInfo != null && !paymentInfo.scopeMissing) {
            for (item in paymentInfo.installments) {
                if (!item.isUnpaid()) continue
                val due = runCatching { LocalDate.parse(item.deadline.take(10)) }.getOrNull() ?: continue
                val days = ChronoUnit.DAYS.between(today, due)
                if (days <= PAYMENT_WINDOW_DAYS || item.isOverdue(today)) {
                    val overdue = item.isOverdue(today) || days < 0
                    val title = item.name.trim().ifEmpty { localizedText(lang, "Płatność", "Payment", "Оплата") }
                    val subtitle = when {
                        overdue -> localizedText(lang, "Po terminie · ${item.deadline}", "Overdue · ${item.deadline}", "Прострочено · ${item.deadline}")
                        days == 0L -> localizedText(lang, "Termin dzisiaj", "Due today", "Сьогодні")
                        else -> localizedText(lang, "Termin: $due", "Due: $due", "До: $due")
                    }
                    alerts.add(AlertItem("payment", title, subtitle, "payments", true, due))
                }
            }
        }

        // Expiring/expired student IDs (real cache uses physicalCards array and mcard object; keep legacy fallback)
        val services = state.optJSONObject("studentServices")
        val seenCards = HashSet<String>()
        fun addCardAlert(cardId: String, expiryStr: String, isMobile: Boolean) {
            val dedupeKey = if (isMobile) "mcard:${cardId.ifEmpty { "latest" }}" else "card:$cardId"
            if (cardId.isNotEmpty() || isMobile) {
                if (!seenCards.add(dedupeKey)) return
            }
            val expiry = runCatching { LocalDate.parse(expiryStr.take(10)) }.getOrNull() ?: return
            val days = ChronoUnit.DAYS.between(today, expiry)
            if (days <= CARD_EXPIRY_WINDOW_DAYS) {
                val title = if (isMobile) {
                    localizedText(lang, "mLegitymacja", "Mobile student ID", "mПосвідчення")
                } else {
                    localizedText(lang, "Legitymacja studencka", "Student ID", "Студентський квиток")
                }
                val subtitle = if (days < 0) {
                    localizedText(lang, "Wygasła: $expiry", "Expired: $expiry", "Прострочено: $expiry")
                } else {
                    localizedText(lang, "Ważna do: $expiry", "Valid until: $expiry", "Дійсний до: $expiry")
                }
                alerts.add(AlertItem("card", title, subtitle, "cards", days <= 7L, expiry))
            }
        }
        val physicalCards = services?.optJSONObject("physicalCards")?.optJSONArray("data")
        if (physicalCards != null) {
            for (i in 0 until physicalCards.length()) {
                val card = physicalCards.optJSONObject(i) ?: continue
                val cardId = card.optString("id").ifEmpty { card.optString("student_number") }
                val expiryStr = card.optString("expiration_date").ifEmpty { card.optString("valid_until") }
                addCardAlert(cardId, expiryStr, isMobile = false)
            }
        }
        val mcardData = services?.optJSONObject("mcard")?.optJSONObject("data")
        if (mcardData != null) {
            val latest = mcardData.optJSONObject("latest_order")
            val mcardId = latest?.optString("id").orEmpty()
            val mcardExpiry = latest?.optString("expiration_date")?.takeIf { it.isNotBlank() }
                ?: mcardData.optString("expected_expiration_date")
            if (mcardExpiry.isNotBlank()) addCardAlert(mcardId, mcardExpiry, isMobile = true)
        }
        val cardsData = services?.optJSONObject("cards")?.optJSONObject("data")
        val cardLists = listOfNotNull(cardsData?.optJSONArray("cards"), cardsData?.optJSONArray("student_cards"))
        for (list in cardLists) {
            for (i in 0 until list.length()) {
                val card = list.optJSONObject(i) ?: continue
                val cardId = card.optString("id").ifEmpty { card.optString("serial_number") }
                val expiryStr = card.optString("expiration_date").ifEmpty { card.optString("valid_until") }
                addCardAlert(cardId, expiryStr, isMobile = false)
            }
        }

        // Exam registration deadlines
        val exams = state.optJSONObject("studentServices")?.optJSONObject("exams")?.optJSONObject("data")?.optJSONArray("exams")
        if (exams != null) {
            for (i in 0 until exams.length()) {
                val exam = exams.optJSONObject(i) ?: continue
                val dueStr = exam.optString("registration_end").take(10)
                val due = runCatching { LocalDate.parse(dueStr) }.getOrNull() ?: continue
                val days = ChronoUnit.DAYS.between(today, due)
                if (days in 0..EXAM_WINDOW_DAYS) {
                    val course = ApiLanguage.text(exam.opt("course_name"), lang).ifEmpty { exam.optString("code") }
                    if (course.isNotEmpty()) {
                        val subtitle = localizedText(lang, "Zapisy do: $due", "Registration ends: $due", "Реєстрація до: $due")
                        alerts.add(AlertItem("exam", course, subtitle, "exams", days <= 2L, due))
                    }
                }
            }
        }

        val sortedAlerts = alerts.sortedWith(compareByDescending<AlertItem> { it.urgent }.thenBy { it.sortDay }).take(MAX_ALERTS)

        // 3. Recent USOS/Platon changes
        val historyArr = state.optJSONArray("history")
        val recentChanges = ArrayList<Change>()
        if (historyArr != null) {
            for (i in 0 until historyArr.length()) {
                if (recentChanges.size >= MAX_CHANGES) break
                val raw = historyArr.optJSONObject(i) ?: continue
                runCatching { Change.from(raw) }.getOrNull()?.let(recentChanges::add)
            }
        }

        // 4. Latest university news (real cache stores localized arrays under data[lang])
        val newsItems = ArrayList<NewsItem>()
        val newsService = services?.optJSONObject("news")?.optJSONObject("data")
        val campusMatches = newsService != null &&
            (!newsService.has("campus") || CampusAffiliation.newsMatches(newsService, state))
        val newsArr = if (campusMatches) {
            newsService.optJSONArray(lang)
                ?: newsService.optJSONArray("pl")
                ?: newsService.optJSONArray("articles")
                ?: newsService.optJSONArray("items")
        } else null
        if (newsArr != null) {
            for (i in 0 until newsArr.length()) {
                if (newsItems.size >= MAX_NEWS) break
                val n = newsArr.optJSONObject(i) ?: continue
                val title = StudentExtras.plainTextIfHtml(ApiLanguage.text(n.opt("title"), lang).ifEmpty { n.optString("headline") }).trim()
                if (title.isEmpty()) continue
                val date = n.optString("date").ifEmpty { n.optString("publication_date") }.take(10)
                newsItems.add(NewsItem(title, date, n.optString("category").ifEmpty { n.optString("source") }))
            }
        } else if (snapshot != null) {
            for (a in snapshot.news.take(MAX_NEWS)) {
                val title = StudentExtras.plainTextIfHtml(a.title.ifEmpty { a.headline }).trim()
                if (title.isNotEmpty()) {
                    newsItems.add(NewsItem(title, a.publicationDate.take(10), a.author))
                }
            }
        }

        val notices = if (demo) emptyList() else UsosNotices.list(state, lang).filterNot { it.read }
        val failedMail = if (demo) 0 else UsosNotices.failedMail(state)
        val badge = if (demo) 0 else unreadPlaton + sortedAlerts.count { it.urgent } + notices.size + failedMail
        return Feed(
            unreadPlatonCount = unreadPlaton,
            totalPlatonCount = totalPlaton,
            platonMessages = unreadItems,
            alerts = sortedAlerts,
            recentChanges = recentChanges,
            latestNews = newsItems,
            badgeCount = badge, notices = notices, failedMail = failedMail
        )
    }

    private fun localizedText(lang: String, pl: String, en: String, uk: String): String = when (lang) {
        "en" -> en
        "uk" -> uk
        else -> pl
    }

    private fun localizedDaysLabel(lang: String, pl: String, en: String, uk: String, due: LocalDate): String =
        "${localizedText(lang, pl, en, uk)} · $due"
}
