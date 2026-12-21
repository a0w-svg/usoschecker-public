package pl.vistula.checker.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import pl.vistula.checker.DemoStudentServices
import pl.vistula.checker.ExternalKeyHost
import pl.vistula.checker.KeyRegistration
import pl.vistula.checker.KeyValueStore
import pl.vistula.checker.ToolServiceData
import pl.vistula.checker.SharedRepository
import pl.vistula.checker.StudentServiceLoader
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.AttendanceTracker
import pl.vistula.checker.core.GpaCalculator
import pl.vistula.checker.core.GradeSummary
import pl.vistula.checker.core.OAuth
import pl.vistula.checker.core.PlatonLinks
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.core.StudentServices
import pl.vistula.checker.core.TaskTools
import pl.vistula.checker.core.WebLinks

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountSection(
    state: JSONObject,
    repository: SharedRepository,
    preferences: KeyValueStore,
    themeMode: String,
    language: String,
    onThemeChanged: (String) -> Unit,
    onLanguageChanged: (String) -> Unit,
    onEnableDemo: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onReloadState: () -> Unit,
    onStatusMessage: (String) -> Unit,
    runAsync: (() -> Unit) -> Unit,
    syncScheduler: pl.vistula.checker.SyncScheduler? = null,
    showTitle: Boolean = true,
    onExportText: ((String, String, String) -> Boolean)? = null,
    onImportText: (() -> String?)? = null
) {
    fun t(pl: String, en: String, uk: String) = toolText(language, pl, en, uk)
    val uiScope = rememberCoroutineScope()
    val demo = state.optString("token") == "demo"
    val connected = state.optString("token").isNotEmpty() && !demo
    val pendingToken = state.optString("requestToken")
    var keyInput by remember(state.optString("key")) { mutableStateOf(state.optString("key")) }
    var secretInput by remember(state.optString("secret")) { mutableStateOf(state.optString("secret")) }
    var scopesInput by remember(state.optString("scopes")) {
        mutableStateOf(state.optString("scopes").ifEmpty { pl.vistula.checker.core.FeatureAccess.DEFAULT_SCOPES })
    }
    var pinInput by remember(pendingToken) { mutableStateOf("") }
    var showSecret by remember(state.optString("secret"), state.optString("accountSession")) { mutableStateOf(false) }
    var proxyUrlInput by remember(state.optString("proxyUrl")) { mutableStateOf(state.optString("proxyUrl")) }
    var proxyTokenInput by remember(state.optString("proxyToken")) { mutableStateOf(state.optString("proxyToken")) }
    var showProxyToken by remember(state.optString("proxyToken"), state.optString("accountSession")) { mutableStateOf(false) }
    var useExternalHost by remember(state.optString("proxyUrl"), state.optString("key")) {
        mutableStateOf(state.optString("proxyUrl").isNotEmpty() && state.optString("key").isEmpty())
    }
    var confirmDisconnect by remember(state.optString("accountSession")) { mutableStateOf(false) }
    var revokeKey by remember(confirmDisconnect) { mutableStateOf(false) }
    var emailInput by remember { mutableStateOf("") }
    val openAuthorizeUrl: () -> Unit = {
        val token = repository.read().optString("requestToken")
        check(token.isNotBlank())
        onOpenUrl(UsosClient.BASE + "services/oauth/authorize?oauth_token=" + OAuth.encode(token))
        onReloadState()
        onStatusMessage(t("Autoryzuj w przeglądarce i wklej PIN.", "Authorize in your browser and paste the PIN.", "Авторизуйтеся в браузері та вставте PIN."))
    }
    val beginLogin: (String, String, String) -> Unit = { key, secret, scopes ->
        repository.begin(key, secret, scopes)
        openAuthorizeUrl()
    }
    val beginExternalLogin: (String, String, String) -> Unit = { url, token, scopes ->
        repository.beginWithExternalHost(url, token, scopes)
        openAuthorizeUrl()
    }
    val editSession = remember(state.optString("accountSession"), state.optString("token")) { repository.editSession(state) }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showTitle) Text(t("Konto USOS i wygląd", "USOS account and appearance", "Обліковий запис USOS і вигляд"), style = MaterialTheme.typography.titleLarge)
            when {
                demo -> {
                    Text(t("Demo nie zmienia zapisanego konta ani jego danych.", "Demo leaves your saved account and its data intact.", "Демо зберігає ваш обліковий запис і його дані без змін."))
                    Button(onClick = onEnableDemo) { Text(t("Zakończ demo", "Exit demo", "Вийти з демо")) }
                }
                connected -> {
                    Text(state.optString("user"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    val details = listOf("studentNumber", "programme", "stage", "studentStatus", "email")
                        .map { state.optString(it) }.filter { it.isNotBlank() }
                    if (details.isNotEmpty()) Text(details.joinToString(" · "))
                    val activeProxyHost = ExternalKeyHost.hostLabel(state.optString("proxyUrl"))
                    if (activeProxyHost.isNotEmpty()) {
                        Text(
                            t(
                                "Zewnętrzny serwis klucza HTTPS: $activeProxyHost",
                                "External HTTPS key service: $activeProxyHost",
                                "Зовнішній HTTPS-сервіс ключа: $activeProxyHost"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.optBoolean("authorizationError")) {
                        Text(
                            t(
                                "Sesja USOS wygasła. Połącz konto ponownie.",
                                "Your USOS session has expired. Reconnect your account.",
                                "Сесія USOS завершилася. Підключіть обліковий запис знову."
                            ),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        val savedKey = state.optString("key")
                        val savedSecret = state.optString("secret")
                        val savedProxy = state.optString("proxyUrl").trim()
                        val savedProxyToken = state.optString("proxyToken").trim()
                        val savedScopes = state.optString("scopes")
                        if ((savedKey.isNotEmpty() && savedSecret.isNotEmpty()) || savedProxy.isNotEmpty()) {
                            Button(onClick = {
                                runAsync {
                                    if (savedKey.isNotEmpty() && savedSecret.isNotEmpty()) {
                                        repository.reauthorize(savedKey, savedSecret, savedScopes)
                                    } else {
                                        repository.reauthorizeWithExternalHost(savedProxy, savedProxyToken, savedScopes)
                                    }
                                    openAuthorizeUrl()
                                }
                            }) { Text(t("Połącz ponownie", "Reconnect", "Підключити знову")) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Switch(checked = state.optBoolean("enabled"), onCheckedChange = { enabled ->
                            runAsync {
                                repository.update(editSession) { it.put("enabled", enabled) }
                                syncScheduler?.schedulePeriodicSync(enabled)
                                onReloadState()
                            }
                        })
                        Text(t("Odświeżanie w tle", "Background refresh", "Фонове оновлення"))
                    }
                    OutlinedButton(onClick = { confirmDisconnect = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Text(t("Odłącz konto", "Disconnect account", "Відключити обліковий запис"))
                    }
                }
                else -> {
                    if (pendingToken.isEmpty()) {
                        Text(t("Podaj e-mail, a aplikacja sama zarejestruje klucz API w USOSapps i otworzy logowanie.",
                            "Enter your email and the app registers the API key with USOSapps and opens sign-in.",
                            "Вкажіть email, і застосунок сам зареєструє ключ API в USOSapps та відкриє вхід."))
                        OutlinedTextField(value = emailInput, onValueChange = { emailInput = it },
                            label = { Text(t("E-mail (do rejestracji klucza)", "Email (for the key registration)", "Email (для реєстрації ключа)")) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Button(enabled = emailInput.isNotBlank(), onClick = {
                            val address = emailInput.trim(); val scopes = scopesInput.trim()
                            if (!KeyRegistration.plausibleEmail(address)) {
                                onStatusMessage(t("Wpisz poprawny adres e-mail.", "Enter a valid email address.", "Введіть коректну адресу email."))
                            } else runAsync {
                                onStatusMessage(t("Rejestruję klucz w USOSapps…", "Registering the key with USOSapps…", "Реєструю ключ у USOSapps…"))
                                val keys = try {
                                    KeyRegistration.register("USOS Checker", "", address)
                                } catch (e: java.io.IOException) {
                                    val reason = (e as? KeyRegistration.Rejected)?.message ?: t(
                                        "brak połączenia z USOSapps. Skorzystaj z ręcznych kroków poniżej.",
                                        "could not reach USOSapps. Use the manual steps below.",
                                        "немає зв’язку з USOSapps. Скористайтеся ручними кроками нижче.")
                                    onStatusMessage(t("Nie udało się pobrać klucza: ", "Could not get the key: ", "Не вдалося отримати ключ: ") + reason)
                                    return@runAsync
                                }
                                // Kept in the fields so a failed sign-in start does not need a second registration.
                                uiScope.launch(Dispatchers.Main.immediate) { keyInput = keys.key; secretInput = keys.secret }
                                beginLogin(keys.key, keys.secret, scopes)
                            }
                        }) { Text(t("Pobierz klucz automatycznie", "Get the key automatically", "Отримати ключ автоматично")) }
                        Text(t("Twój e-mail trafia tylko do USOSapps Twojej uczelni, które wydaje klucz. Klucz zostaje w zaszyfrowanym magazynie na tym komputerze.",
                            "Your email goes only to your university’s USOSapps, which issues the key. The key stays in the encrypted store on this computer.",
                            "Ваша пошта надходить лише до USOSapps вашого університету, який видає ключ. Ключ лишається в зашифрованому сховищі цього комп’ютера."),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(t("Albo połącz konto własnym kluczem OAuth i kodem PIN z USOS.",
                        "Or connect with your own OAuth credentials and the PIN from USOS.", "Або підключіться власними даними OAuth і PIN-кодом USOS."))
                    OutlinedTextField(value = keyInput, onValueChange = { keyInput = it }, label = { Text("Consumer Key") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = secretInput, onValueChange = { secretInput = it }, label = { Text("Consumer Secret") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = if (showSecret) androidx.compose.ui.text.input.VisualTransformation.None
                            else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        trailingIcon = { androidx.compose.material3.TextButton(onClick = { showSecret = !showSecret }) {
                            Text(if (showSecret) t("Ukryj", "Hide", "Приховати") else t("Pokaż", "Show", "Показати"))
                        } })
                    OutlinedTextField(value = scopesInput, onValueChange = { scopesInput = it },
                        label = { Text(t("Zakresy zgody", "Permission scopes", "Дозволи доступу")) }, modifier = Modifier.fillMaxWidth(), singleLine = true); ScopePresetRow(scopesInput, language) { scopesInput = it }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = keyInput.isNotBlank() && secretInput.isNotBlank(), onClick = {
                            val key = keyInput.trim(); val secret = secretInput.trim(); val scopes = scopesInput.trim()
                            runAsync { beginLogin(key, secret, scopes) }
                        }) { Text(t("1. Rozpocznij logowanie", "1. Start sign-in", "1. Почати вхід")) }
                        FilterChip(
                            selected = useExternalHost,
                            onClick = { useExternalHost = !useExternalHost },
                            label = {
                                Text(t(
                                    "Zewnętrzny serwis klucza",
                                    "External key service",
                                    "Зовнішній сервіс ключа"
                                ))
                            }
                        )
                        OutlinedButton(onClick = onEnableDemo) { Text(t("Wypróbuj demo", "Try demo", "Спробувати демо")) }
                    }
                    if (useExternalHost) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    t(
                                        "Opcjonalny darmowy hosting klucza (np. Cloudflare Workers)",
                                        "Optional free key host (e.g. Cloudflare Workers)",
                                        "Необов’язковий безкоштовний хостинг ключа (наприклад, Cloudflare Workers)"
                                    ),
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    t(
                                        "Consumer Key i Secret pozostają wyłącznie na serwerze HTTPS. Hasło uczelniane nadal wpisujesz tylko w przeglądarce USOS, ale zewnętrzny serwis widzi tokeny sesji i odpowiedzi USOS.",
                                        "Consumer Key and Secret stay on the HTTPS worker. Your university password is still entered only in the USOS browser, though the external host sees session tokens and USOS responses.",
                                        "Consumer Key і Secret залишаються лише на HTTPS-сервері. Пароль університету все одно вводиться в браузері USOS, але зовнішній сервіс бачить токени сесії та відповіді USOS."
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = proxyUrlInput,
                                    onValueChange = { proxyUrlInput = it },
                                    label = { Text(t("Adres HTTPS serwisu (np. https://...workers.dev)", "Service HTTPS URL (e.g. https://...workers.dev)", "HTTPS-адреса сервісу (https://...workers.dev)")) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                OutlinedTextField(
                                    value = proxyTokenInput,
                                    onValueChange = { proxyTokenInput = it },
                                    label = { Text(t("Token dostępu serwisu (opcjonalny)", "Service access token (optional)", "Токен доступу сервісу (необов’язково)")) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = if (showProxyToken) androidx.compose.ui.text.input.VisualTransformation.None
                                    else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    trailingIcon = {
                                        TextButton(onClick = { showProxyToken = !showProxyToken }) {
                                            Text(if (showProxyToken) t("Ukryj", "Hide", "Приховати") else t("Pokaż", "Show", "Показати"))
                                        }
                                    }
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled = proxyUrlInput.isNotBlank(), onClick = {
                                        val url = proxyUrlInput.trim(); val token = proxyTokenInput.trim()
                                        runAsync {
                                            val probe = ExternalKeyHost.probe(url, token)
                                            onStatusMessage(when {
                                                probe.ok && probe.configured -> t(
                                                    "Serwis gotowy — klucz USOS jest skonfigurowany.",
                                                    "Service is ready — USOS key is configured.",
                                                    "Сервіс готовий — ключ USOS налаштовано."
                                                )
                                                probe.ok -> t(
                                                    "Serwis odpowiada, ale brakuje sekretów USOS_CONSUMER_KEY/SECRET.",
                                                    "Service responds, but USOS_CONSUMER_KEY/SECRET are missing.",
                                                    "Сервіс відповідає, але бракує секретів USOS_CONSUMER_KEY/SECRET."
                                                )
                                                probe.status == 401 -> t(
                                                    "Serwis odrzucił token dostępu (HTTP 401).",
                                                    "Service rejected access token (HTTP 401).",
                                                    "Сервіс відхилив токен доступу (HTTP 401)."
                                                )
                                                else -> t(
                                                    "Błąd połączenia z serwisem (HTTP ${probe.status}).",
                                                    "Service error (HTTP ${probe.status}).",
                                                    "Помилка сервісу (HTTP ${probe.status})."
                                                )
                                            })
                                        }
                                    }) { Text(t("Sprawdź połączenie", "Test connection", "Перевірити з’єднання")) }
                                    Button(enabled = proxyUrlInput.isNotBlank(), onClick = {
                                        val url = proxyUrlInput.trim(); val token = proxyTokenInput.trim(); val scopes = scopesInput.trim()
                                        runAsync { beginExternalLogin(url, token, scopes) }
                                    }) { Text(t("1. Zaloguj przez zewnętrzny serwis", "1. Sign in via external service", "1. Увійти через зовнішній сервіс")) }
                                    TextButton(onClick = { onOpenUrl("https://github.com/a0w-svg/usoschecker-public/tree/main/server/cloudflare-worker") }) {
                                        Text(t("Instrukcja Cloudflare Workers", "Cloudflare Workers guide", "Інструкція Cloudflare Workers"))
                                    }
                                }
                            }
                        }
                    }
                    if (pendingToken.isNotEmpty()) {
                        OutlinedTextField(value = pinInput, onValueChange = { pinInput = it },
                            label = { Text(t("PIN z USOS", "PIN from USOS", "PIN із USOS")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                        Button(enabled = pinInput.isNotBlank(), onClick = {
                            val pin = pinInput.trim(); pinInput = ""
                            runAsync {
                                try {
                                    repository.finish(pin)
                                    uiScope.launch(Dispatchers.Main.immediate) { secretInput = ""; showSecret = false }
                                    repository.sync(true)
                                    onStatusMessage(t("Połączono i odświeżono konto.", "Account connected and refreshed.", "Обліковий запис підключено та оновлено."))
                                } finally { onReloadState() }
                            }
                        }) { Text(t("2. Zatwierdź PIN", "2. Confirm PIN", "2. Підтвердити PIN")) }
                    }
                }
            }
        }
    }

    if (connected) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("Uprawnienia USOS", "USOS permissions", "Дозволи USOS"), style = MaterialTheme.typography.titleMedium)
                Text(
                    t(
                        "Podstawowe (zawsze aktywne): grades, studies, offline_access",
                        "Core (always enabled): grades, studies, offline_access",
                        "Основні (завжди активні): grades, studies, offline_access"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    t("Aktywne zgody: ", "Granted scopes: ", "Активні дозволи: ") + state.optString("scopes").ifEmpty { "—" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ScopePresetRow(scopesInput, language) { scopesInput = it }
                val targetScopes = pl.vistula.checker.core.FeatureAccess.withCoreScopes(scopesInput)
                val differs = StudentServices.normalizeScopes(targetScopes) != StudentServices.normalizeScopes(state.optString("scopes"))
                val savedKey = state.optString("key")
                val savedSecret = state.optString("secret")
                val savedProxy = state.optString("proxyUrl").trim()
                val savedProxyToken = state.optString("proxyToken").trim()
                if (differs && ((savedKey.isNotEmpty() && savedSecret.isNotEmpty()) || savedProxy.isNotEmpty())) {
                    Button(onClick = {
                        runAsync {
                            if (savedKey.isNotEmpty() && savedSecret.isNotEmpty()) {
                                repository.reauthorize(savedKey, savedSecret, targetScopes)
                            } else {
                                repository.reauthorizeWithExternalHost(savedProxy, savedProxyToken, targetScopes)
                            }
                            openAuthorizeUrl()
                        }
                    }) { Text(t("Zastosuj i zaloguj ponownie", "Apply and sign in again", "Застосувати та увійти знову")) }
                }
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var remindersOn by remember(preferences) { mutableStateOf(preferences.getBoolean("class_reminders_enabled", true)) }
            var leadMinutes by remember(preferences) { mutableStateOf(preferences.getLong("class_reminders_lead", 15L)) }
            Text(t("Przypomnienia o zajęciach", "Class reminders", "Нагадування про заняття"), style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Switch(checked = remindersOn, onCheckedChange = { enabled ->
                    remindersOn = enabled
                    preferences.putBoolean("class_reminders_enabled", enabled)
                    val snap = state.optJSONObject("snapshot")?.let { runCatching { Snapshot.from(it) }.getOrNull() }
                    syncScheduler?.scheduleNextReminder(snap, connected && enabled, leadMinutes.toInt())
                })
                Text(t("Powiadomienia przed zajęciami", "Notify before classes", "Сповіщати перед заняттями"))
            }
            if (remindersOn) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15L, 30L, 45L).forEach { mins ->
                    FilterChip(selected = leadMinutes == mins, onClick = {
                        leadMinutes = mins
                        preferences.putLong("class_reminders_lead", mins)
                        val snap = state.optJSONObject("snapshot")?.let { runCatching { Snapshot.from(it) }.getOrNull() }
                        syncScheduler?.scheduleNextReminder(snap, connected && remindersOn, mins.toInt())
                    }, label = { Text("$mins min") })
                }
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(t("Motyw", "Theme", "Тема"), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to t("Systemowy", "System", "Системна"), "light" to t("Jasny", "Light", "Світла"),
                    "dark" to t("Ciemny", "Dark", "Темна"), "oled" to "OLED").forEach { (mode, label) ->
                    FilterChip(selected = themeMode == mode, onClick = { onThemeChanged(mode) }, label = { Text(label) })
                }
            }
            Text(t("Język interfejsu i danych", "Interface and data language", "Мова інтерфейсу та даних"), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("pl" to "Polski", "en" to "English", "uk" to "Українська").forEach { (tag, label) ->
                    FilterChip(selected = language == tag, onClick = { onLanguageChanged(tag) }, label = { Text(label) })
                }
            }
        }
    }

    if (pl.vistula.checker.core.AccountRole.lecturer(state)) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExperimentalLecturerWritesSettingRow(state, preferences, language, onReloadState)
            }
        }
    }

    if (onExportText != null || onImportText != null) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("Kopia danych nauki (bez sekretów)", "Study data backup (no secrets)", "Резервна копія даних навчання (без секретів)"), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onExportText != null) {
                        OutlinedButton(onClick = {
                            val tasksCopy = state.optJSONArray("tasks")?.let { JSONArray(it.toString()) }
                            val attendanceRaw = preferences.getString("attendance_data", "{}")
                            val attendanceObj = runCatching { JSONObject(attendanceRaw) }.getOrDefault(JSONObject())
                            val favs = runCatching {
                                val arr = JSONArray(preferences.getString("api_catalog_favorites", "[]").ifBlank { "[]" })
                                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                            }.getOrDefault(emptyList())
                            val json = pl.vistula.checker.core.StudyDataBackup.exportJson(tasksCopy, attendanceObj, favs)
                            if (onExportText("vistula-study-backup.json", "application/json", json)) {
                                onStatusMessage(t("Wyeksportowano kopię danych nauki.", "Study data backup exported.", "Резервну копію даних навчання експортовано."))
                            }
                        }) { Text(t("Eksportuj dane", "Export data", "Експортувати дані")) }
                    }
                    if (onImportText != null) {
                        val importSession = remember(repository, state.optString("accountSession"), state.optString("token")) {
                            repository.editSession(state)
                        }
                        OutlinedButton(onClick = {
                            val raw = onImportText() ?: return@OutlinedButton
                            runAsync {
                                val payload = pl.vistula.checker.core.StudyDataBackup.parseImport(raw)
                                repository.update(importSession) { s -> s.put("tasks", payload.tasks) }
                                val snap = repository.read().optJSONObject("snapshot")?.let { runCatching { Snapshot.from(it) }.getOrNull() }
                                val reconciled = AttendanceTracker.reconcile(payload.attendance, snap)
                                preferences.putString("attendance_data", reconciled.toString())
                                val favArr = JSONArray()
                                payload.apiFavorites.forEach(favArr::put)
                                preferences.putString("api_catalog_favorites", favArr.toString())
                                onStatusMessage(t("Zaimportowano dane nauki.", "Study data imported.", "Дані навчання імпортовано."))
                            }
                        }) { Text(t("Importuj dane", "Import data", "Імпортувати дані")) }
                    }
                }
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onOpenUrl("https://github.com/Kaydjen") }) {
                Text(t("Współautor designu: Kaydjen", "Design co-author: Kaydjen", "Співавтор дизайну: Kaydjen"))
            }
        }
    }
    }
    if (confirmDisconnect) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmDisconnect = false },
        title = { Text(t("Odłączyć konto?", "Disconnect account?", "Відключити обліковий запис?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(t("Usunie to lokalne dane konta z tego urządzenia.", "This removes local account data from this device.", "Це видалить локальні дані облікового запису з цього пристрою."))
                if (state.optString("key").isNotEmpty() && state.optString("secret").isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Switch(checked = revokeKey, onCheckedChange = { revokeKey = it })
                        Text(t("Odwołaj też mój klucz API w USOSapps (dostaniesz e-mail z potwierdzeniem)",
                            "Also revoke my API key at USOSapps (you will get a confirmation email)",
                            "Також відкликати мій ключ API в USOSapps (надійде лист із підтвердженням)"))
                    }
                }
            }
        },
        confirmButton = { Button(onClick = {
            val revokable = if (revokeKey) state.optString("key") to state.optString("secret") else null
            confirmDisconnect = false
            runAsync {
                repository.disconnect()
                syncScheduler?.schedulePeriodicSync(false)
                syncScheduler?.scheduleNextReminder(null, false, 15)
                uiScope.launch(Dispatchers.Main.immediate) { secretInput = ""; pinInput = "" }
                onReloadState()
                if (revokable != null) onStatusMessage(
                    try {
                        if (KeyRegistration.revoke(revokable.first, revokable.second))
                            t("Sprawdź skrzynkę e-mail: USOSapps przysłał link do potwierdzenia odwołania klucza.",
                                "Check your mailbox: USOSapps sent a link to confirm revoking the key.",
                                "Перевірте пошту: USOSapps надіслав посилання для підтвердження відкликання ключа.")
                        else t("USOSapps nie zna już tego klucza — pewnie został odwołany.",
                            "USOSapps no longer knows this key — it was probably already revoked.",
                            "USOSapps більше не знає цього ключа — ймовірно, його вже відкликано.")
                    } catch (e: java.io.IOException) {
                        t("Nie udało się odwołać klucza. Zrób to ręcznie na stronie USOSapps Developers.",
                            "Could not revoke the key. Do it manually on the USOSapps Developers page.",
                            "Не вдалося відкликати ключ. Зробіть це вручну на сторінці USOSapps Developers.")
                    }
                )
            }
        }) { Text(t("Odłącz", "Disconnect", "Відключити")) } },
        dismissButton = { OutlinedButton(onClick = { confirmDisconnect = false }) { Text(t("Anuluj", "Cancel", "Скасувати")) } }
    )
}

