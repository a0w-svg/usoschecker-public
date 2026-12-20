package pl.vistula.checker

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import org.json.JSONObject

/**
 * Validates and probes an optional external HTTPS OAuth signing proxy (e.g. Cloudflare Workers)
 * so USOS Consumer Key and Consumer Secret can stay off client devices.
 */
object ExternalKeyHost {
    private const val MAX_PROBE_BYTES = 16 * 1024

    data class ProbeResult(
        val ok: Boolean,
        val configured: Boolean,
        val status: Int,
        val service: String,
        val message: String
    )

    @JvmStatic
    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Podaj adres HTTPS zewnętrznego serwisu klucza.")
        }
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            throw IllegalArgumentException("Nieprawidłowy adres URL zewnętrznego serwisu.", e)
        }
        if (!"https".equals(uri.scheme, ignoreCase = true)) {
            throw IllegalArgumentException("Zewnętrzny serwis klucza wymaga adresu HTTPS.")
        }
        if (uri.rawUserInfo != null) {
            throw IllegalArgumentException("Adres zewnętrznego serwisu nie może zawierać danych logowania.")
        }
        if (uri.rawQuery != null || uri.rawFragment != null) {
            throw IllegalArgumentException("Podaj sam adres bazowy serwisu, bez parametrów zapytania.")
        }
        val host = uri.host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty() || host.endsWith('.') || isDisallowedHost(host)) {
            throw IllegalArgumentException("Adres zewnętrznego serwisu musi wskazywać publiczny host HTTPS.")
        }
        val rawPath = uri.rawPath?.trimEnd('/').orEmpty()
        if (rawPath.split('/').any { it == ".." || it == "." }) {
            throw IllegalArgumentException("Nieprawidłowa ścieżka w adresie zewnętrznego serwisu.")
        }
        val portPart = if (uri.port != -1 && uri.port != 443) ":${uri.port}" else ""
        val hostPart = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return "https://$hostPart$portPart$rawPath"
    }

    @JvmStatic
    fun tryNormalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return try {
            normalizeUrl(raw)
        } catch (_: IllegalArgumentException) {
            ""
        }
    }

    @JvmStatic
    fun hostLabel(raw: String?): String {
        val normalized = tryNormalize(raw)
        if (normalized.isEmpty()) return ""
        return URI(normalized).host.orEmpty()
    }

    private fun isDisallowedHost(rawHost: String): Boolean {
        val host = rawHost.trim().trimStart('[').trimEnd(']').lowercase(Locale.ROOT)
        if (host.isEmpty() || host.endsWith('.')) return true
        if (!host.contains('.') && !host.contains(':')) return true
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal") ||
            host.endsWith(".localdomain")
        ) {
            return true
        }
        val ipv4Parts = parseIpv4(host)
        if (ipv4Parts != null) {
            return isDisallowedIpv4(ipv4Parts)
        }
        if (isNonStandardNumericIpv4(host)) {
            return true
        }
        if (host.contains(':')) {
            return isDisallowedIpv6(host)
        }
        return false
    }

    private fun isNonStandardNumericIpv4(host: String): Boolean {
        if (host.contains(':')) return false
        val parts = host.split('.')
        if (parts.isEmpty() || parts.size > 4) return false
        val allNumericLike = parts.all { part ->
            part.isNotEmpty() && (part.all { it in '0'..'9' } ||
                ((part.startsWith("0x") || part.startsWith("0X")) && part.length > 2 &&
                    part.substring(2).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }))
        }
        if (!allNumericLike) return false
        if (parts.size < 4) return true
        return parts.any { it.startsWith("0x") || it.startsWith("0X") || (it.length > 1 && it.startsWith('0')) }
    }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part.startsWith('0')) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }

    private fun isDisallowedIpv4(octets: IntArray): Boolean {
        val a = octets[0]
        val b = octets[1]
        if (a == 0 || a == 10 || a == 127 || a >= 224) return true
        if (a == 169 && b == 254) return true
        if (a == 172 && b in 16..31) return true
        if (a == 192 && b == 168) return true
        if (a == 100 && b in 64..127) return true
        return false
    }

    private fun isDisallowedIpv6(host: String): Boolean {
        if (host.contains('%')) return true
        return try {
            val addr = InetAddress.getByName(host)
            isDisallowedAddress(addr)
        } catch (_: Exception) {
            true
        }
    }

    internal fun isDisallowedAddress(addr: InetAddress): Boolean {
        if (addr is Inet4Address) {
            val bytes = addr.address
            return isDisallowedIpv4(intArrayOf(bytes[0].toInt() and 0xFF, bytes[1].toInt() and 0xFF, bytes[2].toInt() and 0xFF, bytes[3].toInt() and 0xFF))
        }
        if (addr is Inet6Address) {
            val bytes = addr.address
            if (bytes.size != 16) return true
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            val w0 = (first shl 8) or second
            val w1 = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
            val uniqueLocal = (first and 0xFE) == 0xFC
            val allZeroPrefix96 = (0 until 12).all { bytes[it].toInt() == 0 }
            val ipv4Translated = (0 until 8).all { bytes[it].toInt() == 0 } &&
                (bytes[8].toInt() and 0xFF) == 0xFF && (bytes[9].toInt() and 0xFF) == 0xFF &&
                bytes[10].toInt() == 0 && bytes[11].toInt() == 0
            val nat64WellKnown = w0 == 0x0064 && w1 == 0xFF9B && (4 until 12).all { bytes[it].toInt() == 0 }
            val nat64Local = w0 == 0x0064 && w1 == 0xFF9B && ((bytes[4].toInt() and 0xFF) == 0) && ((bytes[5].toInt() and 0xFF) == 1)
            val sixToFour = w0 == 0x2002
            val teredo = w0 == 0x2001 && w1 == 0x0000
            val docRange = w0 == 0x2001 && w1 == 0x0DB8
            val discardOnly = w0 == 0x0100 && (2 until 8).all { bytes[it].toInt() == 0 }
            return addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress || uniqueLocal ||
                allZeroPrefix96 || ipv4Translated || nat64WellKnown || nat64Local ||
                sixToFour || teredo || docRange || discardOnly
        }
        return true
    }

    @JvmStatic
    @Throws(IOException::class)
    fun validateResolvedHost(
        rawUrl: String,
        resolver: (String) -> Array<InetAddress> = { host -> InetAddress.getAllByName(host) }
    ) {
        val base = normalizeUrl(rawUrl)
        val host = URI(base).host?.trim()?.trimStart('[')?.trimEnd(']') ?: throw IOException("Nieprawidłowy host zewnętrznego serwisu.")
        val addresses = try {
            resolver(host)
        } catch (e: Exception) {
            throw IOException("Nie udało się zweryfikować adresu serwisu.", e)
        }
        if (addresses.isEmpty() || addresses.any { isDisallowedAddress(it) }) {
            throw IOException("Adres zewnętrznego serwisu wskazuje niedozwolony adres sieciowy.")
        }
    }

    private val DEFAULT_CONNECTIONS = UsosClient.ConnectionSource { url ->
        URI.create(url).toURL().openConnection() as HttpURLConnection
    }

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun probe(
        rawUrl: String,
        accessToken: String = "",
        connections: UsosClient.ConnectionSource = DEFAULT_CONNECTIONS,
        hostResolver: ((String) -> Array<InetAddress>)? = null
    ): ProbeResult {
        val base = normalizeUrl(rawUrl)
        val cleanToken = accessToken.trim()
        if (cleanToken.any { it.isISOControl() }) {
            throw IllegalArgumentException("Token dostępu zawiera niedozwolone znaki sterujące.")
        }
        if (hostResolver != null) {
            validateResolvedHost(base, hostResolver)
        } else if (connections === DEFAULT_CONNECTIONS) {
            validateResolvedHost(base)
        } else {
            val host = URI(base).host?.trim()?.trimStart('[')?.trimEnd(']').orEmpty()
            if (host.contains('%')) {
                throw IOException("Adres zewnętrznego serwisu wskazuje niedozwolony adres sieciowy.")
            }
        }
        val connection = connections.open("$base/health")
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("Cache-Control", "no-store")
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "VistulaChecker/1.12.0")
        if (cleanToken.isNotEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer $cleanToken")
        }
        try {
            val status = connection.responseCode
            if (status in 300..399) {
                throw IOException("Zewnętrzny serwis zwrócił przekierowanie.")
            }
            val input = if (status >= 400) connection.errorStream else connection.inputStream
            val body = if (input == null) "" else input.use { stream ->
                ByteArrayOutputStream().use { out ->
                    val chunk = ByteArray(4096)
                    while (true) {
                        val read = stream.read(chunk)
                        if (read == -1) break
                        if (out.size() + read > MAX_PROBE_BYTES) {
                            throw IOException("Odpowiedź zewnętrznego serwisu jest zbyt duża.")
                        }
                        out.write(chunk, 0, read)
                    }
                    String(out.toByteArray(), StandardCharsets.UTF_8)
                }
            }
            val json = try {
                if (body.trim().startsWith("{")) JSONObject(body) else null
            } catch (_: Exception) {
                null
            }
            return if (status in 200..299 && json != null && json.optBoolean("ok")) {
                ProbeResult(
                    ok = true,
                    configured = json.optBoolean("configured", true),
                    status = status,
                    service = json.optString("service"),
                    message = json.optString("message")
                )
            } else {
                ProbeResult(
                    ok = false,
                    configured = false,
                    status = status,
                    service = json?.optString("service").orEmpty(),
                    message = json?.optString("message").orEmpty()
                )
            }
        } finally {
            connection.disconnect()
        }
    }
}
