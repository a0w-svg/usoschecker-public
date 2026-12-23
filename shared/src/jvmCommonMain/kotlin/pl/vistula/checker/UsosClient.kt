package pl.vistula.checker

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.TreeMap
import java.util.TreeSet
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.function.Consumer
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import pl.vistula.checker.core.ApiFailure
import pl.vistula.checker.core.RequestBudget
import pl.vistula.checker.core.RetryPolicy
import pl.vistula.checker.core.ApiLanguage
import pl.vistula.checker.core.GradeBrowser
import pl.vistula.checker.core.OAuth
import pl.vistula.checker.core.Record
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.core.StudentServices
import pl.vistula.checker.core.TimetableLoader
import pl.vistula.checker.core.UsosParser

class UsosClient @JvmOverloads constructor(
    state: JSONObject,
    private val progress: Consumer<String> = Consumer {},
    private val connections: ConnectionSource = DEFAULT_CONNECTIONS
) {
    private val key: String = state.optString("key")
    private val secret: String = state.optString("secret")
    private val proxyUrl: String = ExternalKeyHost.tryNormalize(state.optString("proxyUrl"))
    private val proxyToken: String = state.optString("proxyToken").trim().also {
        if (it.any(Char::isISOControl)) throw IllegalArgumentException("Token dostępu zawiera niedozwolone znaki sterujące.")
    }
    private val token: String = state.optString("token")
    private val tokenSecret: String = state.optString("tokenSecret")
    private val hasConsumerAuth: Boolean get() = (key.isNotEmpty() && secret.isNotEmpty()) || proxyUrl.isNotEmpty()
    private val scopes: String = StudentServices.normalizeScopes(state.optString("scopes"))
    private val lecturer = pl.vistula.checker.core.AccountRole.lecturer(state)
    private val lecturerOnly = pl.vistula.checker.core.AccountRole.lecturerOnly(state)
    private val planDays: Int = min(TimetableLoader.MAX_DAYS, max(TimetableLoader.MIN_DAYS, state.optInt("planDays", TimetableLoader.MAX_DAYS) / 7 * 7))
    private val rawPreviousSnapshot: JSONObject? = state.optJSONObject("snapshot")
    private val previousSnapshot: Snapshot? by lazy {
        rawPreviousSnapshot?.let { try { Snapshot.from(it) } catch (_: Exception) { null } }
    }
    private val knownLecturers: Map<String, String> = state.optJSONObject("lecturerNames")?.let { obj ->
        val map = TreeMap<String, String>()
        for (k in UsosParser.sortedKeys(obj)) {
            val v = obj.optString(k).trim()
            if (v.isNotEmpty()) map[k] = v
        }
        map
    } ?: emptyMap()

    fun interface ConnectionSource {
        @Throws(IOException::class)
        fun open(url: String): HttpURLConnection
    }

    class Response @JvmOverloads constructor(
        @JvmField val bytes: ByteArray,
        mime: String?,
        @JvmField val status: Int = 200,
        @JvmField val durationMs: Long = 0L
    ) {
        @JvmField val mime: String =
            if (mime == null || mime.trim().isEmpty()) {
                "application/octet-stream"
            } else {
                mime.split(";", limit = 2)[0].trim().lowercase(Locale.ROOT)
            }

        fun binary(): Boolean =
            !(mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") || mime.contains("javascript"))

        fun text(): String = String(bytes, StandardCharsets.UTF_8)
    }

    class ApiException @JvmOverloads constructor(
        @JvmField val status: Int,
        failure: ApiFailure,
        @JvmField val endpoint: String = ""
    ) : IOException(
        when {
            failure.code == "proxy_unauthorized" -> "Zewnętrzny serwis klucza odrzucił token dostępu (HTTP $status)."
            failure.code == "proxy_misconfigured" -> "Zewnętrzny serwis klucza nie ma jeszcze skonfigurowanego klucza USOS (HTTP $status)."
            failure.authorization -> "Sesja USOS wygasła. Połącz konto ponownie."
            status == 401 -> "USOS nie zaakceptował podpisu żądania. Sprawdź klucz aplikacji i zegar telefonu."
            status == 403 -> "Brak uprawnień do tej metody API. Sprawdź zakres zgody w USOS."
            status == 429 -> "USOS ograniczył liczbę żądań. Spróbuj później."
            status == 408 -> "USOS nie zakończył żądania na czas. Spróbuj ponownie."
            status >= 500 -> "Serwer USOS jest chwilowo niedostępny (HTTP $status)."
            else -> "USOS odrzucił żądanie (HTTP $status, ${failure.code}). Sprawdź parametry i uprawnienia."
        }
    ) {
        @JvmField val code: String = failure.code
        @JvmField val authorization: Boolean = failure.authorization
        @JvmField val retryable: Boolean = failure.retryable
        @JvmField val retryAt: Long = failure.retryAt

        constructor(status: Int, code: String) : this(
            status,
            ApiFailure(status, JSONObject(mapOf("code" to code)).toString(), null, System.currentTimeMillis())
        )

        override val message: String
            get() = (super.message ?: "") + (if (endpoint.isEmpty()) "" else "\nMetoda API: $endpoint")
    }

    class SyncException(
        @JvmField val stage: String,
        cause: Exception
    ) : Exception(cause)

    @Throws(Exception::class)
    fun request(
        method: String,
        endpoint: String,
        params: Map<String, String>,
        signed: Boolean,
        suppliedToken: String,
        suppliedSecret: String
    ): String = requestData(method, endpoint, params, signed, suppliedToken, suppliedSecret, null, null).text()

    @Throws(Exception::class)
    fun requestData(
        method: String,
        endpoint: String,
        params: Map<String, String>,
        signed: Boolean,
        suppliedToken: String,
        suppliedSecret: String,
        file: ByteArray?,
        filename: String?
    ): Response = requestDataWithBudget(
        method, endpoint, params, signed, suppliedToken, suppliedSecret, file, filename, RequestBudget(),
        retryable = !endpoint.startsWith("services/oauth/")
    )

    private var pause: (Long) -> Unit = { Thread.sleep(it) }

    /** Replaces the sleep between retries (tests use a no-op); returns this client for chaining. */
    fun withRetryPause(pause: (Long) -> Unit): UsosClient = apply { this.pause = pause }

    private fun requestDataWithBudget(
        method: String, endpoint: String, params: Map<String, String>, signed: Boolean,
        suppliedToken: String, suppliedSecret: String, file: ByteArray?, filename: String?, budget: RequestBudget,
        retryable: Boolean = true
    ): Response {
        var attempt = 0
        while (true) {
            try {
                // Every attempt signs afresh, so the OAuth nonce and timestamp are never reused.
                return requestOnce(method, endpoint, params, signed, suppliedToken, suppliedSecret, file, filename, budget)
            } catch (e: Exception) {
                if (!retryable || !RetryPolicy.retryableNetworkError(e) || !RetryPolicy.allows(method, attempt) || budget.expired() || Thread.currentThread().isInterrupted) throw e
                pause(RetryPolicy.delayMillis(attempt, Math.random()))
                attempt++
            }
        }
    }

    private fun requestOnce(
        method: String, endpoint: String, params: Map<String, String>, signed: Boolean,
        suppliedToken: String, suppliedSecret: String, file: ByteArray?, filename: String?, budget: RequestBudget
    ): Response {
        if (method != "GET" && method != "POST") {
            throw IllegalArgumentException("Obsługiwane są żądania GET i POST.")
        }
        if (file != null && (method != "POST" || file.size > 8 * 1024 * 1024)) {
            throw IllegalArgumentException("Plik wymaga POST i nie może przekraczać 8 MB.")
        }
        val url = path(endpoint)
        val useProxy = signed && proxyUrl.isNotEmpty() && (key.isEmpty() || secret.isEmpty())
        var values: MutableMap<String, String> = TreeMap(params)
        if (signed && !useProxy) {
            if (key.isEmpty() || secret.isEmpty()) {
                throw IllegalStateException("Ta metoda wymaga klucza aplikacji. Dodaj go w ustawieniach.")
            }
            values = TreeMap(OAuth.sign(method, url, values, key, secret, suppliedToken, suppliedSecret))
            if (file != null) {
                // blobbox/put explicitly requires OAuth PLAINTEXT over verified HTTPS.
                values["oauth_signature_method"] = "PLAINTEXT"
                values["oauth_signature"] = OAuth.encode(secret) + "&" + OAuth.encode(suppliedSecret)
            }
        }
        var authorization = ""
        if (file != null && signed && !useProxy) {
            val headers = ArrayList<String>()
            val parameters = values.entries.iterator()
            while (parameters.hasNext()) {
                val parameter = parameters.next()
                if (!parameter.key.startsWith("oauth_")) continue
                headers.add(OAuth.encode(parameter.key) + "=\"" + OAuth.encode(parameter.value) + "\"")
                parameters.remove()
            }
            authorization = "OAuth " + headers.joinToString(", ")
        }
        val encoded = OAuth.query(values)
        val post = method == "POST"
        val startedNanos = System.nanoTime()
        val baseUrl = if (useProxy) "$proxyUrl/proxy/$endpoint" else url
        if (useProxy && connections === DEFAULT_CONNECTIONS) {
            ExternalKeyHost.validateResolvedHost(proxyUrl)
        }
        val connection = connections.open(baseUrl + (if ((post && file == null) || encoded.isEmpty()) "" else "?$encoded"))
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.instanceFollowRedirects = false
        // Authenticated responses must not enter the platform HTTP cache.
        connection.useCaches = false
        connection.setRequestProperty("Cache-Control", "no-store")
        connection.requestMethod = method
        connection.setRequestProperty("User-Agent", "VistulaChecker/1.16.0")
        connection.setRequestProperty("Accept", "application/json, text/plain, */*")
        if (useProxy) {
            connection.setRequestProperty("X-Usos-Sign", "1")
            if (suppliedToken.isNotEmpty()) connection.setRequestProperty("X-Usos-Token", suppliedToken)
            if (suppliedSecret.isNotEmpty()) connection.setRequestProperty("X-Usos-Token-Secret", suppliedSecret)
            if (proxyToken.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $proxyToken")
        } else if (authorization.isNotEmpty()) {
            connection.setRequestProperty("Authorization", authorization)
        }
        try {
            connection.connectTimeout = min(15000, budget.readTimeout())
            connection.readTimeout = budget.readTimeout()
            if (post) {
                connection.doOutput = true
                val body: ByteArray
                if (file != null) {
                    val boundary = "VistulaChecker" + UUID.randomUUID().toString().replace("-", "")
                    connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    val multipart = ByteArrayOutputStream()
                    val safeName = filename?.replace(Regex("[^a-zA-Z0-9._-]"), "_") ?: "upload.bin"
                    multipart.write(
                        (
                            "--$boundary\r\nContent-Disposition: form-data; name=\"data\"; filename=\"$safeName" +
                                "\"\r\nContent-Type: application/octet-stream\r\n\r\n"
                            ).toByteArray(StandardCharsets.UTF_8)
                    )
                    multipart.write(file)
                    multipart.write("\r\n--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
                    body = multipart.toByteArray()
                } else {
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    body = encoded.toByteArray(StandardCharsets.UTF_8)
                }
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { stream -> stream.write(body) }
            }
            connection.readTimeout = budget.readTimeout()
            val status = connection.responseCode
            if (status in 300..399) {
                throw IOException("API zwróciło przekierowanie. Otwórz tę metodę w przeglądarce przez dokumentację.")
            }
            val input = if (status >= 400) connection.errorStream else connection.inputStream
            var result = ""
            var bytes = ByteArray(0)
            if (input != null) {
                input.use { stream ->
                    ByteArrayOutputStream().use { buffer ->
                        val chunk = ByteArray(8192)
                        while (true) {
                            connection.readTimeout = budget.readTimeout()
                            val count = stream.read(chunk)
                            if (count == -1) break
                            if (buffer.size() + count > 8 * 1024 * 1024) {
                                throw IOException("Odpowiedź API przekracza limit 8 MB.")
                            }
                            buffer.write(chunk, 0, count)
                        }
                        bytes = buffer.toByteArray()
                        result = buffer.toString("UTF-8")
                    }
                }
            }
            if (status < 200 || status >= 300) {
                throw ApiException(
                    status,
                    ApiFailure(status, result, connection.getHeaderField("Retry-After"), System.currentTimeMillis()),
                    endpoint
                )
            }
            return Response(bytes, connection.contentType, status, max(0L, (System.nanoTime() - startedNanos) / 1_000_000L))
        } finally {
            connection.disconnect()
        }
    }

    internal fun mailPost(action: MailAction, params: Map<String, String>, file: ByteArray? = null): JSONObject {
        check(token.isNotBlank() && tokenSecret.isNotBlank() && StudentServices.hasScope(scopes, "mailclient"))
        require((file != null) == (action == MailAction.UPLOAD))
        val response = requestDataWithBudget(
            "POST", action.path, params, true, token, tokenSecret, file, params["filename"],
            RequestBudget(), retryable = false
        )
        return JSONObject(response.text()).also { check(!it.has("error")) }
    }

    @Throws(Exception::class)
    fun sendMail(emails: List<String>, subject: String, content: String, language: String,
                 copy: Boolean = false, summary: Boolean = false): String {
        check(token.isNotBlank() && tokenSecret.isNotBlank() && StudentServices.hasScope(scopes, "mailclient"))
        require(emails.isNotEmpty() && emails.all { it.matches(Regex("[^@|,;\\s\\p{Cntrl}]+@[^@|,;\\s\\p{Cntrl}]+")) })
        require(subject.isNotBlank() && subject.length <= 200 && subject.none(Char::isISOControl))
        require(content.isNotBlank() && content.length <= 15000)
        val params = mapOf(
            "emails" to emails.distinct().joinToString("|"),
            "subject" to subject, "content" to content, "content_format" to "plain",
            "send_to_myself" to copy.toString(), "send_summary" to summary.toString(),
            "lang" to if (language == "pl") "pl" else "en"
        )
        val response = requestDataWithBudget(
            "POST", "services/mailclient/create_and_send_message", params, true,
            token, tokenSecret, null, null, RequestBudget(), retryable = false
        )
        return StudentServices.text(JSONObject(response.text()), "message_id").also { check(it.isNotBlank()) }
    }

    @Throws(Exception::class)
    fun get(endpoint: String, params: Map<String, String>): String {
        // After a session, cooldown or network failure the sync is over: start no further requests (in flight ones finish).
        halted?.let { throw it }
        // Several stages are fetched at once; the gate keeps the number of requests in flight below USOS limits.
        gate.acquire()
        try {
            halted?.let { throw it }
            return request("GET", endpoint, params, true, token, tokenSecret)
        } catch (e: ApiException) {
            if (e.authorization || e.retryable || e.status == 401) halt(e)
            throw e
        } catch (e: IOException) {
            // A request cancelled on purpose (a sibling page failed) is not a network failure; a timeout is.
            val cancelled = Thread.currentThread().isInterrupted || (e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException)
            if (!cancelled) halt(e)
            throw e
        } finally {
            gate.release()
        }
    }

    @Volatile private var halted: Exception? = null
    @Volatile private var haltedStage: String? = null

    /** Label of the prefetched stage the current thread works for (inherited by threads it starts). */
    private val stageOfThread = InheritableThreadLocal<String?>()

    @Synchronized private fun halt(failure: Exception) {
        if (halted == null) {
            halted = failure
            haltedStage = stageOfThread.get()
        }
    }

    private var parallelism = MAX_PARALLEL_REQUESTS
    private var gate = Semaphore(MAX_PARALLEL_REQUESTS)

    /**
     * How many stages of a sync may run at once. 1 keeps the strictly sequential order (nothing is requested after a
     * failure, as before); the default is [MAX_PARALLEL_REQUESTS]. Returns this client for chaining.
     */
    fun withParallelism(count: Int): UsosClient = apply {
        parallelism = count.coerceIn(1, MAX_PARALLEL_REQUESTS)
        gate = Semaphore(parallelism)
    }

    /**
     * A request started ahead of the code that needs it. Without an executor it runs on first [await], in the order the
     * sequential code would have made it. [await] rethrows the request's own exception.
     */
    private class Ahead<T>(private val future: Future<T>?, private val lazy: (() -> T)?) {
        private var done = false
        private var value: T? = null

        @Suppress("UNCHECKED_CAST")
        @Throws(Exception::class)
        fun await(): T {
            if (future == null) {
                if (!done) {
                    value = lazy!!.invoke()
                    done = true
                }
                return value as T
            }
            return try {
                future.get()
            } catch (e: ExecutionException) {
                throw (e.cause as? Exception) ?: e
            }
        }
    }

    private fun <T> ahead(executor: ExecutorService?, label: String, block: () -> T): Ahead<T> =
        if (executor == null) Ahead(null, block) else Ahead(
            executor.submit(Callable {
                stageOfThread.set(label)
                try {
                    block()
                } finally {
                    stageOfThread.remove()
                }
            }),
            null,
        )

    @Throws(Exception::class)
    fun begin(scopes: String?, callback: String = "oob"): Map<String, String> {
        val params = HashMap<String, String>()
        params["oauth_callback"] = callback
        val normalized = StudentServices.normalizeScopes(scopes)
        if (normalized.isNotEmpty()) params["scopes"] = normalized
        val result = OAuth.form(request("GET", "services/oauth/request_token", params, true, "", ""))
        if ("true" != result["oauth_callback_confirmed"]) {
            throw IOException("USOS nie potwierdził protokołu OAuth 1.0a.")
        }
        return result
    }

    @Throws(Exception::class)
    fun finish(state: JSONObject, pin: String?): Map<String, String> {
        val cleanPin = pin?.trim()?.replace(Regex("\\s+"), "") ?: ""
        return OAuth.form(
            request(
                "GET",
                "services/oauth/access_token",
                mapOf("oauth_verifier" to cleanPin),
                true,
                state.getString("requestToken"),
                state.getString("requestSecret")
            )
        )
    }

    @Throws(Exception::class)
    fun explore(
        metadata: JSONObject,
        params: Map<String, String>,
        method: String,
        file: ByteArray?,
        filename: String?
    ): Response {
        val auth = metadata.getJSONObject("auth_options"); if (pl.vistula.checker.core.ApiCatalog.lecturerWriteMethod(metadata.optString("name")) && !lecturer) throw IllegalStateException("Ta metoda zapisu jest dostępna wyłącznie dla konta wykładowcy.")
        for (name in params.keys) {
            if (name.startsWith("oauth_")) {
                throw IllegalArgumentException("Parametry OAuth są zarządzane przez aplikację. Do logowania użyj ekranu Konto.")
            }
        }
        if (file != null && !metadata.getString("name").matches(Regex("services/blobbox/put(?:_unsigned)?"))) {
            throw IllegalArgumentException("Ta metoda nie obsługuje plików multipart.")
        }
        var sign = auth.optString("consumer") != "ignored" && hasConsumerAuth
        if (auth.optString("token") == "required" && token.isEmpty()) {
            throw IllegalStateException("Ta metoda wymaga połączenia konta USOS.")
        }
        if (auth.optString("consumer") == "required") sign = true
        val useToken = auth.optString("token") != "ignored"
        val target = metadata.getString("name")
        return requestDataWithBudget(
            if (file == null) method else "POST",
            target,
            params,
            sign,
            if (useToken) token else "",
            if (useToken) tokenSecret else "",
            file,
            filename,
            RequestBudget(),
            retryable = !target.startsWith("services/oauth/") && target in pl.vistula.checker.core.ApiReadMethods.names
        )
    }

    @Volatile private var stage = "Rozpoczęcie synchronizacji"

    private fun reportProgress(message: String) {
        stage = message + (if (message.startsWith("Pobieranie planu")) " · tt/student" else "")
        progress.accept(message)
    }

    @Throws(Exception::class)
    fun snapshot(): Snapshot = try {
        fetchSnapshot()
    } catch (e: Exception) {
        // A failure raised by a prefetched stage keeps that stage's name even if another stage was awaited first.
        throw SyncException(if (halted === e) (haltedStage ?: stage) else stage, e)
    }

    private fun interface SnapshotParser {
        @Throws(Exception::class)
        fun parse(snapshot: Snapshot)
    }

    @Throws(Exception::class)
    private fun fetchSnapshot(): Snapshot {
        for (required in if (lecturerOnly) emptyList() else listOf("grades", "studies")) {
            if (!StudentServices.hasScope(scopes, required)) {
                throw IllegalStateException(
                    "Brak zakresu zgody „$required”. Połącz konto ponownie z zakresami grades|studies|offline_access."
                )
            }
        }
        val start = LocalDate.now(ZONE).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val s = Snapshot(start.toString(), start.plusDays(planDays.toLong()).toString())
        for (language in arrayOf("en", "uk")) s.localized[language] = Snapshot(s.start, s.end)
        if (lecturerOnly) {
            loadTimetable(s, start)
            return s
        }
        val executor = if (parallelism > 1) Executors.newFixedThreadPool(PREFETCH_THREADS) { r -> Thread(r, "usos-prefetch").apply { isDaemon = true } } else null
        try {
            return fetchStudentData(s, start, executor)
        } finally {
            executor?.shutdownNow()
        }
    }

    /** The student snapshot. Independent stages are requested up front and awaited where the data is needed. */
    @Throws(Exception::class)
    private fun fetchStudentData(s: Snapshot, start: LocalDate, executor: ExecutorService?): Snapshot {
        val paymentsWanted = StudentServices.hasScope(scopes, "payments")
        val ectsAhead = ahead(executor, "Pobieranie punktów ECTS · courses/user_ects_points") { get("services/courses/user_ects_points", emptyMap()) }
        val accountsAhead = if (paymentsWanted) ahead(executor, "Pobieranie subkont studenta · payments/user_accounts") { get("services/payments/user_accounts", emptyMap()) } else null
        val paymentsAhead = if (paymentsWanted) ahead(executor, "Pobieranie należności i rat · payments/user_payments") { get(
                    "services/payments/user_payments",
                    mapOf(
                        "fields" to "id|description|type|state|account_number|payment_deadline|total_amount|saldo_amount|currency|chosen_installment_plan[id|currency|installments[amount|payment_date|description|number]]"
                    )
                ) } else null
        val thesesAhead = ahead(executor, "Pobieranie prac dyplomowych · theses/user") {
            val user = JSONObject(get("services/users/user", mapOf("fields" to "id")))
            val userId = StudentServices.text(user, "id")
            if (userId.isBlank()) throw JSONException("Missing user ID")
            JSONObject(get(
                "services/theses/user",
                mapOf("user_id" to userId, "fields" to "authored_theses[id|title|titles|supervisors[first_name|last_name]]")
            ))
        }
        val testsAhead = if (StudentServices.hasScope(scopes, "crstests")) ahead(executor, "Pobieranie sprawdzianów cząstkowych · crstests/participant2") { get(
                        "services/crstests/participant2",
                        mapOf(
                            "active_terms_only" to "false",
                            "fields" to "course_edition[course[id|name]|term[id]]|root[id|type|results_visible_to_students|subnodes_deep[id|parent_id|name|type|results_visible_to_students]]"
                        )
                    ) } else null
        val newsAhead = ahead(executor, "Pobieranie komunikatów uczelni · news/search") { get(
                "services/news/search",
                mapOf("num" to "10", "fields" to "items[article[id|title|publication_date|author|headline_html|content_html]]")
            ) }
        val timetableAhead = ahead(executor, "Pobieranie planu · tt/student") { fetchTimetable(start) { } }

        reportProgress("Pobieranie semestrów · courses/user")
        val editions = JSONObject(
            get(
                "services/courses/user",
                mapOf("active_terms_only" to "false", "fields" to "course_editions[course_id|course_name]")
            )
        ).getJSONObject("course_editions")
        val terms = UsosParser.sortedKeys(editions)

        reportProgress("Pobieranie punktów ECTS · courses/user_ects_points")
        var ectsPoints: Map<String, Double> = emptyMap()
        try {
            val ectsRaw = ectsAhead.await()
            ectsPoints = UsosParser.ectsPoints(JSONObject(ectsRaw))
        } catch (e: Exception) {
            optionalFailure(e)
        }

        reportProgress("Pobieranie kalendarza semestrów · terms/terms")
        val points = ectsPoints
        parseLanguages(s) { variant -> variant.courses.addAll(UsosParser.courseEditions(editions, points)) }
        try {
            if (terms.isNotEmpty()) {
                val termsRaw = get(
                    "services/terms/terms",
                    mapOf("term_ids" to terms.joinToString("|"))
                )
                parseLanguages(s) { variant -> variant.terms.putAll(UsosParser.academicTerms(JSONObject(termsRaw))) }
            }
        } catch (e: Exception) {
            optionalFailure(e)
        }

        var accountsRaw: Any? = null
        var paymentsScopeMissing = !StudentServices.hasScope(scopes, "payments")
        var paymentsNotice = if (paymentsScopeMissing) {
            "Brak zgody na płatności (zakres 'payments'). Dodaj zakres i połącz konto ponownie."
        } else {
            ""
        }
        if (!paymentsScopeMissing) {
            reportProgress("Pobieranie subkont studenta · payments/user_accounts")
            try {
                val accRaw = accountsAhead!!.await()
                accountsRaw = JSONTokener(accRaw).nextValue()
            } catch (e: ApiException) {
                if (e.status == 403 && !e.authorization) {
                    paymentsScopeMissing = true
                    paymentsNotice = "Brak uprawnień do modułu płatności (wymagany zakres 'payments')."
                } else {
                    throw e
                }
            }
        }
        var paymentsRaw: Any? = null
        if (!paymentsScopeMissing) {
            reportProgress("Pobieranie należności i rat · payments/user_payments")
            try {
                val payRaw = paymentsAhead!!.await()
                paymentsRaw = JSONTokener(payRaw).nextValue()
            } catch (e: ApiException) {
                if (e.status == 403 && !e.authorization) {
                    paymentsScopeMissing = true
                    paymentsNotice = "Brak uprawnień do modułu płatności (wymagany zakres 'payments')."
                } else {
                    throw e
                }
            }
        }
        val accountData = accountsRaw
        val paymentData = paymentsRaw
        val missingPayments = paymentsScopeMissing
        val paymentMessage = paymentsNotice
        parseLanguages(s) { variant ->
            variant.payments = UsosParser.payments(accountData, paymentData, missingPayments,
                if (paymentMessage.isEmpty()) "" else ApiLanguage.label(paymentMessage,
                    "Payment access is unavailable. Enable the payments scope and reconnect your account.",
                    "Немає доступу до платежів. Увімкніть дозвіл payments і підключіть обліковий запис знову."))
        }

        reportProgress("Pobieranie prac dyplomowych · theses/user")
        try {
            val thesesRaw = thesesAhead.await()
            if (thesesRaw.optJSONArray("authored_theses") == null) throw JSONException("Missing authored theses")
            parseLanguages(s) { variant -> variant.thesis = UsosParser.thesis(thesesRaw) }
        } catch (e: Exception) {
            optionalFailure(e)
            parseLanguages(s) { variant -> variant.serviceErrors["theses"] = SharedRepository.message(e) }
        }

        if (StudentServices.hasScope(scopes, "crstests")) {
            reportProgress("Pobieranie sprawdzianów cząstkowych · crstests/participant2")
            try {
                val tests = JSONArray(testsAhead!!.await())
                enrichCourseTestNodes(tests)
                parseLanguages(s) { variant ->
                    variant.tests.addAll(UsosParser.courseTestTrees(tests, UsosParser.courseNames(editions)))
                }
            } catch (e: Exception) {
                optionalFailure(e)
                parseLanguages(s) { variant -> variant.serviceErrors["crstests"] = "incomplete" }
            }
        } else {
            parseLanguages(s) { variant -> variant.serviceErrors["crstests"] = "crstests" }
        }

        reportProgress("Pobieranie komunikatów uczelni · news/search")
        try {
            val newsRaw = newsAhead.await()
            parseLanguages(s) { variant -> variant.news.addAll(UsosParser.newsArticles(JSONTokener(newsRaw).nextValue())) }
        } catch (e: Exception) {
            optionalFailure(e)
            parseLanguages(s) { variant -> variant.serviceErrors["news"] = SharedRepository.message(e) }
        }

        loadGrades(s, editions, terms, points)
        reportProgress("Pobieranie planu · tt/student")
        applyTimetable(s, timetableAhead.await())
        enrichGradeUnits(s)
        for (translation in s.localized.values) {
            for (record in translation.records.values) {
                val canonical = s.records[record.id]
                if (canonical != null) {
                    record.metadata.put(
                        "classTypeCanonical",
                        if (canonical.kind == "ocena") GradeBrowser.classType(canonical, s) else canonical.optMeta("classType")
                    )
                }
            }
        }
        return s
    }

    /** Refresh only protocols. A timetable or payment outage must not block this path. */
    fun gradesOnly(): Snapshot = try {
        check(!lecturerOnly && StudentServices.hasScope(scopes, "grades")) {
            "Brak zgody na oceny. Połącz konto ponownie z zakresem grades."
        }
        reportProgress("Pobieranie semestrów · courses/user")
        val editions = JSONObject(get("services/courses/user", mapOf(
            "active_terms_only" to "false", "fields" to "course_editions[course_id|course_name]"
        ))).getJSONObject("course_editions")
        val terms = UsosParser.sortedKeys(editions)
        val today = LocalDate.now(ZONE).toString()
        val snapshot = previousSnapshot?.let { Snapshot.from(it.json()) } ?: Snapshot(today, today)
        for (lang in listOf("en", "uk")) {
            if (lang !in snapshot.localized) snapshot.localized[lang] = Snapshot.from(snapshot.json().apply { remove("localized") })
        }
        val points = snapshot.courses.filter { it.ects.isFinite() }.associate {
            (it.term + "\u0000" + it.optMeta("courseId")) to it.ects
        }
        for (term in terms) editions.getJSONArray(term)
        if (snapshot.records.values.any { it.kind == "ocena" && it.term !in terms }) {
            throw IOException("USOS zwrócił niepełny zestaw semestrów.")
        }
        parseLanguages(snapshot) { variant ->
            variant.records.entries.removeAll { it.value.kind == "ocena" }
            variant.courses.clear()
            variant.courses.addAll(UsosParser.courseEditions(editions, points))
        }
        loadGrades(snapshot, editions, terms, points)
        // Keep previously resolved labels for unchanged course units.
        for ((language, variant) in snapshot.localized + ("pl" to snapshot)) {
            val old = previousSnapshot?.forLanguage(language)
            for (record in variant.records.values) {
                if (record.kind != "ocena") continue
                val prior = old?.records?.get(record.id)
                val author = record.optMeta("modificationAuthor")
                if (author.isNotBlank()) {
                    val authorName = knownLecturers[author]
                        ?: prior?.takeIf { it.optMeta("modificationAuthor") == author }?.optMeta("modificationAuthorName")
                    if (!authorName.isNullOrBlank()) record.metadata.put("modificationAuthorName", authorName)
                }
                if (prior == null || prior.optMeta("unitId") != record.optMeta("unitId")) continue
                for (key in listOf("classType", "classTypeSource", "classTypeCanonical", "classTypeId", "unitData")) {
                    if (!record.metadata.has(key) && prior.metadata.has(key)) record.metadata.put(key, prior.metadata.get(key))
                }
            }
        }
        snapshot
    } catch (e: Exception) {
        throw SyncException(stage, e)
    }

    private fun loadGrades(s: Snapshot, editions: JSONObject, terms: List<String>, points: Map<String, Double>) {
        // Batch term IDs to avoid URL limits; every batch must succeed before commit.
        var i = 0
        while (i < terms.size) {
            reportProgress("Pobieranie ocen · grades/terms2")
            val batch = terms.subList(i, min(terms.size, i + 8))
            val grades = JSONObject(
                get(
                    "services/grades/terms2",
                    mapOf(
                        "term_ids" to batch.joinToString("|"),
                        "fields" to "exam_id|exam_session_number|value_symbol|passes|value_description|counts_into_average|grade_type_id|date_modified|date_acquisition|modification_author|comment"
                    )
                )
            )
            for (term in batch) {
                if (!grades.has(term) || grades.isNull(term)) {
                    throw IOException("USOS zwrócił niepełny zestaw ocen.")
                }
            }
            parseLanguages(s) { variant -> UsosParser.grades(variant, grades, UsosParser.courseNames(editions), points) }
            i += 8
        }
    }

    // Keep the existing snapshot field for offline data. The current API separates
    // result visibility from rules visibility. Only the former permits reading grades.
    private fun normalizeResultVisibility(node: JSONObject) {
        if (node.has("results_visible_to_students")) {
            node.put("visible_for_students", node.get("results_visible_to_students"))
        }
        if (node.opt("visible_for_students") !is Boolean) throw JSONException("Missing course-test visibility")
    }

    /** The nested selector exposes only primary fields; retrieve visible result details separately. */
    private fun enrichCourseTestNodes(tests: JSONArray) {
        val budget = RequestBudget(durationMs = 20_000L)
        val wantedByTerm = ArrayList<Pair<String, Pair<String, JSONObject>>>()
        var totalNodes = 0
        for (i in 0 until tests.length()) {
            val testObj = tests.getJSONObject(i)
            val termId = StudentServices.text(testObj.optJSONObject("course_edition")?.optJSONObject("term"), "id")
            val root = testObj.getJSONObject("root")
            val rootId = StudentServices.text(root, "id")
            if (rootId.isBlank()) throw JSONException("Missing course-test root ID")
            if (root.has("type") && StudentServices.text(root, "type") != "root") throw JSONException("Invalid course-test root type")
            normalizeResultVisibility(root)
            if (!root.optBoolean("visible_for_students", true)) continue
            root.remove("task_node_details")
            root.remove("grade_node_details")
            root.remove("students_points")
            root.remove("subnodes")
            val nodes = LinkedHashMap<String, JSONObject>()
            nodes[rootId] = root
            val children = root.optJSONArray("subnodes_deep") ?: throw JSONException("Missing course-test tree")
            totalNodes += children.length()
            if (totalNodes > 1000) throw JSONException("Too many course-test nodes")
            for (j in 0 until children.length()) {
                val node = children.getJSONObject(j)
                val id = StudentServices.text(node, "id")
                if (id.isBlank() || nodes.put(id, node) != null) throw JSONException("Invalid course-test node ID")
                normalizeResultVisibility(node)
                node.remove("task_node_details")
                node.remove("grade_node_details")
                node.remove("students_points")
                if ((!node.isNull("subnodes") && node.has("subnodes")) ||
                    (!node.isNull("subnodes_deep") && node.has("subnodes_deep"))) {
                    throw JSONException("Unexpected nested course-test tree")
                }
                node.remove("subnodes")
                node.remove("subnodes_deep")
            }
            for ((id, node) in nodes) {
                if (id == rootId) continue
                val type = node.optString("type")
                if (type !in setOf("folder", "task", "grade")) throw JSONException("Invalid course-test node type")
                var current = node
                val visited = HashSet<String>()
                var visible = true
                while (true) {
                    val currentId = StudentServices.text(current, "id")
                    if (!visited.add(currentId)) throw JSONException("Invalid course-test ancestry")
                    if (!current.optBoolean("visible_for_students", true)) visible = false
                    if (currentId == rootId) break
                    val parent = StudentServices.text(current, "parent_id")
                    current = nodes[parent] ?: throw JSONException("Missing course-test ancestor")
                    if (parent != rootId && current.optString("type") != "folder") throw JSONException("Invalid course-test parent")
                }
                if (visible && type in setOf("task", "grade")) wantedByTerm.add(termId to (id to node))
            }
        }
        val wanted = LinkedHashMap<String, MutableList<JSONObject>>()
        // Prioritize newest academic terms and cap detail fetches gracefully instead of discarding all coursework.
        for ((_, pair) in wantedByTerm.sortedByDescending { it.first }) {
            val (id, node) = pair
            if (id !in wanted && wanted.size >= 50) {
                node.put("visible_for_students", false)
                continue
            }
            wanted.getOrPut(id) { ArrayList() }.add(node)
        }
        val detailFields = "id|parent_id|type|results_visible_to_students|task_node_details[points_max|students_points[points|last_changed]]|grade_node_details[students_grade[grade_value[symbol]|last_changed]]"
        fun fetchNodeDetail(id: String): JSONObject {
            if (budget.expired()) throw JSONException("Course-test detail time limit exceeded")
            halted?.let { throw it }
            gate.acquire()
            try {
                halted?.let { throw it }
                if (budget.expired()) throw JSONException("Course-test detail time limit exceeded")
                return JSONObject(requestDataWithBudget("GET", "services/crstests/node2", mapOf("node_id" to id, "fields" to detailFields),
                    true, token, tokenSecret, null, null, budget).text())
            } catch (e: SocketTimeoutException) {
                throw JSONException("Course-test details timed out")
            } catch (e: ApiException) {
                if (e.authorization || e.retryable || e.status == 401) halt(e)
                throw e
            } finally {
                gate.release()
            }
        }
        val detailsById = LinkedHashMap<String, JSONObject>()
        if (parallelism > 1 && wanted.size > 1) {
            val pool = Executors.newFixedThreadPool(min(parallelism, wanted.size)) { r -> Thread(r, "usos-crstests").apply { isDaemon = true } }
            try {
                val futures = wanted.keys.associateWith { id -> pool.submit(Callable { fetchNodeDetail(id) }) }
                for ((id, future) in futures) {
                    try {
                        detailsById[id] = future.get()
                    } catch (e: ExecutionException) {
                        throw (e.cause as? Exception) ?: e
                    }
                }
            } finally {
                pool.shutdownNow()
            }
        } else {
            for (id in wanted.keys) {
                detailsById[id] = fetchNodeDetail(id)
            }
        }
        for ((id, nodes) in wanted) {
            val detail = detailsById.getValue(id)
            if (StudentServices.text(detail, "id") != id) throw JSONException("Course-test node changed")
            normalizeResultVisibility(detail)
            if (!detail.optBoolean("visible_for_students", true)) {
                nodes.forEach { it.put("visible_for_students", false) }
                continue
            }
            for (node in nodes) {
                if (StudentServices.text(detail, "parent_id") != StudentServices.text(node, "parent_id") ||
                    StudentServices.text(detail, "type") != StudentServices.text(node, "type")) throw JSONException("Course-test node changed")
                val required = if (node.optString("type") == "task") "task_node_details" else "grade_node_details"
                if (detail.optJSONObject(required) == null) throw JSONException("Missing course-test details")
            }
            for (node in nodes) {
                val field = if (node.optString("type") == "task") "task_node_details" else "grade_node_details"
                node.put(field, detail.getJSONObject(field))
            }
        }
        if (budget.expired()) throw JSONException("Course-test detail time limit exceeded")
    }

    /** Lecturer accounts: no other stages, so the timetable is fetched and applied in one go with live progress. */
    @Throws(Exception::class)
    private fun loadTimetable(s: Snapshot, start: LocalDate) {
        applyTimetable(s, fetchTimetable(start) { reportProgress(it) })
    }

    private class Timetable(val weeks: List<JSONArray>, val lecturerNames: Map<String, String>)

    /** Network part of the timetable: every week page and the lecturers' names. Safe to run on another thread. */
    @Throws(Exception::class)
    private fun fetchTimetable(start: LocalDate, progress: (String) -> Unit): Timetable {
        val weeks = TimetableLoader.load(
            start,
            planDays,
            { pageStart, days ->
                JSONArray(
                    get(
                        when {
                            lecturerOnly || (lecturer && !StudentServices.hasScope(scopes, "studies")) -> "services/tt/staff"
                            lecturer -> "services/tt/user"
                            else -> "services/tt/student"
                        },
                        mapOf(
                            "start" to pageStart.toString(),
                            "days" to days.toString(),
                            "fields" to "type|start_time|end_time|name|course_name|course_id|unit_id|group_number|cgwm_id|sm_id|room_number|room_id|building_name|building_id|classtype_name|classtype_id|lecturer_ids|frequency|url|classgroup_profile_url"
                        )
                    )
                )
            },
            Consumer { progress(it) }
        )
        progress("Pobieranie nazwisk prowadzących · users/users")
        val lecturerNames = resolveLecturers(
            weeks,
            { ids ->
                JSONObject(
                    get(
                        "services/users/users",
                        mapOf("user_ids" to ids.joinToString("|"), "fields" to "first_name|last_name")
                    )
                )
            },
            knownLecturers
        )
        return Timetable(weeks, lecturerNames)
    }

    /** Parsing part of the timetable; runs on the sync thread so records keep their order and updates only changes. */
    @Throws(Exception::class)
    private fun applyTimetable(s: Snapshot, timetable: Timetable) {
        reportProgress("Odczyt planu zajęć · " + if (lecturer) "tt/user" else "tt/student")
        s.lecturerNames.putAll(knownLecturers)
        s.lecturerNames.putAll(timetable.lecturerNames)
        for (rows in timetable.weeks) {
            parseLanguages(s) { variant -> UsosParser.timetable(variant, rows, timetable.lecturerNames) }
        }
        s.applyTimetableDelta(previousSnapshot)
    }

    private fun enrichGradeUnits(snapshot: Snapshot) {
        val unitIds = ArrayList(
            snapshot.records.values
                .filter { it.kind == "ocena" }
                .map { it.optMeta("unitId") }
                .filter { it.isNotEmpty() }
                .toCollection(TreeSet())
        )
        var types = JSONObject()
        if (unitIds.isNotEmpty()) {
            reportProgress("Rozpoznawanie typów zajęć · courses/units")
            try {
                types = JSONObject(request("GET", "services/courses/classtypes_index", emptyMap(), false, "", ""))
            } catch (e: Exception) {
                optionalFailure(e)
            }
        }
        var i = 0
        while (i < unitIds.size) {
            val batch = unitIds.subList(i, min(i + 50, unitIds.size))
            try {
                val units = JSONObject(
                    get(
                        "services/courses/units",
                        mapOf(
                            "unit_ids" to batch.joinToString("|"),
                            "fields" to "id|course_name|course_id|term_id|classtype_id|homepage_url|profile_url"
                        )
                    )
                )
                val definitions = types
                parseLanguages(snapshot) { variant ->
                    for (grade in variant.records.values) {
                        val unit = units.optJSONObject(grade.optMeta("unitId"))
                        if (grade.kind != "ocena" || unit == null) continue
                        grade.metadata.put("unitData", JSONObject(unit.toString()))
                        val typeId = StudentServices.text(unit, "classtype_id")
                        if (typeId.isNotEmpty()) grade.metadata.put("classTypeId", typeId)
                        val definition = definitions.optJSONObject(typeId)
                        val name = if (definition == null) "" else StudentServices.localized(definition.opt("name"))
                        if (name.isNotEmpty()) {
                            grade.metadata.put("classType", name).put("classTypeSource", "unit_api")
                        }
                    }
                }
            } catch (e: Exception) {
                optionalFailure(e)
            }
            i += 50
        }
        // Resolve editor IDs independently; reuse known/timetable lecturer names and only fetch unknown IDs.
        val resolvedNames = TreeMap<String, String>(knownLecturers)
        resolvedNames.putAll(snapshot.lecturerNames)
        val authors = ArrayList(
            snapshot.records.values
                .filter { it.kind == "ocena" }
                .map { it.optMeta("modificationAuthor") }
                .filter { it.isNotEmpty() }
                .toCollection(TreeSet())
        )
        val missingAuthors = ArrayList(authors.filter { !resolvedNames.containsKey(it) })
        var j = 0
        while (j < missingAuthors.size) {
            try {
                val names = UsosParser.lecturerNames(
                    JSONObject(
                        get(
                            "services/users/users",
                            mapOf(
                                "user_ids" to missingAuthors.subList(j, min(j + 50, missingAuthors.size)).joinToString("|"),
                                "fields" to "first_name|last_name"
                            )
                        )
                    )
                )
                resolvedNames.putAll(names)
            } catch (e: Exception) {
                optionalFailure(e)
            }
            j += 50
        }
        if (authors.isNotEmpty() && resolvedNames.isNotEmpty()) {
            parseLanguages(snapshot) { variant ->
                for (grade in variant.records.values) {
                    val name = resolvedNames[grade.optMeta("modificationAuthor")]
                    if (!name.isNullOrEmpty()) grade.metadata.put("modificationAuthorName", name)
                }
            }
        }
        snapshot.lecturerNames.putAll(resolvedNames)
    }

    fun interface LecturerSource {
        @Throws(Exception::class)
        fun fetch(ids: List<String>): JSONObject
    }

    companion object {
        /** Requests in flight at once during a sync (stages are fetched in parallel; USOS limits bursts). */
        private const val MAX_PARALLEL_REQUESTS = 4
        private const val PREFETCH_THREADS = 4

        const val BASE: String = "https://usosapps.vistula.edu.pl/"
        @JvmField val ZONE: ZoneId = ZoneId.of("Europe/Warsaw")

        @JvmStatic
        fun path(path: String): String {
            if (!path.matches(Regex("services/(?:[a-z0-9_]+/)+[a-z0-9_]+"))) {
                throw IllegalArgumentException("Nieprawidłowa nazwa metody USOS API.")
            }
            return BASE + path
        }

        @JvmStatic
        fun profileFields(state: JSONObject): String {
            val scopes = state.optString("scopes")
            var fields = "id|first_name|last_name|student_status|staff_status"
            if (StudentServices.hasScope(scopes, "studies")) {
                fields += "|student_number|student_programmes[programme[name]|admission_date|stages|status]"
            }
            if (StudentServices.hasScope(scopes, "email")) fields += "|email"
            if (StudentServices.hasScope(scopes, "photo")) fields += "|photo_urls[200x200]"
            return fields
        }

        @Throws(Exception::class)
        private fun parseLanguages(snapshot: Snapshot, parser: SnapshotParser) {
            for (language in ApiLanguage.SUPPORTED) {
                val target = snapshot.forLanguage(language)
                ApiLanguage.`in`(language) {
                    parser.parse(target)
                    null
                }
            }
        }

        private val DEFAULT_CONNECTIONS = ConnectionSource { url -> java.net.URI.create(url).toURL().openConnection() as HttpURLConnection }

        @Throws(Exception::class)
        private fun optionalFailure(failure: Exception) {
            // Optional modules may be unavailable, but session expiry and server cooldowns apply to the whole sync.
            if (failure is ApiException) {
                if (failure.authorization || failure.retryable || failure.status == 401) throw failure
            } else if (failure is IOException) {
                throw failure
            }
        }

        @JvmStatic
        @JvmOverloads
        @Throws(Exception::class)
        fun resolveLecturers(
            weeks: List<JSONArray>,
            source: LecturerSource,
            known: Map<String, String> = emptyMap()
        ): Map<String, String> {
            val unique = TreeSet<String>()
            for (week in weeks) unique.addAll(UsosParser.lecturerIds(week))
            val names = TreeMap<String, String>(known)
            val ids = ArrayList(unique.filter { !names.containsKey(it) })
            var i = 0
            while (i < ids.size) {
                val batch = ids.subList(i, min(i + 50, ids.size))
                val users = source.fetch(batch)
                for (id in batch) {
                    if (!users.has(id)) throw IOException("USOS zwrócił niepełne dane prowadzących.")
                }
                names.putAll(UsosParser.lecturerNames(users))
                i += 50
            }
            return names
        }
    }
}