@Composable
fun GpaSimulatorSection(snapshot: Snapshot?, language: String = "pl", showTitle: Boolean = true) {
    fun t(pl: String, en: String, uk: String) = toolText(language, pl, en, uk)
    val summary = remember(snapshot) {
        if (snapshot == null) GradeSummary.of(emptyList()) else GpaCalculator.calculate(snapshot.records.values)
    }
    val currentGpa = if (summary.ectsAverage.isNaN()) (if (summary.average.isNaN()) 0.0 else summary.average) else summary.ectsAverage
    val currentEcts = if (summary.totalEcts > 0) summary.totalEcts else summary.numeric * 4.0
    var targetGpa by remember { mutableDoubleStateOf(GpaCalculator.SCHOLARSHIP_THRESHOLD) }
    var remainingEcts by remember { mutableDoubleStateOf(15.0) }
    val sim = pl.vistula.checker.core.ApiLanguage.`in`(language) { GpaCalculator.simulate(currentGpa, currentEcts, targetGpa, remainingEcts) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showTitle) Text(t("Symulator GPA i stypendium", "GPA and scholarship simulator", "Симулятор GPA та стипендії"), style = MaterialTheme.typography.titleLarge)
            Text(
                text = String.format(
                    Locale.forLanguageTag(language),
                    t("Obecna średnia ważona: %s (ECTS: %.1f)", "Current weighted average: %s (ECTS: %.1f)", "Поточний середньозважений бал: %s (ECTS: %.1f)"),
                    if (currentGpa > 0) String.format(Locale.forLanguageTag(language), "%.2f", currentGpa) else "—",
                    currentEcts
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(pl.vistula.checker.core.ApiLanguage.`in`(language) { GpaCalculator.scholarshipStatus(if (currentGpa > 0) currentGpa else Double.NaN) }, style = MaterialTheme.typography.bodyMedium)
            Text(pl.vistula.checker.core.ApiLanguage.`in`(language) { GpaCalculator.honorsStatus(if (currentGpa > 0) currentGpa else Double.NaN) }, style = MaterialTheme.typography.bodyMedium)

            Text(
                String.format(Locale.forLanguageTag(language), t("Docelowa średnia: %.2f", "Target average: %.2f", "Бажаний середній бал: %.2f"), targetGpa),
                style = MaterialTheme.typography.labelMedium
            )
            Slider(
                value = targetGpa.toFloat(),
                onValueChange = { targetGpa = it.toDouble() },
                valueRange = 3.0f..5.0f
            )
            Text(
                String.format(Locale.forLanguageTag(language), t("Pozostałe punkty ECTS: %.0f", "Remaining ECTS credits: %.0f", "Залишок кредитів ECTS: %.0f"), remainingEcts),
                style = MaterialTheme.typography.labelMedium
            )
            Slider(
                value = remainingEcts.toFloat(),
                onValueChange = { remainingEcts = it.toInt().toDouble() },
                valueRange = 1f..60f
            )
            Text(
                text = sim.statusMessage,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (sim.achievable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TasksSection(
    state: JSONObject, repository: SharedRepository, language: String,
    onReloadState: () -> Unit, runAsync: (() -> Unit) -> Unit,
    showTitle: Boolean = true
) {
    fun t(pl: String, en: String, uk: String) = toolText(language, pl, en, uk)
    val uiScope = rememberCoroutineScope()
    var titleInput by remember { mutableStateOf("") }
    var courseInput by remember { mutableStateOf("") }
    var dueInput by remember { mutableStateOf(LocalDate.now(UsosClient.ZONE).plusDays(7).toString()) }
    var filter by remember { mutableStateOf("open") }
    var sortOrder by remember { mutableStateOf("due") }
    var searchQuery by remember { mutableStateOf("") }
    var editTarget by remember { mutableStateOf<JSONObject?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editCourse by remember { mutableStateOf("") }
    var editDue by remember { mutableStateOf("") }
    var editNotes by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<JSONObject?>(null) }
    val dueValid = dueInput.isBlank() || runCatching { LocalDate.parse(dueInput) }.isSuccess
    val sorted = TaskTools.sorted(state.optJSONArray("tasks"), sortOrder)
        .filter { TaskTools.matches(it, filter, searchQuery, LocalDate.now(UsosClient.ZONE)) }
    val session = remember(repository, state.optString("accountSession"), state.optString("token")) {
        repository.editSession(state)
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showTitle) Text(t("Zadania i terminy", "Tasks and deadlines", "Завдання та терміни"), style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("open" to t("Do zrobienia", "To do", "До виконання"), "overdue" to t("Po terminie", "Overdue", "Прострочені"),
                    "done" to t("Ukończone", "Completed", "Виконані"), "all" to t("Wszystkie", "All", "Усі")).forEach { (id, label) ->
                    FilterChip(selected = filter == id, onClick = { filter = id }, label = { Text(label) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("due" to t("Termin", "Due date", "Термін"), "priority" to t("Priorytet", "Priority", "Пріоритет"),
                    "title" to t("Nazwa", "Title", "Назва")).forEach { (id, label) ->
                    FilterChip(selected = sortOrder == id, onClick = { sortOrder = id }, label = { Text(label) })
                }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                label = { Text(t("Szukaj zadań…", "Search tasks…", "Пошук завдань…")) },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(value = titleInput, onValueChange = { titleInput = it }, singleLine = true,
                label = { Text(t("Nowe zadanie", "New task", "Нове завдання")) }, modifier = Modifier.fillMaxWidth(), isError = titleInput.length > 200)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = courseInput, onValueChange = { courseInput = it }, singleLine = true,
                    label = { Text(t("Przedmiot", "Course", "Предмет")) }, modifier = Modifier.weight(1f), isError = courseInput.length > 200)
                OutlinedTextField(value = dueInput, onValueChange = { dueInput = it }, singleLine = true,
                    label = { Text(t("Termin (YYYY-MM-DD)", "Due date (YYYY-MM-DD)", "Термін (YYYY-MM-DD)")) }, modifier = Modifier.weight(1f), isError = !dueValid)
            }
            Button(enabled = titleInput.isNotBlank() && titleInput.length <= 200 && courseInput.length <= 200 && dueValid, onClick = {
                val title = titleInput; val course = courseInput; val due = dueInput
                runAsync {
                    repository.update(session) { it.put("tasks", pl.vistula.checker.DesktopTaskActions.create(it.optJSONArray("tasks"), title, course, due)) }
                    uiScope.launch(Dispatchers.Main.immediate) { if (titleInput == title) titleInput = "" }
                    onReloadState()
                }
            }) { Text(t("Dodaj", "Add", "Додати")) }
            if (sorted.isEmpty()) Text(t("Brak zadań w wybranym widoku.", "No tasks in this view.", "У цьому перегляді немає завдань."))
            for (task in sorted) {
                val isDone = task.optBoolean("done")
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        task.optString("title"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            textDecoration = if (isDone) androidx.compose.ui.text.style.TextDecoration.LineThrough else androidx.compose.ui.text.style.TextDecoration.None
                        ),
                        color = if (isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                    Text(listOf(task.optString("course"), task.optString("due")).filter { it.isNotBlank() }.joinToString(" · "))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { runAsync {
                            repository.update(session) { it.put("tasks", pl.vistula.checker.DesktopTaskActions.toggle(it.optJSONArray("tasks"), task)) }
                            onReloadState()
                        } }) { Text(if (isDone) t("Cofnij", "Reopen", "Поновити") else t("Gotowe", "Complete", "Виконано")) }
                        OutlinedButton(onClick = {
                            editTitle = task.optString("title")
                            editCourse = task.optString("course")
                            editDue = task.optString("due")
                            editNotes = task.optString("notes")
                            editTarget = task
                        }) { Text(t("Edytuj", "Edit", "Редагувати")) }
                        OutlinedButton(
                            onClick = { deleteTarget = task },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
                        ) { Text(t("Usuń", "Delete", "Видалити")) }
                    }
                }
            }
        }
    }
    editTarget?.let { task ->
        val editDueValid = editDue.isBlank() || runCatching { LocalDate.parse(editDue.trim()) }.isSuccess
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text(t("Edytuj zadanie", "Edit task", "Редагувати завдання")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, singleLine = true,
                        label = { Text(t("Tytuł", "Title", "Назва")) }, isError = editTitle.isBlank() || editTitle.length > 200)
                    OutlinedTextField(value = editCourse, onValueChange = { editCourse = it }, singleLine = true,
                        label = { Text(t("Przedmiot", "Course", "Предмет")) }, isError = editCourse.length > 200)
                    OutlinedTextField(value = editDue, onValueChange = { editDue = it }, singleLine = true,
                        label = { Text(t("Termin (YYYY-MM-DD)", "Due date (YYYY-MM-DD)", "Термін (YYYY-MM-DD)")) }, isError = !editDueValid)
                    OutlinedTextField(value = editNotes, onValueChange = { editNotes = it }, maxLines = 3,
                        label = { Text(t("Notatki", "Notes", "Нотатки")) })
                }
            },
            confirmButton = {
                Button(
                    enabled = editTitle.isNotBlank() && editTitle.length <= 200 && editCourse.length <= 200 && editDueValid,
                    onClick = {
                        val tVal = editTitle; val cVal = editCourse; val dVal = editDue; val nVal = editNotes
                        editTarget = null
                        runAsync {
                            repository.update(session) {
                                it.put("tasks", pl.vistula.checker.DesktopTaskActions.update(it.optJSONArray("tasks"), task, tVal, cVal, dVal, nVal))
                            }
                            onReloadState()
                        }
                    }
                ) { Text(t("Zapisz", "Save", "Зберегти")) }
            },
            dismissButton = { OutlinedButton(onClick = { editTarget = null }) { Text(t("Anuluj", "Cancel", "Скасувати")) } }
        )
    }
    deleteTarget?.let { task -> androidx.compose.material3.AlertDialog(
        onDismissRequest = { deleteTarget = null }, title = { Text(t("Usunąć zadanie?", "Delete task?", "Видалити завдання?")) },
        text = { Text(task.optString("title")) }, confirmButton = {
            Button(onClick = { deleteTarget = null; runAsync {
                repository.update(session) { it.put("tasks", pl.vistula.checker.DesktopTaskActions.delete(it.optJSONArray("tasks"), task)) }
                onReloadState()
            } }) { Text(t("Usuń", "Delete", "Видалити")) }
        }, dismissButton = { OutlinedButton(onClick = { deleteTarget = null }) { Text(t("Anuluj", "Cancel", "Скасувати")) } }
    ) }
}

