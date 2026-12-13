package pl.vistula.checker.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import pl.vistula.checker.KeyValueStore
import pl.vistula.checker.SharedRepository
import pl.vistula.checker.UsosClient
import pl.vistula.checker.core.ApiCatalog
import pl.vistula.checker.core.ApiStatusSummary
import pl.vistula.checker.core.SyncProgress
import pl.vistula.checker.core.WebLinks

private const val API_FAVORITES_KEY = "api_catalog_favorites"
private const val CATALOG_PAGE_SIZE = 40
private val OAUTH_RESERVED_KEYS = setOf(
    "oauth_consumer_key",
    "oauth_nonce",
    "oauth_timestamp",
    "oauth_signature",
    "oauth_signature_method",
    "oauth_version",
    "oauth_token"
)

private fun trCat(language: String, pl: String, en: String, uk: String): String = when (language) {
    "en" -> en
    "uk" -> uk
    else -> pl
}

private fun loadCatalogAsset(relativePath: String): String? {
    val clean = relativePath.removePrefix("/")
    val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream(clean)
        ?: ApiCatalog::class.java.classLoader?.getResourceAsStream(clean)
    if (stream != null) {
        return stream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
    }
    for (base in listOf("app/src/main/assets", "../app/src/main/assets")) {
        val file = File("$base/$clean")
        if (file.isFile) {
            return file.readText(StandardCharsets.UTF_8)
        }
    }
    return null
}

private fun loadCatalogIndex(): JSONArray? = try {
    loadCatalogAsset("api/index.json")?.let(::JSONArray)
} catch (_: Exception) {
    null
}

private fun loadMethodMetadata(methodName: String): JSONObject? = try {
    val safeName = methodName.replace("/", "__")
    loadCatalogAsset("api/$safeName.json")?.let(::JSONObject)
} catch (_: Exception) {
    null
}

private fun stripHtml(raw: String): String =
    raw.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()

private fun readFavoriteMethods(preferences: KeyValueStore): Set<String> = try {
    val arr = JSONArray(preferences.getString(API_FAVORITES_KEY, "[]").ifBlank { "[]" })
    buildSet {
        for (i in 0 until arr.length()) {
            val v = arr.optString(i).trim()
            if (v.isNotEmpty()) add(v)
        }
    }
} catch (_: Exception) {
    emptySet()
}

private fun writeFavoriteMethods(preferences: KeyValueStore, favorites: Set<String>) {
    val arr = JSONArray()
    favorites.sorted().forEach(arr::put)
    preferences.putString(API_FAVORITES_KEY, arr.toString())
}

