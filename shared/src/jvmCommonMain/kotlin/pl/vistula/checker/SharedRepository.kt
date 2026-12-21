package pl.vistula.checker

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.UUID
import java.util.function.Consumer
import java.util.function.Supplier
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.vistula.checker.core.ApiLanguage
import pl.vistula.checker.core.Change
import pl.vistula.checker.core.Diff
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.core.StateSchema
import pl.vistula.checker.core.StudentServices
import pl.vistula.checker.core.UsosParser

/**
 * Multiplatform repository coordinating encrypted state storage, OAuth login sessions,
 * localized snapshot views, and concurrent sync operations across Android and Desktop.
 */
class SharedRepository @JvmOverloads constructor(
    private val vault: VaultStore,
    private val languageProvider: Supplier<String> = Supplier { "pl" },
    private val onClearAttendance: Runnable = Runnable {},
    private val changeNotifier: ChangeNotifier = ChangeNotifier {},
    private val clients: ClientFactory = ClientFactory { UsosClient(it) }
) : StateRepository {
    private val storePath: String = vault.storePath

    fun interface ClientFactory {
        fun create(state: JSONObject): UsosClient
    }

    fun interface SnapshotSource {
        @Throws(Exception::class)
        fun fetch(state: JSONObject): Snapshot
    }

    class EditSession internal constructor(
        internal val epoch: Any,
        state: JSONObject
    ) {
        internal val identity: Array<String> = IDENTITY_FIELDS.map { state.optString(it) }.toTypedArray()
    }

    override fun currentLanguage(): String = pl.vistula.checker.core.ApiLanguage.normalize(languageProvider.get())

    fun editSession(displayedState: JSONObject): EditSession = synchronized(LOCK) {
        EditSession(editEpochs.computeIfAbsent(storePath) { Any() }, displayedState)
    }

    @Throws(Exception::class)
    fun update(session: EditSession, operation: StateRepository.Update) {
        synchronized(LOCK) {
            val current = vault.read()
            StateSchema.migrate(current)
            if (session.epoch !== editEpochs[storePath]) throw loginChanged()
            for (i in IDENTITY_FIELDS.indices) {
                if (session.identity[i] != current.optString(IDENTITY_FIELDS[i])) throw loginChanged()
            }
            operation.apply(current)
            vault.write(current)
        }
    }

    private var cachedLocalizedStamp: Long = StateCache.NO_STAMP
    private var cachedLocalizedLang: String = ""
    private var cachedLocalizedRaw: String? = null

    /** Cheap change indicator of the stored state (no decryption); equal values mean nothing was written. */
    fun stamp(): Long = vault.stamp()

    @Throws(Exception::class)
    override fun read(): JSONObject = read(languageProvider.get())

    @Throws(Exception::class)
    fun read(language: String?): JSONObject = synchronized(LOCK) {
        val lang = ApiLanguage.normalize(language)
        val before = vault.stamp()
        val cached = cachedLocalizedRaw
        if (before != StateCache.NO_STAMP && before == cachedLocalizedStamp && lang == cachedLocalizedLang && cached != null) {
            return@synchronized JSONObject(cached)
        }
        val state = vault.read().also { StateSchema.migrate(it) }
        val view = localizedView(state, lang)
        val after = vault.stamp()
        if (after != StateCache.NO_STAMP && after == before) {
            cachedLocalizedStamp = after
            cachedLocalizedLang = lang
            cachedLocalizedRaw = view.toString()
        }
        view
    }

    @Throws(Exception::class)
    override fun update(operation: StateRepository.Update) {
        synchronized(LOCK) {
            val state = vault.read()
            StateSchema.migrate(state)
            operation.apply(state)
            vault.write(state)
        }
    }

    @Throws(Exception::class)
    fun begin(key: String, secret: String, scopes: String?, callback: String = "oob") {
        val normalizedScopes = StudentServices.normalizeScopes(scopes)
        synchronized(AUTH_LOCK) {
            val attempt = UUID.randomUUID().toString()
            synchronized(LOCK) {
                val s = vault.read()
                if (s.optString("token").isNotEmpty()) {
                    throw IllegalStateException("Najpierw odłącz obecne konto.")
                }
                s.put("authAttempt", attempt)
                vault.write(s)
            }
            val credentials = JSONObject().put("key", key).put("secret", secret)
            val client = clients.create(credentials)
            val request = try {
                client.begin(normalizedScopes, callback)
            } catch (e: UsosClient.ApiException) {
                // USOS refused the callback address: fall back to the PIN flow instead of failing the login.
                if (callback == "oob" || e.status != 400) throw e
                client.begin(normalizedScopes, "oob")
            }
            synchronized(LOCK) {
                val s = vault.read()
                if (attempt != s.optString("authAttempt") || s.optString("token").isNotEmpty()) {
                    throw loginChanged()
                }
                s.put("key", key)
                    .put("secret", secret)
                    .put("requestToken", request["oauth_token"])
                    .put("requestSecret", request["oauth_token_secret"])
                    .put("scopes", normalizedScopes)
                s.remove("proxyUrl")
                s.remove("proxyToken")
                vault.write(s)
            }
        }
    }

    @Throws(Exception::class)
    fun beginWithExternalHost(proxyUrl: String, proxyToken: String, scopes: String?, callback: String = "oob") {
        val normalizedUrl = ExternalKeyHost.normalizeUrl(proxyUrl)
        val cleanToken = proxyToken.trim()
        val normalizedScopes = StudentServices.normalizeScopes(scopes)
        synchronized(AUTH_LOCK) {
            val attempt = UUID.randomUUID().toString()
            synchronized(LOCK) {
                val s = vault.read()
                if (s.optString("token").isNotEmpty()) {
                    throw IllegalStateException("Najpierw odłącz obecne konto.")
                }
                s.put("authAttempt", attempt)
                vault.write(s)
            }
            val credentials = JSONObject().put("proxyUrl", normalizedUrl).put("proxyToken", cleanToken)
            val client = clients.create(credentials)
            val request = try {
                client.begin(normalizedScopes, callback)
            } catch (e: UsosClient.ApiException) {
                if (callback == "oob" || e.status != 400) throw e
                client.begin(normalizedScopes, "oob")
            }
            synchronized(LOCK) {
                val s = vault.read()
                if (attempt != s.optString("authAttempt") || s.optString("token").isNotEmpty()) {
                    throw loginChanged()
                }
                s.put("key", "")
                    .put("secret", "")
                    .put("proxyUrl", normalizedUrl)
                    .put("proxyToken", cleanToken)
                    .put("requestToken", request["oauth_token"])
                    .put("requestSecret", request["oauth_token_secret"])
                    .put("scopes", normalizedScopes)
                vault.write(s)
            }
        }
    }

    /**
     * Starts a new OAuth authorization without destroying the current session if USOS is unreachable
     * or rejects the requested scopes. The old token is replaced only after a valid request token arrives.
     */
    @Throws(Exception::class)
    fun reauthorize(key: String, secret: String, scopes: String?, callback: String = "oob") {
        val normalizedScopes = StudentServices.normalizeScopes(scopes)
        synchronized(AUTH_LOCK) {
            val attempt = UUID.randomUUID().toString()
            val credentials = JSONObject().put("key", key).put("secret", secret)
            val client = clients.create(credentials)
            val request = try {
                client.begin(normalizedScopes, callback)
            } catch (e: UsosClient.ApiException) {
                if (callback == "oob" || e.status != 400) throw e
                client.begin(normalizedScopes, "oob")
            }
            synchronized(LOCK) {
                val s = vault.read()
                s.put("authAttempt", attempt)
                    .put("key", key)
                    .put("secret", secret)
                    .put("requestToken", request["oauth_token"])
                    .put("requestSecret", request["oauth_token_secret"])
                    .put("scopes", normalizedScopes)
                    .put("enabled", false)
                    .put("error", "")
                for (field in arrayOf(
                    "token", "tokenSecret", "proxyUrl", "proxyToken", "authorizationError",
                    "retryAt", "snapshot", "history", "studentServices", "gradesRefreshFailed",
                    "gradesSuccessAt", "reminderDeliveries"
                )) {
                    s.remove(field)
                }
                vault.write(s)
            }
        }
    }

    @Throws(Exception::class)
    fun reauthorizeWithExternalHost(proxyUrl: String, proxyToken: String, scopes: String?, callback: String = "oob") {
        val normalizedUrl = ExternalKeyHost.normalizeUrl(proxyUrl)
        val cleanToken = proxyToken.trim()
        val normalizedScopes = StudentServices.normalizeScopes(scopes)
        synchronized(AUTH_LOCK) {
            val attempt = UUID.randomUUID().toString()
            val credentials = JSONObject().put("proxyUrl", normalizedUrl).put("proxyToken", cleanToken)
            val client = clients.create(credentials)
            val request = try {
                client.begin(normalizedScopes, callback)
            } catch (e: UsosClient.ApiException) {
                if (callback == "oob" || e.status != 400) throw e
                client.begin(normalizedScopes, "oob")
            }
            synchronized(LOCK) {
                val s = vault.read()
                s.put("authAttempt", attempt)
                    .put("key", "")
                    .put("secret", "")
                    .put("proxyUrl", normalizedUrl)
                    .put("proxyToken", cleanToken)
                    .put("requestToken", request["oauth_token"])
                    .put("requestSecret", request["oauth_token_secret"])
                    .put("scopes", normalizedScopes)
                    .put("enabled", false)
                    .put("error", "")
                for (field in arrayOf(
                    "token", "tokenSecret", "authorizationError", "retryAt", "snapshot",
                    "history", "studentServices", "gradesRefreshFailed", "gradesSuccessAt",
                    "reminderDeliveries"
                )) {
                    s.remove(field)
                }
                vault.write(s)
            }
        }
    }

    @Throws(Exception::class)
    fun finish(pin: String?) {
        val connected: JSONObject
        synchronized(AUTH_LOCK) {
            val pending = read()
            if (pending.optString("requestToken").isEmpty()) {
                throw IllegalStateException("Najpierw rozpocznij logowanie w przeglądarce.")
            }
            if (pending.optString("token").isNotEmpty()) throw loginChanged()
            val access = clients.create(pending).finish(pending, pin)
            synchronized(LOCK) {
                val s = vault.read()
                for (field in arrayOf("authAttempt", "key", "secret", "proxyUrl", "proxyToken", "requestToken", "requestSecret", "token")) {
                    if (pending.optString(field) != s.optString(field)) throw loginChanged()
                }
                s.put("token", access["oauth_token"])
                    .put("tokenSecret", access["oauth_token_secret"])
                    .put("accountSession", UUID.randomUUID().toString())
                for (field in arrayOf(
                    "requestToken", "requestSecret", "authAttempt", "snapshot", "history", "studentServices", "campusOverride",
                    "retryAt", "authorizationError", "gradesRefreshFailed", "gradesSuccessAt", "studentNumber", "email", "programme", "studentStatus",
                    "stage", "admissionDate", "photoUrl", "profileTranslations", "reminderDeliveries", "staffStatus", "studentStatusCode",
                    "lecturerNames"
                )) {
                    s.remove(field)
                }
                s.put("enabled", true).put("error", "").put("user", "Student USOS")
                vault.write(s)
                connected = JSONObject(s.toString())
            }
        }
        // Access credentials must survive a slow, unavailable, or interrupted profile lookup.
        var profile = JSONObject()
        var profileFailure: Exception? = null
        try {
            val user = JSONObject(
                clients.create(connected).get(
                    "services/users/user",
                    mapOf("fields" to UsosClient.profileFields(connected))
                )
            )
            profile = profileData(user)
        } catch (e: Exception) {
            profileFailure = e
            val fallback = e is JSONException || (
                e is UsosClient.ApiException && !e.authorization && (e.status == 400 || e.status == 403)
                )
            if (fallback) {
                try {
                    val user = JSONObject(
                        clients.create(connected).get(
                            "services/users/user",
                            mapOf("fields" to "id|first_name|last_name")
                        )
                    )
                    profile.put("user", (user.optString("first_name") + " " + user.optString("last_name")).trim())
                    profileFailure = null
                } catch (basicFailure: Exception) {
                    profileFailure = basicFailure
                }
            }
        }
        synchronized(LOCK) {
            val latest = vault.read()
            if (!sameAccount(connected, latest)) throw loginChanged()
            val fields = profile.keys()
            while (fields.hasNext()) {
                val field = fields.next()
                latest.put(field, profile.get(field))
            }
            val failure = profileFailure
            if (failure is UsosClient.ApiException) {
                latest.put("error", message(failure))
                latest.put("retryAt", max(latest.optLong("retryAt"), failure.retryAt))
                if (failure.authorization) latest.put("authorizationError", true).put("enabled", false)
            }
            vault.write(latest)
        }
    }

    @Throws(Exception::class)
    fun sync(manual: Boolean): List<Change> =
        sync(manual, { s -> UsosClient(s).snapshot() }, { }, true)

    @Throws(Exception::class)
    fun syncWithProgress(manual: Boolean, progress: Consumer<String>): List<Change> =
        sync(manual, { s -> UsosClient(s, progress).snapshot() }, { }, true)

    @Throws(Exception::class)
    fun syncAndNotify(manual: Boolean, progress: Consumer<String>): List<Change> =
        sync(manual, { s -> UsosClient(s, progress).snapshot() }, { changes -> changeNotifier.notifyChanges(changes) }, true)

    fun refreshGrades(progress: Consumer<String>, publish: Consumer<List<Change>> = Consumer { changeNotifier.notifyChanges(it) }): List<Change> =
        sync(true, { s -> UsosClient(s, progress).gradesOnly() }, publish, gradesOnly = true)

    @JvmOverloads
    @Throws(Exception::class)
    fun sync(
        manual: Boolean,
        source: SnapshotSource,
        publish: Consumer<List<Change>> = Consumer {},
        refreshProfile: Boolean = false,
        gradesOnly: Boolean = false
    ): List<Change> {
        synchronized(SYNC_LOCK) {
            val s: JSONObject
            synchronized(LOCK) {
                s = vault.read()
                if (s.optString("token").isEmpty() || s.optString("token") == "demo" || (!manual && !s.optBoolean("enabled"))) return emptyList()
                if (s.optLong("retryAt") > System.currentTimeMillis()) {
                    throw IllegalStateException(
                        "USOS prosi o przerwę w żądaniach. Spróbuj po " +
                            Instant.ofEpochMilli(s.getLong("retryAt"))
                                .atZone(UsosClient.ZONE)
                                .format(DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")) + "."
                    )
                }
                s.put("attemptAt", System.currentTimeMillis())
                vault.write(s)
            }
            try {
                if (!gradesOnly && (refreshProfile || (s.optString("studentNumber").isEmpty() && !s.has("staffStatus")))) {
                    try {
                        val user = JSONObject(
                            clients.create(s).get(
                                "services/users/user",
                                mapOf("fields" to UsosClient.profileFields(s))
                            )
                        )
                        val fields = profileData(user)
                        for (field in UsosParser.sortedKeys(fields)) s.put(field, fields.get(field))
                    } catch (e: Exception) {
                        if (e is UsosClient.ApiException && (e.authorization || e.retryable || e.status == 401)) {
                            throw e
                        }
                    }
                }
                val current = source.fetch(s)
                synchronized(LOCK) {
                    val latest = vault.read()
                    if (!sameAccount(s, latest) || (!manual && !latest.optBoolean("enabled"))) return emptyList()
                    val previous = if (latest.optJSONObject("snapshot") == null) {
                        null
                    } else {
                        Snapshot.from(latest.getJSONObject("snapshot"))
                    }
                    val now = System.currentTimeMillis()
                    val today = LocalDate.now(UsosClient.ZONE).toString()
                    current.applyTimetableDelta(previous)
                    var changes = Diff.between(previous, current, now, today)
                    val oldHistory = latest.optJSONArray("history")
                    val history = if (changes.isEmpty() && oldHistory != null) {
                        oldHistory
                    } else {
                        val built = JSONArray()
                        val translations = LinkedHashMap<String, List<Change>>()
                        for (language in arrayOf("en", "uk")) {
                            translations[language] = Diff.between(previous, current, now, today, language)
                        }
                        var i = 0
                        while (i < changes.size && built.length() < 200) {
                            val entry = changes[i].json()
                            val localized = JSONObject()
                            for ((language, list) in translations) {
                                localized.put(language, list[i].json())
                            }
                            built.put(entry.put("localized", localized))
                            i++
                        }
                        if (oldHistory != null) {
                            var j = 0
                            while (j < oldHistory.length() && built.length() < 200) {
                                built.put(oldHistory.get(j))
                                j++
                            }
                        }
                        built
                    }
                    changes = Diff.between(previous, current, now, today, languageProvider.get())
                    val snapshot = current.json()
                    for (field in arrayOf(
                        "user", "studentNumber", "email", "programme", "studentStatus",
                        "stage", "admissionDate", "photoUrl", "profileTranslations", "staffStatus", "studentStatusCode"
                    )) {
                        if (s.has(field)) latest.put(field, s.get(field))
                    }
                    if (current.lecturerNames.isNotEmpty()) {
                        val cachedNames = latest.optJSONObject("lecturerNames") ?: JSONObject()
                        for ((id, name) in current.lecturerNames) {
                            if (name.isNotBlank()) cachedNames.put(id, name)
                        }
                        latest.put("lecturerNames", cachedNames)
                    }
                    latest.put("history", history).put("snapshot", snapshot).put("gradesSuccessAt", now)
                    if (!gradesOnly) latest.put("successAt", now)
                    if (!gradesOnly || latest.optBoolean("gradesRefreshFailed")) {
                        latest.remove("gradesRefreshFailed")
                        latest.put("error", "").put("errorKind", "").put("errorCode", "").put("httpStatus", 0)
                    }
                    // Do not erase a cooldown or authorization failure reported by another request during this sync.
                    if (latest.optLong("retryAt") == s.optLong("retryAt")) latest.remove("retryAt")
                    if (latest.optBoolean("authorizationError") == s.optBoolean("authorizationError")) {
                        latest.remove("authorizationError")
                    }
                    vault.write(latest)
                    // Publish under the account lock so logout can clear every notification after it completes.
                    try {
                        publish.accept(changes)
                    } catch (ignored: RuntimeException) {
                        /* A delivery failure must not invalidate a committed snapshot. */
                    }
                    return changes
                }
            } catch (e: Exception) {
                synchronized(LOCK) {
                    val latest = vault.read()
                    if (sameAccount(s, latest)) {
                        latest.put("error", message(e)).put("gradesRefreshFailed", gradesOnly)
                        val cause = cause(e)
                        latest.put("errorKind", pl.vistula.checker.core.SyncProgress.errorKind(cause))
                            .put("errorCode", if (cause is UsosClient.ApiException) cause.code else "")
                            .put("httpStatus", if (cause is UsosClient.ApiException) cause.status else 0)
                        if (cause is UsosClient.ApiException && cause.authorization) {
                            latest.put("enabled", false)
                        }
                        if (cause is UsosClient.ApiException) {
                            latest.put("retryAt", max(latest.optLong("retryAt"), cause.retryAt))
                                .put("authorizationError", latest.optBoolean("authorizationError") || cause.authorization)
                        }
                        vault.write(latest)
                    }
                }
                throw e
            }
        }
    }

    /** Older desktop releases persisted demo in the personal vault. Never clear a real account during recovery. */
    fun discardLegacyDemo(): Boolean = synchronized(LOCK) {
        if (vault.read().optString("token") != "demo") false
        else { disconnect(); true }
    }

    fun disconnect() {
        synchronized(LOCK) {
            vault.clear()
            cachedLocalizedStamp = StateCache.NO_STAMP
            cachedLocalizedLang = ""
            cachedLocalizedRaw = null
            try {
                runCatching { onClearAttendance.run() }
            } finally {
                editEpochs[storePath] = Any()
            }
        }
    }

    companion object {
        @JvmField val LOCK: Any = Any()
        private val SYNC_LOCK: Any = Any()
        private val AUTH_LOCK: Any = Any()
        private val editEpochs: MutableMap<String, Any> = HashMap()
        private val IDENTITY_FIELDS = arrayOf("token", "tokenSecret", "key", "secret", "proxyUrl", "proxyToken", "accountSession")

        private fun loginChanged(): IllegalStateException =
            IllegalStateException("Logowanie zostało anulowane lub konto się zmieniło.")

        @JvmStatic
        @Throws(Exception::class)
        fun localizedView(source: JSONObject, language: String?): JSONObject {
            val lang = ApiLanguage.normalize(language)
            val view = JSONObject()
            for (key in UsosParser.sortedKeys(source)) {
                val value = source.opt(key) ?: continue
                when (key) {
                    "snapshot" -> if (value is JSONObject) {
                        val localized = if (lang != "pl") value.optJSONObject("localized")?.optJSONObject(lang) else null
                        if (localized != null) {
                            view.put("snapshot", JSONObject(localized.toString()))
                        } else {
                            val copy = JSONObject(value.toString())
                            copy.remove("localized")
                            view.put("snapshot", copy)
                        }
                    } else {
                        view.put(key, value)
                    }
                    "history" -> if (value is JSONArray) {
                        val out = JSONArray()
                        for (i in 0 until value.length()) {
                            val entry = value.optJSONObject(i)
                            if (entry == null) {
                                out.put(value.opt(i))
                                continue
                            }
                            val translated = entry.optJSONObject("localized")?.optJSONObject(lang)
                            if (translated != null) {
                                out.put(JSONObject(translated.toString()))
                            } else {
                                val copy = JSONObject(entry.toString())
                                copy.remove("localized")
                                out.put(copy)
                            }
                        }
                        view.put("history", out)
                    } else {
                        view.put(key, value)
                    }
                    else -> view.put(key, when (value) {
                        is JSONObject -> JSONObject(value.toString())
                        is JSONArray -> JSONArray(value.toString())
                        else -> value
                    })
                }
            }
            val profiles = source.optJSONObject("profileTranslations")
            val profile = profiles?.optJSONObject(lang)
            if (profile != null) {
                for (key in UsosParser.sortedKeys(profile)) view.put(key, profile.get(key))
            }
            return view
        }

        @Throws(Exception::class)
        private fun profileData(user: JSONObject): JSONObject {
            val fields = JSONObject()
            fields.put("staffStatus", user.optInt("staff_status", -1))
            fields.put("studentStatusCode", user.optInt("student_status", -1))
            val translations = JSONObject()
            for (language in ApiLanguage.SUPPORTED) {
                val profile = ApiLanguage.`in`(language) { UsosParser.userProfile(user) }
                val translated = JSONObject()
                    .put("user", profile.name)
                    .put("studentNumber", profile.studentNumber)
                    .put("email", profile.email)
                    .put("programme", profile.programme)
                    .put("studentStatus", profile.studentStatus)
                    .put("stage", profile.stage)
                    .put("admissionDate", profile.admissionDate)
                    .put("photoUrl", profile.photoUrl)
                translations.put(language, translated)
                if (language == "pl") {
                    for (key in UsosParser.sortedKeys(translated)) fields.put(key, translated.get(key))
                }
            }
            return fields.put("profileTranslations", translations)
        }

        @JvmStatic
        fun sameAccount(expected: JSONObject, current: JSONObject): Boolean =
            current.optString("token").isNotEmpty() && sameSession(expected, current)

        /** Public API reads also work before login. An account switch still invalidates them. */
        fun sameSession(expected: JSONObject, current: JSONObject): Boolean =
            IDENTITY_FIELDS.all { expected.optString(it) == current.optString(it) }

        @JvmStatic
        fun cause(e: Exception): Exception =
            if (e is UsosClient.SyncException && e.cause is Exception) e.cause as Exception else e

        @JvmStatic
        fun message(e: Exception): String {
            if (e is UsosClient.SyncException) {
                return "Etap: " + e.stage + "\n" + message(cause(e))
            }
            if (e is UnknownHostException) return "Brak połączenia z USOS. Sprawdź dostęp do internetu."
            if (e is SocketTimeoutException) return "USOS nie odpowiedział na czas. Spróbuj ponownie."
            if (e is JSONException || e is DateTimeParseException) {
                return "USOS zwrócił niepełne lub nieznane dane. Poprzedni zapis został zachowany."
            }
            if (e is UsosClient.ApiException || e is IllegalStateException || e is IllegalArgumentException) {
                return e.message ?: "Nie udało się wykonać operacji."
            }
            if (e is IOException && e !is VaultUnreadableException) return "Nie udało się pobrać lub zapisać danych. Poprzedni zapis został zachowany."
            return "Nie udało się odczytać bezpiecznego magazynu danych. Spróbuj ponownie lub odłącz konto."
        }
    }
}