@Composable
fun AttendanceSection(
    snapshot: Snapshot?,
    preferences: KeyValueStore,
    strings: UiStrings = UiStrings.PL,
    onStatusMessage: (String) -> Unit = {},
    showTitle: Boolean = true
) {
    val uiScope = rememberCoroutineScope()
    var savedJson by remember(snapshot) {
        val raw = preferences.getString("attendance_data", "{}")
        val parsed = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
        mutableStateOf(AttendanceTracker.reconcile(parsed, snapshot))
    }
    var statusFilter by remember { mutableStateOf("all") }
    var termFilter by remember { mutableStateOf("all") }
    var typeFilter by remember { mutableStateOf("all") }
    var searchQuery by remember { mutableStateOf("") }
    val allKeys = savedJson.keys().asSequence().toList().sorted()
    val terms = allKeys.mapNotNull { savedJson.optJSONObject(it)?.optString("term")?.takeIf(String::isNotBlank) }.distinct().sortedDescending()
    val types = allKeys.mapNotNull { savedJson.optJSONObject(it)?.optString("classType")?.takeIf(String::isNotBlank) }.distinct().sorted()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showTitle) Text("${strings.sectionAttendance} (limit: ${AttendanceTracker.LIMIT})", style = MaterialTheme.typography.titleLarge)
            if (allKeys.isNotEmpty()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    label = { Text(toolText(strings.languageCode, "Szukaj przedmiotu…", "Search course…", "Пошук предмета…")) },
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "all" to toolText(strings.languageCode, "Wszystkie", "All", "Усі"),
                        "warning" to strings.attendanceWarning,
                        "exceeded" to strings.attendanceExceeded
                    ).forEach { (id, label) ->
                        FilterChip(selected = statusFilter == id, onClick = { statusFilter = id }, label = { Text(label) })
                    }
                }
                if (terms.size > 1) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = termFilter == "all", onClick = { termFilter = "all" },
                            label = { Text(toolText(strings.languageCode, "Wszystkie semestry", "All terms", "Усі семестри")) })
                        terms.forEach { termId ->
                            FilterChip(selected = termFilter == termId, onClick = { termFilter = termId }, label = { Text(termId) })
                        }
                    }
                }
                if (types.size > 1) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = typeFilter == "all", onClick = { typeFilter = "all" },
                            label = { Text(toolText(strings.languageCode, "Wszystkie formy", "All types", "Усі типи")) })
                        types.forEach { tId ->
                            FilterChip(selected = typeFilter == tId, onClick = { typeFilter = tId }, label = { Text(tId) })
                        }
                    }
                }
            }
            val keys = allKeys.filter { key ->
                val entry = savedJson.optJSONObject(key) ?: return@filter false
                val count = entry.optInt("absences", 0)
                val limit = entry.optInt("limit", AttendanceTracker.LIMIT).coerceAtLeast(1)
                val name = entry.optString("name", key)
                val classType = entry.optString("classType")
                val term = entry.optString("term")
                val statusOk = when (statusFilter) {
                    "warning" -> AttendanceTracker.warning(count, limit)
                    "exceeded" -> AttendanceTracker.exceeded(count, limit)
                    else -> true
                }
                val termOk = termFilter == "all" || term == termFilter
                val typeOk = typeFilter == "all" || classType == typeFilter
                val queryOk = searchQuery.isBlank() || name.contains(searchQuery.trim(), ignoreCase = true) || classType.contains(searchQuery.trim(), ignoreCase = true)
                statusOk && termOk && typeOk && queryOk
            }
            if (keys.isEmpty()) {
                Text(toolText(strings.languageCode, "Brak zajęć w wybranym widoku.", "No classes matching the selected filters.", "Немає занять за обраними фільтрами."), style = MaterialTheme.typography.bodyMedium)
            } else {
                keys.forEach { key ->
                    val entry = savedJson.optJSONObject(key) ?: return@forEach
                    val count = entry.optInt("absences", 0)
                    val limit = entry.optInt("limit", AttendanceTracker.LIMIT).coerceAtLeast(1)
                    val name = entry.optString("name", key)
                    val classType = entry.optString("classType")
                    val term = entry.optString("term")
                    val isExceeded = AttendanceTracker.exceeded(count, limit)
                    val isWarning = AttendanceTracker.warning(count, limit)
                    val statusColor = when {
                        isExceeded -> MaterialTheme.colorScheme.error
                        isWarning -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.primary
                    }
                    val statusContainer = when {
                        isExceeded -> MaterialTheme.colorScheme.errorContainer
                        isWarning -> MaterialTheme.colorScheme.tertiaryContainer
                        else -> MaterialTheme.colorScheme.primaryContainer
                    }
                    val statusOnContainer = when {
                        isExceeded -> MaterialTheme.colorScheme.onErrorContainer
                        isWarning -> MaterialTheme.colorScheme.onTertiaryContainer
                        else -> MaterialTheme.colorScheme.onPrimaryContainer
                    }
                    val statusLabel = when {
                        isExceeded -> "${strings.attendanceExceeded} ($count/$limit)"
                        isWarning -> "${strings.attendanceWarning} ($count/$limit)"
                        else -> "${strings.attendanceOk} ($count/$limit)"
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleMedium)
                                val meta = listOfNotNull(
                                    classType.takeIf { it.isNotEmpty() },
                                    term.takeIf { it.isNotEmpty() }
                                ).joinToString(" · ")
                                if (meta.isNotEmpty()) {
                                    Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    color = statusContainer,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = statusLabel,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = statusOnContainer
                                    )
                                }
                                OutlinedButton(
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).semantics {
                                        contentDescription = toolText(strings.languageCode, "Zmniejsz nieobecności: $name", "Decrease absences: $name", "Зменшити пропуски: $name")
                                    },
                                    onClick = {
                                        val next = JSONObject(savedJson.toString())
                                        next.getJSONObject(key).put("absences", (count - 1).coerceAtLeast(0))
                                        val raw = next.toString()
                                        savedJson = next
                                        uiScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                            try {
                                                preferences.putString("attendance_data", raw)
                                            } catch (e: Exception) {
                                                uiScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                                                    onStatusMessage(pl.vistula.checker.core.SyncProgress.error(e, strings.languageCode))
                                                }
                                            }
                                        }
                                    }
                                ) { Text("−", style = MaterialTheme.typography.titleMedium) }
                                OutlinedButton(
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).semantics {
                                        contentDescription = toolText(strings.languageCode, "Zwiększ nieobecności: $name", "Increase absences: $name", "Збільшити пропуски: $name")
                                    },
                                    onClick = {
                                        val next = JSONObject(savedJson.toString())
                                        next.getJSONObject(key).put("absences", count + 1)
                                        val raw = next.toString()
                                        savedJson = next
                                        uiScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                            try {
                                                preferences.putString("attendance_data", raw)
                                            } catch (e: Exception) {
                                                uiScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                                                    onStatusMessage(pl.vistula.checker.core.SyncProgress.error(e, strings.languageCode))
                                                }
                                            }
                                        }
                                    }
                                ) { Text("+", style = MaterialTheme.typography.titleMedium) }
                            }
                        }
                        LinearProgressIndicator(
                            progress = { (count.toFloat() / limit.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = statusColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaymentsAndServicesSection(
    state: JSONObject,
    snapshot: Snapshot?,
    language: String = "pl",
    repository: SharedRepository,
    onOpenUrl: (String) -> Unit,
    onReloadState: () -> Unit,
    onStatusMessage: (String) -> Unit,
    runAsync: ((() -> Unit) -> Unit),
    section: String = "services",
    showTitle: Boolean = true
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val uiScope = rememberCoroutineScope()
    fun t(pl: String, en: String, uk: String) = toolText(language, pl, en, uk)
    val live = state.optString("token").isNotEmpty() && state.optString("token") != "demo" && !state.optBoolean("authorizationError")
    val payments = ToolReadModels.payments(state, snapshot, language)
    var remittanceDetail by remember(state.optString("accountSession")) { mutableStateOf<JSONObject?>(null) }
    var documentDetail by remember(state.optString("accountSession")) { mutableStateOf<StudentServices.Document?>(null) }
    fun loadRemittance(id: String) {
        if (state.optString("token") == "demo") remittanceDetail = DemoStudentServices.demoRemittanceDetail(id)
        else runAsync {
            val creds = repository.read()
            check(SharedRepository.sameAccount(state, creds))
            val detail = ToolServiceData.fetchRemittanceDetail(UsosClient(creds), id)
            check(SharedRepository.sameAccount(creds, repository.read()))
            uiScope.launch(Dispatchers.Main.immediate) { remittanceDetail = detail }
        }
    }
    LaunchedEffect(section, state.optString("accountSession"), live) {
        if (!live) return@LaunchedEffect
        val svc = state.optJSONObject("studentServices")
        val scopes = state.optString("scopes")
        val toFetch = mutableListOf<String>()
        if ((section == "services" || section == "payments") && StudentServices.hasScope(scopes, "payments") &&
            (svc?.optJSONObject("payments")?.optLong("attemptAt") ?: 0L) == 0L && snapshot?.payments == null) {
            toFetch.add("payments")
        }
        if ((section == "services" || section == "payments") && StudentServices.hasScope(scopes, "payments") &&
            (svc?.optJSONObject("remittances")?.optLong("attemptAt") ?: 0L) == 0L) {
            toFetch.add("remittances")
        }
        if ((section == "services" || section == "cards") && StudentServices.hasScope(scopes, "cards") &&
            (svc?.optJSONObject("mcard")?.optLong("attemptAt") ?: 0L) == 0L) {
            toFetch.add("cards")
        }
        if ((section == "services" || section == "documents") && StudentServices.hasScope(scopes, "adm_documents") &&
            (svc?.optJSONObject("documents")?.optLong("attemptAt") ?: 0L) == 0L) {
            toFetch.add("documents")
        }
        if (toFetch.isNotEmpty()) {
            runAsync {
                for (sec in toFetch) runCatching { StudentServiceLoader.refresh(repository, sec, language = language) }
                onReloadState()
            }
        }
    }

    remittanceDetail?.let { rem ->
        VistulaCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(StudentServices.localized(rem.opt("description"), language).ifEmpty { t("Szczegóły wpłaty / zwrotu", "Remittance details", "Деталі платежу / повернення") }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                OutlinedButton(onClick = { remittanceDetail = null }) { Text(t("Zamknij", "Close", "Закрити")) }
            }
            val cur = pl.vistula.checker.core.PaymentAmounts.currencyCode(rem.opt("currency"))
            Text(pl.vistula.checker.core.PaymentAmounts.format(rem.opt("amount"), cur, language), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold)
            val lines = mutableListOf<String>()
            val d = StudentServices.text(rem, "date")
            if (d.isNotEmpty()) lines.add(t("Data: ", "Date: ", "Дата: ") + d)
            if (rem.has("is_settled") && !rem.isNull("is_settled")) {
                lines.add(if (rem.optBoolean("is_settled")) t("Rozliczona", "Settled", "Розраховано") else t("Nierozliczona", "Not settled", "Не розраховано"))
            }
            if (rem.has("remaining") && !rem.isNull("remaining")) {
                lines.add(t("Pozostało: ", "Remaining: ", "Залишилось: ") + pl.vistula.checker.core.PaymentAmounts.format(rem.opt("remaining"), cur, language))
            }
            val st = StudentServices.text(rem, "status")
            if (st.isNotEmpty()) lines.add(t("Status: ", "Status: ", "Статус: ") + st)
            val fac = StudentServices.localized(rem.opt("faculty_name"), language)
            if (fac.isNotEmpty()) lines.add(t("Wydział: ", "Faculty: ", "Факультет: ") + fac)
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }

    documentDetail?.let { doc ->
        VistulaCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(doc.name.ifEmpty { t("Dokument", "Document", "Документ") }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                OutlinedButton(onClick = { documentDetail = null }) { Text(t("Zamknij", "Close", "Закрити")) }
            }
            if (doc.typeName.isNotEmpty()) Text(t("Typ: ", "Type: ", "Тип: ") + doc.typeName, style = MaterialTheme.typography.bodyMedium)
            if (doc.status.isNotEmpty()) Text(t("Status: ", "Status: ", "Статус: ") + doc.status, style = MaterialTheme.typography.bodyMedium)
            if (doc.published.isNotEmpty()) Text(t("Data wystawienia: ", "Published: ", "Дата видачі: ") + doc.published, style = MaterialTheme.typography.bodySmall)
            if (doc.delivered.isNotEmpty()) Text(t("Data doręczenia: ", "Delivered: ", "Дата вручення: ") + doc.delivered, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (section == "services" || section == "payments") VistulaCard {
        if (showTitle) Text(t("Płatności i subkonta USOS", "USOS payments and accounts", "Платежі та рахунки USOS"), style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = live && StudentServices.hasScope(state.optString("scopes"), "payments"), onClick = {
                runAsync { StudentServiceLoader.refresh(repository, "payments"); onReloadState() }
            }) { Text(t("Odśwież płatności", "Refresh payments", "Оновити платежі")) }
            OutlinedButton(enabled = live && StudentServices.hasScope(state.optString("scopes"), "payments"), onClick = {
                runAsync { StudentServiceLoader.refresh(repository, "remittances"); onReloadState() }
            }) { Text(t("Odśwież historię wpłat", "Refresh history", "Оновити історію")) }
        }
        val paymentEntry = state.optJSONObject("studentServices")?.optJSONObject("payments")
        ServiceStatusBanner(paymentEntry, language, requiredScope = "payments", grantedScopes = state.optString("scopes"))
        if (payments == null) {
            Text(t("Brak danych o płatnościach. Zsynchronizuj konto.", "No payment data. Refresh your account.", "Немає даних про платежі. Оновіть обліковий запис."), style = MaterialTheme.typography.bodyMedium)
        } else {
            if (payments.installments.isNotEmpty()) {
                Text(
                    text = t("Do zapłaty: ", "Total due: ", "До сплати: ") + pl.vistula.checker.core.PaymentAmounts.unpaid(payments, language),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = if (payments.hasOverdue()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
            }
            if (payments.statusNotice.isNotEmpty()) {
                Text(payments.statusNotice, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
            }
            payments.accounts.forEach { acc ->
                val formattedIban = pl.vistula.checker.core.PaymentAmounts.formatIban(acc.bankAccountNumber)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${acc.name}: $formattedIban · ${pl.vistula.checker.core.PaymentAmounts.format(acc.balance, acc.currency, language)}",
                        style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    if (acc.bankAccountNumber.isNotBlank()) {
                        TextButton(onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(acc.bankAccountNumber.replace(Regex("\\s+"), "")))
                            onStatusMessage(t("Skopiowano numer konta", "Account number copied", "Номер рахунку скопійовано"))
                        }) { Text(t("Kopiuj", "Copy", "Копіювати")) }
                    }
                }
            }
            if (payments.hasUnknownSettlement()) Text(t("Nie można ustalić rozliczenia wszystkich pozycji. Sprawdź saldo w USOSweb.", "Settlement is not known for every item. Check your balance in USOSweb.", "Статус оплати деяких позицій невідомий. Перевірте баланс у USOSweb."))
            payments.installments.forEach { inst ->
                val statusLabel = when {
                    inst.isPaid() -> t("Opłacona", "Paid", "Оплачено")
                    inst.isCancelled() -> t("Anulowana", "Cancelled", "Скасовано")
                    inst.isOverdue() -> t("Po terminie", "Overdue", "Прострочено")
                    inst.isSettlementUnknown() -> t("Rozliczenie nieznane", "Settlement unknown", "Статус оплати невідомий")
                    else -> inst.status.ifEmpty { t("Do zapłaty", "To pay", "До сплати") }
                }
                val statusColor = when {
                    inst.isPaid() -> MaterialTheme.colorScheme.onSurface
                    inst.isCancelled() -> MaterialTheme.colorScheme.onSurfaceVariant
                    inst.isOverdue() -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.tertiary
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(inst.name, style = MaterialTheme.typography.titleMedium)
                        Text("${inst.deadline.ifEmpty { "—" }} · $statusLabel", style = MaterialTheme.typography.bodyMedium, color = statusColor)
                    }
                    Text(
                        pl.vistula.checker.core.PaymentAmounts.format(inst.amount, inst.currency, language),
                        style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            val remittancesEntry = state.optJSONObject("studentServices")?.optJSONObject("remittances")
            val remittances = remittancesEntry?.optJSONObject("data")?.optJSONArray("items")
            if (remittances != null && remittances.length() > 0) {
                Spacer(Modifier.height(8.dp))
                Text(t("Historia wpłat i zwrotów", "Payment history and remittances", "Історія платежів та повернень"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                for (i in 0 until remittances.length()) {
                    val rem = remittances.optJSONObject(i) ?: continue
                    val remId = StudentServices.text(rem, "id")
                    val cur = pl.vistula.checker.core.PaymentAmounts.currencyCode(rem.opt("currency"))
                    val desc = StudentServices.localized(rem.opt("description"), language).ifEmpty { remId }
                    val settledLabel = if (rem.has("is_settled") && !rem.isNull("is_settled")) {
                        if (rem.optBoolean("is_settled")) t("Rozliczona", "Settled", "Розраховано") else t("Nierozliczona", "Not settled", "Не розраховано")
                    } else StudentServices.text(rem, "status")
                    val sub = listOf(
                        StudentServices.text(rem, "date"),
                        settledLabel
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = remId.isNotEmpty()) { loadRemittance(remId) }.padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(desc, style = MaterialTheme.typography.bodyLarge)
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            pl.vistula.checker.core.PaymentAmounts.format(rem.opt("amount"), cur, language),
                            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    val services = state.optJSONObject("studentServices")
    if (section != "payments") Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val cardTitle = when (section) {
                "cards" -> t("Legitymacja studencka", "Student ID", "Студентський квиток")
                "documents" -> t("Dokumenty administracyjne", "Administrative documents", "Адміністративні документи")
                else -> t("Legitymacje i dokumenty", "Student cards and documents", "Посвідчення та документи")
            }
            val targetPairs = when (section) {
                "cards" -> listOf("cards" to "cards")
                "documents" -> listOf("documents" to "adm_documents")
                else -> listOf("cards" to "cards", "documents" to "adm_documents")
            }
            val bannerKeys = when (section) {
                "cards" -> listOf("mcard" to "cards", "physicalCards" to "cards")
                "documents" -> listOf("documents" to "adm_documents")
                else -> listOf("mcard" to "cards", "physicalCards" to "cards", "documents" to "adm_documents")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(cardTitle, style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = live && targetPairs.any { StudentServices.hasScope(state.optString("scopes"), it.second) },
                        onClick = {
                            runAsync {
                                try {
                                    for ((sec, consent) in targetPairs) {
                                        if (StudentServices.hasScope(state.optString("scopes"), consent)) StudentServiceLoader.refresh(repository, sec)
                                    }
                                    onReloadState()
                                    val entries = repository.read().optJSONObject("studentServices")
                                    val failure = bannerKeys.mapNotNull { entries?.optJSONObject(it.first) }.firstOrNull { it.optString("error").isNotEmpty() }
                                    onStatusMessage(if (failure != null) pl.vistula.checker.core.SyncProgress.cachedError(failure, language) else t("Odświeżono dane z USOS.", "Data refreshed from USOS.", "Дані оновлено з USOS."))
                                } catch (e: Exception) {
                                    onStatusMessage(pl.vistula.checker.core.SyncProgress.error(e, language))
                                }
                            }
                        }
                    ) {
                        Text(t("Pobierz z USOS", "Load from USOS", "Завантажити з USOS"))
                    }
                }
            }
            for ((key, scope) in bannerKeys) {
                val entry = services?.optJSONObject(key)
                ServiceStatusBanner(entry, language, requiredScope = scope, grantedScopes = state.optString("scopes"))
            }
            if (section != "documents") {
                Text(t("Karty fizyczne", "Physical cards", "Фізичні картки"), style = MaterialTheme.typography.titleMedium)
                val cards = services?.optJSONObject("physicalCards")?.optJSONArray("data")
                val cardEntry = services?.optJSONObject("physicalCards")
                val fetchedAt = cardEntry?.optLong("fetchedAt") ?: 0L
                if (fetchedAt > 0) {
                    val timestamp = java.time.Instant.ofEpochMilli(fetchedAt).atZone(UsosClient.ZONE).toLocalDateTime().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                    Text(t("Pobrano: ", "Fetched: ", "Завантажено: ") + timestamp, style = MaterialTheme.typography.bodySmall)
                }
                if (cards != null && !cardEntry?.optString("error").isNullOrEmpty()) Text(t("Pokazano zapisane dane.", "Showing cached data.", "Показано збережені дані."))
                if (cards == null) {
                    Text(t("Dane kart nie zostały jeszcze pobrane.", "Card data has not been loaded yet.", "Дані карток ще не завантажено."))
                } else if (cards.length() == 0) {
                    Text(t("USOS nie zwrócił kart fizycznych.", "USOS returned no physical cards.", "USOS не повернув фізичних карток."))
                } else for (i in 0 until cards.length()) {
                    val card = StudentServices.Card(cards.optJSONObject(i))
                    if (card.type.isNotEmpty()) Text(t("Typ karty: ", "Card type: ", "Тип картки: ") + card.type)
                    if (card.studentNumber.isNotEmpty()) Text(t("Numer albumu: ", "Student number: ", "Номер студента: ") + card.studentNumber)
                    if (card.issued.isNotEmpty()) Text(t("Data wydania: ", "Issued: ", "Дата видачі: ") + card.issued)
                    if (card.expires.isNotEmpty()) Text(t("Data ważności: ", "Expires: ", "Дійсне до: ") + card.expires)
                }
                MobileCardControls(state, repository, language, onReloadState, onStatusMessage, runAsync)
            }
            val docsArr = services?.optJSONObject("documents")?.optJSONArray("data")
            if (section != "cards" && docsArr != null && docsArr.length() > 0) {
                for (i in 0 until docsArr.length()) {
                    val doc = StudentServices.Document(docsArr.getJSONObject(i), language)
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { documentDetail = doc }.padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(doc.name.ifEmpty { doc.id }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            val docSub = listOf(doc.typeName, doc.status).filter { it.isNotBlank() }.joinToString(" · ")
                            if (docSub.isNotEmpty()) {
                                Text(docSub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (section != "cards" && (docsArr == null || docsArr.length() == 0)) {
                Text(t("Brak pobranych dokumentów.", "No documents loaded.", "Немає завантажених документів."), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    val thesis = snapshot?.thesis
    if (section == "services" && snapshot?.serviceErrors?.containsKey("theses") == true) {
        Text(t("Nie udało się pobrać danych pracy dyplomowej. Spróbuj ponownie po synchronizacji.", "Thesis information could not be loaded. Try syncing again.", "Не вдалося завантажити дані дипломної роботи. Спробуйте синхронізувати ще раз."))
    }
    if (section == "services" && thesis != null && thesis.hasThesis()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(t("Praca dyplomowa", "Thesis", "Дипломна робота"), style = MaterialTheme.typography.titleLarge)
                Text(thesis.title, style = MaterialTheme.typography.titleMedium)
                val details = listOf(thesis.status, thesis.supervisors).filter { it.isNotEmpty() }.joinToString(" · ")
                if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    if (section == "services") {
        AcademicExtrasSection(state, repository, language, "services", onReloadState, onStatusMessage, runAsync, onOpenUrl, autoLoad = false)
    }
    if (section == "services") Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t("Szybkie linki uczelniane (USOS / Platon)", "University links (USOS / Platon)", "Посилання університету (USOS / Platon)"), style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onOpenUrl("https://usosweb.vistula.edu.pl/kontroler.php?_action=dla_stud/studia/oceny/index") }) { Text(t("USOSweb Oceny", "USOSweb grades", "Оцінки USOSweb")) }
                OutlinedButton(onClick = { onOpenUrl("https://usosweb.vistula.edu.pl/kontroler.php?_action=home/plan") }) { Text(t("USOSweb Plan", "USOSweb timetable", "Розклад USOSweb")) }
                OutlinedButton(onClick = { onOpenUrl(PlatonLinks.HOME) }) { Text("Platon LMS") }
                OutlinedButton(onClick = { onOpenUrl(WebLinks.apiDocumentation(null)) }) { Text("USOS API Docs") }
            }
        }
    }
}


@Composable
private fun MobileCardControls(
    state: JSONObject, repository: SharedRepository, language: String,
    onReloadState: () -> Unit, onStatusMessage: (String) -> Unit, runAsync: (() -> Unit) -> Unit
) {
    fun label(polish: String, en: String, uk: String) = when (pl.vistula.checker.core.ApiLanguage.normalize(language)) {
        "en" -> en; "uk" -> uk; else -> polish
    }
    val uiScope = rememberCoroutineScope()
    val data = state.optJSONObject("studentServices")?.optJSONObject("mcard")?.optJSONObject("data")
    val latest = data?.optJSONObject("latest_order")
    val id = latest?.optString("id").orEmpty()
    val live = state.optString("token").isNotEmpty() && state.optString("token") != "demo" &&
        !state.optBoolean("authorizationError") && StudentServices.hasScope(state.optString("scopes"), "cards")
    var pending by remember(state.optString("accountSession"), id) { mutableStateOf<Boolean?>(null) }
    var activation by remember(state.optString("accountSession"), id) { mutableStateOf<JSONObject?>(null) }
    Text(label("mLegitymacja", "Mobile student card", "Мобільне студентське посвідчення"), style = MaterialTheme.typography.titleMedium)
    if (latest != null) {
        val rawStatus = StudentServices.text(latest, "status")
        val status = when (rawStatus) {
            "pending" -> label("Oczekuje na wysłanie", "Pending", "Очікує надсилання")
            "in_progress" -> label("W trakcie przetwarzania", "Processing", "Обробляється")
            "ready", "ready_to_receive" -> label("Gotowa do aktywacji", "Ready to activate", "Готове до активації")
            "received" -> label("Zainstalowana", "Installed", "Встановлено")
            "error" -> label("Błąd zamówienia", "Order error", "Помилка замовлення")
            "revoked", "revoked_by_me" -> label("Unieważniona", "Revoked", "Анулювано")
            else -> rawStatus.ifEmpty { label("Status nieznany", "Status unknown", "Статус невідомий") }
        }
        Text(status)
        val ordered = StudentServices.text(latest, "order_date")
        val expiry = StudentServices.text(latest, "expiration_date")
        if (ordered.isNotEmpty()) Text(label("Data zamówienia: ", "Ordered: ", "Дата замовлення: ") + ordered)
        if (expiry.isNotEmpty()) Text(label("Ważna do: ", "Expires: ", "Дійсне до: ") + expiry)
    } else if (data != null) Text(label("Brak bieżącego zamówienia", "No current order", "Немає поточного замовлення"))
    val expectedExpiry = StudentServices.text(data, "expected_expiration_date")
    if (expectedExpiry.isNotEmpty()) Text(label("Przewidywana ważność: ", "Expected expiry: ", "Очікувана дата закінчення: ") + expectedExpiry)
    for (order in listOf(true, false)) {
        val field = if (order) "why_cannot_order" else "why_cannot_revoke"
        val reason = StudentServices.localized(data?.opt(field), language)
        if (reason.isNotEmpty()) Text(reason)
        val known = data?.optBoolean(if (order) "orderEligibilityKnown" else "revokeEligibilityKnown") == true
        if (known && reason.isEmpty() && (order || id.isNotEmpty())) {
            OutlinedButton(enabled = live, onClick = { pending = order }) {
                Text(if (order) label("Wydaj", "Issue", "Видати") else label("Unieważnij", "Revoke", "Анулювати"))
            }
        }
    }
    if (id.isNotEmpty() && pl.vistula.checker.MobileCardActions.ready(latest?.optString("status").orEmpty())) {
        OutlinedButton(enabled = live, onClick = {
            runAsync {
                try {
                    val credentials = repository.read()
                    check(SharedRepository.sameAccount(state, credentials))
                    val result = pl.vistula.checker.MobileCardActions.activation(UsosClient(credentials), id)
                    check(SharedRepository.sameAccount(credentials, repository.read()))
                    uiScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        activation = result
                    }
                } catch (_: Exception) {
                    onStatusMessage(label("Dane aktywacji nie są jeszcze dostępne.", "Activation data is not available yet.", "Дані активації ще недоступні."))
                }
            }
        }) { Text(label("Pobierz dane aktywacji", "Fetch activation data", "Отримати дані активації")) }
    }
    activation?.let { data ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { activation = null },
            title = { Text(label("Aktywacja w mObywatelu", "Activation in mObywatel", "Активація в mObywatel")) },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column {
                        Text(label("Token aktywacji", "Activation token", "Токен активації"))
                        Text(StudentServices.text(data, "token"))
                        Text(label("Kod dystrybucyjny", "Distribution password", "Пароль розповсюдження"))
                        Text(StudentServices.text(data, "distribution_pass"))
                    }
                }
            },
            confirmButton = { Button(onClick = { activation = null }) { Text(label("Zamknij", "Close", "Закрити")) } }
        )
    }
    pending?.let { order ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(if (order) label("Wydać mLegitymację?", "Issue mobile card?", "Видати посвідчення?")
                else label("Unieważnić mLegitymację?", "Revoke mobile card?", "Анулювати посвідчення?")) },
            confirmButton = {
                Button(onClick = {
                    pending = null
                    runAsync {
                        try {
                            val credentials = repository.read()
                            check(SharedRepository.sameAccount(state, credentials))
                            pl.vistula.checker.MobileCardActions.perform(UsosClient(credentials), credentials, order, id) {
                                check(SharedRepository.sameAccount(credentials, repository.read()))
                            }
                            try {
                                StudentServiceLoader.refresh(repository, "cards")
                                onReloadState()
                            } catch (e: Exception) {
                                throw pl.vistula.checker.MobileCardActions.ConfirmedRefreshFailed(e)
                            }
                        } catch (_: pl.vistula.checker.MobileCardActions.ConfirmedRefreshFailed) {
                            onStatusMessage(label("Operacja potwierdzona. Nie udało się odświeżyć statusu; odśwież go przed ponowieniem.",
                                "Action confirmed. Status could not be refreshed; refresh it before trying again.", "Операцію підтверджено. Не вдалося оновити статус; оновіть його перед повтором."))
                        } catch (_: pl.vistula.checker.MobileCardActions.Uncertain) {
                            onStatusMessage(label("Wynik nieznany. Odśwież status przed ponowieniem.",
                                "Result unknown. Refresh the status before trying again.", "Результат невідомий. Оновіть статус перед повтором."))
                        } catch (_: Exception) {
                            onStatusMessage(label("Nie udało się wykonać operacji.", "Could not complete the action.", "Не вдалося виконати дію."))
                        }
                    }
                }) { Text(label("Potwierdź", "Confirm", "Підтвердити")) }
            },
            dismissButton = { OutlinedButton(onClick = { pending = null }) { Text(label("Anuluj", "Cancel", "Скасувати")) } }
        )
    }
}