@Composable
internal fun ApiCatalogSection(
    state: JSONObject,
    repository: SharedRepository,
    preferences: KeyValueStore,
    language: String,
    onOpenUrl: (String) -> Unit,
    onExportText: (String, String, String) -> Boolean,
    onReloadState: () -> Unit,
    onStatusMessage: (String) -> Unit,
    runAsync: (() -> Unit) -> Unit
) {
    val tr = { pl: String, en: String, uk: String -> trCat(language, pl, en, uk) }
    val catalog = remember { loadCatalogIndex() }
    if (catalog == null) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("Katalog API jest niedostępny lokalnie", "Offline API catalog unavailable", "Офлайн-каталог API недоступний"),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    tr(
                        "Nie znaleziono spakowanego indeksu metod USOS API. Możesz otworzyć oficjalną dokumentację online.",
                        "Bundled USOS API method index was not found. You can open the official documentation online.",
                        "Локальний індекс методів USOS API не знайдено. Можна відкрити офіційну документацію онлайн."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { onOpenUrl(WebLinks.apiDocumentation(null)) }) {
                    Text(tr("Otwórz dokumentację USOS", "Open USOS documentation", "Відкрити документацію USOS"))
                }
            }
        }
        return
    }

    var searchQuery by remember { mutableStateOf("") }
    var selectedModule by remember { mutableStateOf("") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var favorites by remember(preferences) { mutableStateOf(readFavoriteMethods(preferences)) }
    var limit by remember { mutableIntStateOf(CATALOG_PAGE_SIZE) }
    var selectedMethod by remember { mutableStateOf<String?>(null) }

    val toggleFavorite: (String) -> Unit = { name ->
        val next = if (favorites.contains(name)) favorites - name else favorites + name
        favorites = next
        try {
            writeFavoriteMethods(preferences, next)
        } catch (e: Exception) {
            onStatusMessage(SyncProgress.error(e, language))
        }
    }

    val activeMethod = selectedMethod
    if (activeMethod != null) {
        ApiMethodDetailView(
            methodName = activeMethod,
            state = state,
            repository = repository,
            language = language,
            isFavorite = favorites.contains(activeMethod),
            onToggleFavorite = { toggleFavorite(activeMethod) },
            onBack = { selectedMethod = null },
            onOpenUrl = onOpenUrl,
            onExportText = onExportText,
            onReloadState = onReloadState,
            onStatusMessage = onStatusMessage,
            runAsync = runAsync
        )
        return
    }

    val modules = remember(catalog) { ApiCatalog.modules(catalog) }
    val matched = remember(catalog, state, selectedModule, searchQuery, favoritesOnly, favorites) {
        buildList {
            for (i in 0 until catalog.length()) {
                val entry = catalog.optJSONObject(i) ?: continue
                val name = entry.optString("name")
                if (!ApiCatalog.visibleForAccount(name, state)) continue
                if (favoritesOnly && !favorites.contains(name)) continue
                if (!ApiCatalog.matches(entry, selectedModule, searchQuery)) continue
                add(entry)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            tr(
                "Moduły: ${modules.size} · metody w katalogu: ${catalog.length()}",
                "Modules: ${modules.size} · methods in catalog: ${catalog.length()}",
                "Модулі: ${modules.size} · методів у каталозі: ${catalog.length()}"
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                limit = CATALOG_PAGE_SIZE
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(tr("Szukaj metody lub opisu", "Search method or description", "Пошук методу або опису")) }
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = favoritesOnly,
                onClick = {
                    favoritesOnly = !favoritesOnly
                    limit = CATALOG_PAGE_SIZE
                },
                label = { Text("★ " + tr("Ulubione", "Favorites", "Улюблені")) }
            )
            FilterChip(
                selected = selectedModule.isEmpty(),
                onClick = {
                    selectedModule = ""
                    limit = CATALOG_PAGE_SIZE
                },
                label = { Text(tr("Wszystkie", "All", "Усі")) }
            )
            modules.forEach { (mod, count) ->
                FilterChip(
                    selected = selectedModule == mod,
                    onClick = {
                        selectedModule = if (selectedModule == mod) "" else mod
                        limit = CATALOG_PAGE_SIZE
                    },
                    label = { Text("$mod ($count)") }
                )
            }
        }

        if (matched.isEmpty()) {
            QuietLine(tr("Brak metod pasujących do filtra.", "No methods match your filter.", "Немає методів, що відповідають фільтру."))
        } else {
            val visible = matched.take(limit)
            Tray {
                visible.forEachIndexed { index, entry ->
                    if (index > 0) TrayDivider()
                    val name = entry.optString("name")
                    val shortName = name.removePrefix("services/")
                    val mod = ApiCatalog.module(name)
                    val favStar = if (favorites.contains(name)) "★ · " else ""
                    val brief = entry.optString("brief_description").trim()
                    val subtitle = listOfNotNull(
                        "$favStar$mod · ${ApiCatalog.label(mod)}".takeIf { mod.isNotEmpty() },
                        brief.takeIf { it.isNotEmpty() }
                    ).joinToString("\n")
                    ItemRow(
                        title = shortName,
                        sub = subtitle,
                        onClick = { selectedMethod = name }
                    )
                }
            }
            Text(
                tr(
                    "Wyświetlono ${visible.size} z ${matched.size} dopasowanych metod",
                    "Showing ${visible.size} of ${matched.size} matching methods",
                    "Показано ${visible.size} із ${matched.size} знайдених методів"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (matched.size > limit) {
                OutlinedButton(onClick = { limit += CATALOG_PAGE_SIZE }) {
                    Text(tr("Pokaż więcej", "Show more", "Показати більше"))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApiMethodDetailView(
    methodName: String,
    state: JSONObject,
    repository: SharedRepository,
    language: String,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onExportText: (String, String, String) -> Boolean,
    onReloadState: () -> Unit,
    onStatusMessage: (String) -> Unit,
    runAsync: (() -> Unit) -> Unit
) {
    val tr = { pl: String, en: String, uk: String -> trCat(language, pl, en, uk) }
    val clipboard = LocalClipboardManager.current
    val metadata = remember(methodName) { loadMethodMetadata(methodName) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(onClick = onBack) {
            Text(tr("‹ Lista metod", "‹ All methods", "‹ Усі методи"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onToggleFavorite) {
                Text(if (isFavorite) "★ " + tr("Zapisano", "Saved", "Збережено") else "☆ " + tr("Ulubione", "Favorite", "Улюблене"))
            }
            OutlinedButton(onClick = { onOpenUrl(WebLinks.apiDocumentation(methodName)) }) {
                Text("USOS Docs")
            }
        }
    }

    if (metadata == null) {
        QuietLine(tr("Brak szczegółowych metadanych dla tej metody.", "Detailed metadata unavailable for this method.", "Детальні метадані для цього методу відсутні."))
        return
    }

    val endpoint = metadata.optString("name", methodName)
    val auth = metadata.optJSONObject("auth_options") ?: JSONObject()
    val grantedScopes = state.optString("scopes")
    val missingScopes = remember(metadata, grantedScopes) { ApiCatalog.missingScopes(metadata, grantedScopes) }
    val scopesArray = auth.optJSONArray("scopes") ?: JSONArray()
    val requiredKeys = remember(metadata) { mutableSetOf<String>() }
    val defaultValues = remember(metadata) { LinkedHashMap<String, String>() }
    val arguments = remember(metadata) {
        val arr = metadata.optJSONArray("arguments") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val arg = arr.optJSONObject(i) ?: continue
                val key = arg.optString("name")
                if (key.isEmpty() || OAUTH_RESERVED_KEYS.contains(key)) continue
                if (arg.optBoolean("is_required")) requiredKeys.add(key)
                val def = if (arg.isNull("default_value")) "" else arg.optString("default_value")
                if (def.isNotEmpty() && !def.startsWith("(")) defaultValues[key] = def
                add(arg)
            }
        }
    }

    val paramInputs = remember(methodName) { mutableStateMapOf<String, String>() }
    var transport by remember(methodName) {
        mutableStateOf(if (methodName == "services/blobbox/put" || methodName == "services/blobbox/put_unsigned") "POST" else "GET")
    }
    var showConfirm by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var telemetry by remember(methodName) { mutableStateOf("") }
    var responseText by remember(methodName) { mutableStateOf("") }
    var responseMime by remember(methodName) { mutableStateOf("application/json") }
    var isBinary by remember(methodName) { mutableStateOf(false) }
    var responseError by remember(methodName) { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(endpoint, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val authLabel = when {
                    auth.optString("consumer") == "none" -> tr("Publiczne", "Public", "Публічний")
                    auth.optString("token") == "none" -> tr("Klucz klienta", "Consumer key", "Ключ клієнта")
                    else -> "OAuth"
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetaBadge(authLabel, isError = false)
                    if (missingScopes.isNotEmpty()) {
                        MetaBadge(tr("Brak zakresu: ${missingScopes.joinToString(", ")}", "Missing scope: ${missingScopes.joinToString(", ")}", "Немає дозволу: ${missingScopes.joinToString(", ")}"), isError = true)
                    } else if (scopesArray.length() > 0 && state.optString("token").isNotEmpty()) {
                        MetaBadge(tr("Zakres: OK", "Scope: OK", "Дозвіл: OK"), isError = false)
                    }
                    if (metadata.optBoolean("beta")) {
                        MetaBadge("Beta", isError = false)
                    }
                    if (!metadata.isNull("deprecated")) {
                        MetaBadge(tr("Przestarzałe", "Deprecated", "Застарілий"), isError = true)
                    }
                }

                val desc = stripHtml(metadata.optString("description"))
                if (desc.isNotEmpty()) {
                    Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val returns = stripHtml(metadata.optString("returns"))
                if (returns.isNotEmpty()) {
                    Text(
                        tr("Pola odpowiedzi: $returns", "Returns: $returns", "Поля відповіді: $returns"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (methodName == "services/blobbox/put" || methodName == "services/blobbox/put_unsigned") {
            QuietLine(tr(
                "Przesyłanie plików multipart jest obsługiwane w kliencie Android.",
                "Multipart file uploads are supported on the Android client.",
                "Завантаження multipart-файлів підтримується у клієнті Android."
            ))
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Parametry", "Parameters", "Параметри"), style = MaterialTheme.typography.titleSmall)
            if (arguments.isEmpty()) {
                QuietLine(tr("Ta metoda nie wymaga parametrów użytkownika.", "This method has no user parameters.", "Цей метод не має параметрів користувача."))
            } else {
                if (defaultValues.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        defaultValues.forEach { (k, v) ->
                            if (paramInputs[k].isNullOrEmpty()) paramInputs[k] = v
                        }
                    }) {
                        Text(tr("Użyj wartości domyślnych", "Use defaults", "Типові значення"))
                    }
                }
                arguments.forEach { arg ->
                    val key = arg.optString("name")
                    val req = arg.optBoolean("is_required")
                    val sensitive = ApiCatalog.sensitiveParameter(key)
                    val argDesc = stripHtml(arg.optString("description"))
                    OutlinedTextField(
                        value = paramInputs[key].orEmpty(),
                        onValueChange = { paramInputs[key] = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = if (sensitive) PasswordVisualTransformation() else VisualTransformation.None,
                        label = { Text(if (req) "$key *" else key) }
                    )
                    if (argDesc.isNotEmpty()) {
                        Text(
                            argDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("GET", "POST").forEach { methodOption ->
                FilterChip(
                    selected = transport == methodOption,
                    onClick = { transport = methodOption },
                    label = { Text(methodOption) }
                )
            }
            Button(
                enabled = !sending,
                onClick = {
                    val missingReq = requiredKeys.firstOrNull { paramInputs[it].orEmpty().trim().isEmpty() }
                    if (missingReq != null) {
                        onStatusMessage(tr("Uzupełnij wymagany parametr: $missingReq", "Fill required parameter: $missingReq", "Заповніть обов'язковий параметр: $missingReq"))
                    } else {
                        showConfirm = true
                    }
                }
            ) {
                Text(if (sending) tr("Wysyłanie…", "Sending…", "Надсилання…") else tr("Wywołaj metodę", "Execute request", "Виконати запит"))
            }
        }

        if (telemetry.isNotEmpty()) {
            Text(telemetry, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (responseError.isNotEmpty()) {
            Text(responseError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (responseText.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer {
                        Text(
                            text = responseText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isBinary) {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(responseText))
                                onStatusMessage(tr("Skopiowano do schowka", "Copied to clipboard", "Скопійовано в буфер обміну"))
                            }) {
                                Text(tr("Kopiuj", "Copy", "Копіювати"))
                            }
                        }
                        OutlinedButton(onClick = {
                            val ext = when {
                                responseMime.contains("json") -> "json"
                                responseMime.contains("xml") -> "xml"
                                responseMime.contains("csv") -> "csv"
                                else -> "txt"
                            }
                            val fileName = "usos-${endpoint.replace('/', '_')}.$ext"
                            onExportText(fileName, responseText, responseMime.ifEmpty { "text/plain" })
                        }) {
                            Text(tr("Eksportuj", "Export", "Експорт"))
                        }
                    }
                }
            }
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("$transport · $endpoint") },
            text = {
                Text(
                    tr(
                        "Czy wysłać zapytanie do API USOS?",
                        "Send request to the USOS API?",
                        "Надіслати запит до API USOS?"
                    )
                )
            },
            confirmButton = {
                Button(onClick = {
                    showConfirm = false
                    sending = true
                    responseError = ""
                    telemetry = ""
                    val values = LinkedHashMap<String, String>()
                    paramInputs.forEach { (k, v) -> if (v.trim().isNotEmpty()) values[k] = v }
                    runAsync {
                        try {
                            val expected = repository.read()
                            val isDemo = state.optString("token") == "demo"
                            if (!isDemo && expected.optLong("retryAt") > System.currentTimeMillis()) {
                                throw IllegalStateException(
                                    tr("Limit zapytań USOS — odczekaj chwilę.", "USOS rate limit active — please wait.", "Ліміт запитів USOS — зачекайте.")
                                )
                            }
                            val credentials = if (isDemo) JSONObject() else JSONObject(expected.toString())
                            val response = try {
                                UsosClient(credentials).explore(metadata, values, transport, null, null)
                            } catch (failure: UsosClient.ApiException) {
                                if (!isDemo) {
                                    repository.update { latest ->
                                        if (SharedRepository.sameAccount(expected, latest)) {
                                            if (failure.retryAt > latest.optLong("retryAt")) latest.put("retryAt", failure.retryAt)
                                            if (failure.authorization) latest.put("authorizationError", true).put("enabled", false)
                                        }
                                    }
                                    onReloadState()
                                }
                                throw failure
                            }
                            if (ApiCatalog.credentialResponse(endpoint)) {
                                responseText = tr(
                                    "Odpowiedź zawiera poufne poświadczenia i została ukryta.",
                                    "Response contains credential secrets and was hidden.",
                                    "Відповідь містить конфіденційні дані і була прихована."
                                )
                                isBinary = true
                            } else {
                                var formatted = if (response.binary()) {
                                    tr(
                                        "Dane binarne (${response.mime}, ${ApiStatusSummary.formatByteSize(response.bytes.size)})",
                                        "Binary payload (${response.mime}, ${ApiStatusSummary.formatByteSize(response.bytes.size)})",
                                        "Двійкові дані (${response.mime}, ${ApiStatusSummary.formatByteSize(response.bytes.size)})"
                                    )
                                } else {
                                    String(response.bytes, 0, min(response.bytes.size, 100000), StandardCharsets.UTF_8)
                                }
                                try {
                                    val parsed = if (response.binary() || response.bytes.size > 100000) null else JSONTokener(formatted).nextValue()
                                    if (parsed is JSONObject) formatted = parsed.toString(2)
                                    else if (parsed is JSONArray) formatted = parsed.toString(2)
                                } catch (_: JSONException) {
                                }
                                if (!response.binary() && (response.bytes.size > 100000 || formatted.length > 100000)) {
                                    formatted = formatted.substring(0, min(100000, formatted.length)) + "\n…"
                                }
                                responseMime = response.mime.ifEmpty { "text/plain" }
                                isBinary = response.binary()
                                telemetry = "HTTP ${response.status} · ${response.mime.ifEmpty { "—" }} · ${ApiStatusSummary.formatByteSize(response.bytes.size)} · ${response.durationMs} ms"
                                responseText = formatted
                            }
                        } catch (e: Exception) {
                            responseError = SyncProgress.error(e, language)
                        } finally {
                            sending = false
                        }
                    }
                }) {
                    Text(tr("Wyślij", "Execute", "Виконати"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(tr("Anuluj", "Cancel", "Скасувати"))
                }
            }
        )
    }
}

@Composable
private fun MetaBadge(text: String, isError: Boolean) {
    val accent = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = accent.copy(alpha = 0.14f)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accent
        )
    }
}
