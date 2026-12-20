package pl.vistula.checker

import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.LinkOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.time.Instant
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject
import pl.vistula.checker.core.Change
import pl.vistula.checker.core.ReminderPlanner
import pl.vistula.checker.core.Snapshot

/** Desktop storage and platform services for Windows, macOS, and Linux. */
object DesktopPlatform {
    @JvmStatic
    fun defaultDataDir(): File {
        val os = System.getProperty("os.name", "").lowercase(Locale.ROOT)
        val home = System.getProperty("user.home", ".")
        val dir = when {
            os.contains("win") -> {
                val localAppData = System.getenv("LOCALAPPDATA")
                if (!localAppData.isNullOrBlank()) File(localAppData, "VistulaChecker")
                else File(home, "AppData/Local/VistulaChecker")
            }
            os.contains("mac") -> File(home, "Library/Application Support/VistulaChecker")
            else -> {
                val xdg = System.getenv("XDG_DATA_HOME")
                if (!xdg.isNullOrBlank()) File(xdg, "vistula-checker")
                else File(home, ".local/share/vistula-checker")
            }
        }
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    internal fun restrictPermissions(file: File) {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) throw IOException("Symbolic links are not allowed for private storage")
        if (path.fileSystem.supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(if (file.isDirectory) "rwx------" else "rw-------"))
        } else {
            val acl = Files.getFileAttributeView(path, java.nio.file.attribute.AclFileAttributeView::class.java, LinkOption.NOFOLLOW_LINKS)
                ?: throw IOException("Private storage permissions are unsupported")
            val owner = acl.owner
            val entry = java.nio.file.attribute.AclEntry.newBuilder()
                .setType(java.nio.file.attribute.AclEntryType.ALLOW).setPrincipal(owner)
                .setPermissions(java.util.EnumSet.allOf(java.nio.file.attribute.AclEntryPermission::class.java)).build()
            acl.acl = listOf(entry)
        }
    }

    internal fun readPrivate(file: File, maxBytes: Int): ByteArray {
        restrictPermissions(file)
        if (Files.size(file.toPath()) > maxBytes) throw IOException("Private storage exceeds its size limit")
        return Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { stream ->
            val bytes = stream.readNBytes(maxBytes + 1)
            if (bytes.size > maxBytes) throw IOException("Private storage exceeds its size limit")
            bytes
        }
    }

    fun browserUri(address: String): java.net.URI {
        require(pl.vistula.checker.core.WebLinks.isWebUrl(address)) { "Only ordinary web links can be opened" }
        return java.net.URI(address)
    }

    fun writeExport(target: File, content: String) = writeExport(target, content.toByteArray(StandardCharsets.UTF_8))

    fun writeExport(target: File, bytes: ByteArray) {
        require(bytes.size <= 32 * 1024 * 1024) { "Export is too large" }
        atomicWrite(target, bytes, restrictPrivate = false)
    }

    internal fun atomicWrite(target: File, bytes: ByteArray, restrictPrivate: Boolean = true) {
        val parent = target.absoluteFile.parentFile
        Files.createDirectories(parent.toPath())
        val posix = parent.toPath().fileSystem.supportedFileAttributeViews().contains("posix")
        // Create a unique file with private permissions before any key material is written.
        val attrs = if (restrictPrivate && posix) arrayOf(PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) else emptyArray()
        val temp = Files.createTempFile(parent.toPath(), ".vistula-", ".tmp", *attrs)
        try {
            if (restrictPrivate) restrictPermissions(temp.toFile())
            Files.write(temp, bytes)
            try {
                Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            if (restrictPrivate) restrictPermissions(target)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

/** A second desktop process must not race account-level read/modify/write operations. */
class DesktopInstanceLock @Throws(IOException::class) constructor(directory: File) : AutoCloseable {
    class AlreadyRunning : IOException("Another desktop instance is already running")
    private val channel: java.nio.channels.FileChannel
    private val lock: java.nio.channels.FileLock
    init {
        Files.createDirectories(directory.toPath())
        DesktopPlatform.restrictPermissions(directory)
        val file = File(directory, ".instance.lock")
        channel = java.nio.channels.FileChannel.open(file.toPath(), java.nio.file.StandardOpenOption.CREATE,
            java.nio.file.StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
        try {
            DesktopPlatform.restrictPermissions(file)
            lock = try { channel.tryLock() ?: throw AlreadyRunning() }
                catch (_: java.nio.channels.OverlappingFileLockException) { throw AlreadyRunning() }
        } catch (failure: Exception) { channel.close(); throw failure }
    }
    override fun close() {
        try { if (lock.isValid) lock.release() } finally { channel.close() }
    }
}

/** Wraps the vault key with an OS-bound secret so a copied data directory is not enough to read it. */
interface KeyProtector {
    @Throws(IOException::class) fun protect(raw: ByteArray): ByteArray
    @Throws(IOException::class) fun unprotect(blob: ByteArray): ByteArray
    @Throws(IOException::class) fun protectAndVerify(raw: ByteArray): ByteArray {
        val blob = protect(raw)
        if (!unprotect(blob).contentEquals(raw)) throw IOException("Key protector round-trip verification failed")
        return blob
    }

    companion object {
        /** Windows DPAPI (current user) is available without extra dependencies; other systems return null. */
        @JvmStatic
        fun platformDefault(): KeyProtector? =
            if (System.getProperty("os.name", "").lowercase(Locale.ROOT).contains("win")) WindowsDpapiProtector else null
    }
}

/** DPAPI CurrentUser scope through Windows PowerShell; key bytes travel over stdin/stdout, never arguments. */
internal object WindowsDpapiProtector : KeyProtector {
    private const val PRELUDE = "Add-Type -AssemblyName System.Security; \$i=[Console]::In.ReadLine(); \$b=[Convert]::FromBase64String(\$i); "
    private const val PROTECT = PRELUDE + "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::Protect(\$b,\$null,'CurrentUser'))"
    private const val PROTECT_VERIFY = PRELUDE + "\$p=[Security.Cryptography.ProtectedData]::Protect(\$b,\$null,'CurrentUser'); \$u=[Security.Cryptography.ProtectedData]::Unprotect(\$p,\$null,'CurrentUser'); if ([Convert]::ToBase64String(\$u) -ne [Convert]::ToBase64String(\$b)) { exit 2 }; [Convert]::ToBase64String(\$p)"
    private const val UNPROTECT = PRELUDE + "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::Unprotect(\$b,\$null,'CurrentUser'))"

    override fun protect(raw: ByteArray): ByteArray = run(PROTECT, raw)
    override fun unprotect(blob: ByteArray): ByteArray = run(UNPROTECT, blob)
    override fun protectAndVerify(raw: ByteArray): ByteArray = run(PROTECT_VERIFY, raw)

    private fun run(script: String, input: ByteArray): ByteArray {
        val root = System.getenv("SystemRoot") ?: "C:\\Windows"
        val exe = File(root, "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
        if (!exe.isFile) throw IOException("DPAPI helper is unavailable")
        val pb = ProcessBuilder(exe.path, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
        val env = pb.environment()
        val allowed = setOf("SystemRoot", "WINDIR", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "TEMP", "TMP", "SystemDrive", "PATHEXT")
        env.keys.retainAll { k -> allowed.any { it.equals(k, ignoreCase = true) } }
        val process = pb.start()
        try {
            val outBytes = java.util.concurrent.atomic.AtomicReference<ByteArray>(ByteArray(0))
            val readFailure = java.util.concurrent.atomic.AtomicReference<IOException?>(null)
            val reader = Thread({
                try {
                    outBytes.set(process.inputStream.readNBytes(8192))
                } catch (e: IOException) {
                    readFailure.set(e)
                }
            }, "dpapi-stdout-reader").apply {
                isDaemon = true
                start()
            }
            process.outputStream.use { it.write(java.util.Base64.getEncoder().encode(input)); it.write('\n'.code) }
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                reader.join(1000)
                throw IOException("DPAPI helper timed out")
            }
            reader.join(1000)
            readFailure.get()?.let { throw it }
            val out = outBytes.get().toString(StandardCharsets.US_ASCII).trim()
            if (process.exitValue() != 0) throw IOException("DPAPI helper failed")
            return java.util.Base64.getDecoder().decode(out)
        } catch (e: IllegalArgumentException) {
            throw IOException("DPAPI helper returned invalid data")
        } finally {
            process.destroyForcibly()
        }
    }
}

/**
 * AES-256-GCM encrypted state store for Desktop with the same framing (`[1, iv(12), ciphertext]`)
 * as Android's Keystore Vault. When a [KeyProtector] is available the key file holds only the
 * wrapped key (`VKW1` + blob); legacy 32-byte plaintext keys are migrated in place.
 */
class DesktopVault @JvmOverloads constructor(
    private val directory: File = DesktopPlatform.defaultDataDir(),
    private val protector: KeyProtector? = KeyProtector.platformDefault()
) : VaultStore {
    private val stateFile = File(directory, "state.bin")
    private val keyFile = File(directory, "vault.key")
    override val storePath: String = directory.toPath().toAbsolutePath().normalize().toString()
    private val storageLock = locks.computeIfAbsent(storePath) { Any() }
    private val cache = StateCache()
    private val sequence = sequences.computeIfAbsent(storePath) { java.util.concurrent.atomic.AtomicLong() }
    private val keyGeneration = keyGenerations.computeIfAbsent(storePath) { java.util.concurrent.atomic.AtomicLong() }
    private var cachedKey: SecretKey? = null
    private var cachedKeyStamp: Long = StateCache.NO_STAMP

    init {
        Files.createDirectories(directory.toPath())
        DesktopPlatform.restrictPermissions(directory)
    }

    private fun keyFileStamp(): Long {
        val keyPath = keyFile.toPath()
        if (!Files.exists(keyPath, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(keyPath)) {
            return StateCache.NO_STAMP
        }
        return StateCache.stampOf(keyFile.lastModified(), keyFile.length()) xor
            (keyGeneration.get() * 0x9E3779B97F4A7C15UL.toLong())
    }

    override fun stamp(): Long {
        val statePath = stateFile.toPath()
        val keyPath = keyFile.toPath()
        if (!Files.exists(statePath, LinkOption.NOFOLLOW_LINKS) ||
            !Files.exists(keyPath, LinkOption.NOFOLLOW_LINKS) ||
            Files.isSymbolicLink(statePath) ||
            Files.isSymbolicLink(keyPath)
        ) {
            return StateCache.NO_STAMP
        }
        val seq = sequence.get() * 0x9E3779B97F4A7C15UL.toLong()
        return StateCache.stampOf(stateFile.lastModified(), stateFile.length()) xor
            java.lang.Long.rotateLeft(StateCache.stampOf(keyFile.lastModified(), keyFile.length()), 17) xor
            seq
    }

    private fun <T> locked(operation: () -> T): T = synchronized(storageLock) {
        val lockFile = File(directory, ".vault.lock")
        java.nio.channels.FileChannel.open(lockFile.toPath(), java.nio.file.StandardOpenOption.CREATE,
            java.nio.file.StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
            DesktopPlatform.restrictPermissions(lockFile)
            channel.lock().use { operation() }
        }
    }

    private fun wrapVerified(raw: ByteArray, p: KeyProtector): ByteArray = WRAP_MAGIC + p.protectAndVerify(raw)

    private fun wrapped(raw: ByteArray): ByteArray? {
        val p = protector ?: return null
        return try { wrapVerified(raw, p) } catch (_: IOException) { null }
    }

    private fun key(verifyExists: Boolean = false): SecretKey {
        val currentKeyStamp = keyFileStamp()
        val existing = cachedKey
        if (existing != null && currentKeyStamp != StateCache.NO_STAMP && cachedKeyStamp == currentKeyStamp) {
            return existing
        }
        val loaded = loadKey()
        cachedKey = loaded
        cachedKeyStamp = keyFileStamp()
        return loaded
    }

    private fun loadKey(): SecretKey {
        if (Files.exists(keyFile.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            val stored = DesktopPlatform.readPrivate(keyFile, MAX_KEY_FILE_BYTES)
            if (stored.size > 32 && stored.copyOf(WRAP_MAGIC.size).contentEquals(WRAP_MAGIC)) {
                val p = protector ?: throw VaultUnreadableException(IOException("Vault key is bound to the OS account; existing data was preserved"))
                val raw = try {
                    p.unprotect(stored.copyOfRange(WRAP_MAGIC.size, stored.size))
                } catch (e: IOException) {
                    throw VaultUnreadableException(e)
                }
                if (raw.size != 32) throw VaultUnreadableException(IOException("Invalid vault key; existing data was preserved"))
                return SecretKeySpec(raw, "AES")
            }
            if (stored.size != 32) throw VaultUnreadableException(IOException("Invalid vault key; existing data was preserved"))
            // Legacy plaintext key: migrate only when the wrapped copy decrypts back to the same key.
            val blob = wrapped(stored)
            if (blob != null && runCatching { protector?.unprotect(blob.copyOfRange(WRAP_MAGIC.size, blob.size)) }.getOrNull()?.contentEquals(stored) == true) {
                DesktopPlatform.atomicWrite(keyFile, blob)
            }
            return SecretKeySpec(stored, "AES")
        }
        if (Files.exists(stateFile.toPath(), LinkOption.NOFOLLOW_LINKS)) throw VaultUnreadableException(IOException("Missing vault key; existing data was preserved"))
        val raw = ByteArray(32)
        SecureRandom().nextBytes(raw)
        val p = protector
        val toStore = if (p != null) wrapVerified(raw, p) else raw
        DesktopPlatform.atomicWrite(keyFile, toStore)
        return SecretKeySpec(raw, "AES")
    }

    override fun read(): JSONObject {
        if (Files.isSymbolicLink(stateFile.toPath()) || Files.isSymbolicLink(keyFile.toPath())) {
            throw IOException("Symbolic links are not allowed for private storage")
        }
        val before = stamp()
        cache.get(before)?.let { return it }
        return locked {
            if (Files.isSymbolicLink(stateFile.toPath()) || Files.isSymbolicLink(keyFile.toPath())) {
                throw IOException("Symbolic links are not allowed for private storage")
            }
            val lockedStamp = stamp()
            cache.get(lockedStamp)?.let { return@locked it }
            if (!Files.exists(stateFile.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                return@locked JSONObject()
            }
            val bytes = DesktopPlatform.readPrivate(stateFile, MAX_STATE_BYTES)
            val version = if (bytes.isNotEmpty()) bytes[0].toInt() else -1
            if (bytes.size < 29 || (version != 1 && version != 2)) throw VaultUnreadableException()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(verifyExists = true), GCMParameterSpec(128, bytes, 1, 12))
            if (version == 2) cipher.updateAAD(byteArrayOf(2))
            val parsed = try {
                JSONObject(String(cipher.doFinal(bytes, 13, bytes.size - 13), StandardCharsets.UTF_8))
            } catch (e: javax.crypto.AEADBadTagException) {
                throw VaultUnreadableException(e)
            } catch (e: org.json.JSONException) {
                throw VaultUnreadableException(e)
            }
            if (lockedStamp != StateCache.NO_STAMP) cache.put(lockedStamp, parsed)
            parsed
        }
    }

    override fun write(state: JSONObject): Unit = locked {
        val plain = state.toString().toByteArray(StandardCharsets.UTF_8)
        if (plain.size > MAX_STATE_BYTES - 29) throw IOException("Private storage exceeds its size limit")
        val iv = ByteArray(12)
        SecureRandom().nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(verifyExists = true), GCMParameterSpec(128, iv))
        cipher.updateAAD(byteArrayOf(2))
        val encrypted = cipher.doFinal(plain)
        val out = ByteArray(1 + iv.size + encrypted.size)
        out[0] = 2
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(encrypted, 0, out, 1 + iv.size, encrypted.size)
        DesktopPlatform.atomicWrite(stateFile, out)
        sequence.incrementAndGet()
        cache.put(stamp(), state)
    }

    override fun clear(): Unit = locked {
        Files.deleteIfExists(stateFile.toPath())
        Files.deleteIfExists(keyFile.toPath())
        cachedKey = null
        cachedKeyStamp = StateCache.NO_STAMP
        keyGeneration.incrementAndGet()
        sequence.incrementAndGet()
        cache.invalidate()
    }

    companion object {
        private val WRAP_MAGIC = "VKW1".toByteArray(StandardCharsets.US_ASCII)
        private const val MAX_KEY_FILE_BYTES = 4096
        private const val MAX_STATE_BYTES = 32 * 1024 * 1024
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private val sequences = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()
        private val keyGenerations = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()
    }
}

/** File-backed JSON preferences store for Desktop. */
class DesktopKeyValueStore @JvmOverloads constructor(
    private val file: File = File(DesktopPlatform.defaultDataDir(), "preferences.json")
) : KeyValueStore {
    private var cached: JSONObject? = null
    private var cachedStamp: Long = -1L

    private fun fileStamp(): Long = StateCache.stampOf(file.lastModified(), file.length())

    @Synchronized
    private fun loadForRead(): JSONObject {
        if (!file.exists()) {
            cached = JSONObject()
            cachedStamp = 0L
            return JSONObject()
        }
        val currentStamp = fileStamp()
        cached?.takeIf { cachedStamp == currentStamp }?.let { return JSONObject(it.toString()) }
        return try {
            val loaded = JSONObject(String(DesktopPlatform.readPrivate(file, 1024 * 1024), StandardCharsets.UTF_8))
            cached = loaded
            cachedStamp = currentStamp
            loaded
        } catch (_: Exception) {
            cached ?: JSONObject()
        }
    }

    @Synchronized
    private fun loadForWrite(): JSONObject {
        if (!file.exists()) {
            return JSONObject()
        }
        val currentStamp = fileStamp()
        cached?.takeIf { cachedStamp == currentStamp }?.let { return JSONObject(it.toString()) }
        val loaded = try {
            JSONObject(String(DesktopPlatform.readPrivate(file, 1024 * 1024), StandardCharsets.UTF_8))
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Preferences store is unreadable; existing data was preserved", e)
        }
        cached = loaded
        cachedStamp = currentStamp
        return JSONObject(loaded.toString())
    }

    @Synchronized
    private fun save(json: JSONObject) {
        DesktopPlatform.atomicWrite(file, json.toString(2).toByteArray(StandardCharsets.UTF_8))
        cached = JSONObject(json.toString())
        cachedStamp = fileStamp()
    }

    @Synchronized
    override fun getString(key: String, defaultValue: String): String =
        loadForRead().optString(key, defaultValue)

    @Synchronized
    override fun putString(key: String, value: String) {
        val json = loadForWrite()
        json.put(key, value)
        save(json)
    }

    @Synchronized
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        loadForRead().optBoolean(key, defaultValue)

    @Synchronized
    override fun putBoolean(key: String, value: Boolean) {
        val json = loadForWrite()
        json.put(key, value)
        save(json)
    }

    @Synchronized
    override fun getLong(key: String, defaultValue: Long): Long =
        loadForRead().optLong(key, defaultValue)

    @Synchronized
    override fun putLong(key: String, value: Long) {
        val json = loadForWrite()
        json.put(key, value)
        save(json)
    }

    @Synchronized
    override fun clear() {
        if (file.exists()) file.delete()
        cached = null
        cachedStamp = -1L
    }
}

/** System tray notification publisher for Desktop. */
class DesktopNotifier @JvmOverloads constructor(
    private val language: () -> String = { "pl" }
) : ChangeNotifier, AutoCloseable {
    private var trayIcon: TrayIcon? = null

    @Synchronized
    private fun ensureTrayIcon(): TrayIcon? {
        if (!SystemTray.isSupported()) return null
        if (trayIcon != null) return trayIcon
        return try {
            val tray = SystemTray.getSystemTray()
            val image = Toolkit.getDefaultToolkit().createImage(ByteArray(0))
            val icon = TrayIcon(image, "Vistula Checker")
            icon.isImageAutoSize = true
            tray.add(icon)
            trayIcon = icon
            icon
        } catch (ignored: Exception) {
            null
        }
    }

    override fun close() {
        val icon = synchronized(this) { trayIcon.also { trayIcon = null } } ?: return
        java.awt.EventQueue.invokeLater { if (SystemTray.isSupported()) SystemTray.getSystemTray().remove(icon) }
    }

    override fun notifyChanges(changes: List<Change>) {
        if (changes.isEmpty()) return
        val icon = ensureTrayIcon() ?: return
        val (title, body) = message(changes, language())
        icon.displayMessage(title, body, TrayIcon.MessageType.INFO)
    }

    fun notifyReminder(title: String, body: String) {
        val icon = ensureTrayIcon() ?: return
        icon.displayMessage(title, body, TrayIcon.MessageType.INFO)
    }

    companion object {
        /** Title and body of the notification; the changes themselves arrive already translated. */
        @JvmStatic
        fun message(changes: List<Change>, language: String): Pair<String, String> {
            val lang = pl.vistula.checker.core.ApiLanguage.normalize(language)
            val title = if (changes.size == 1) {
                val actionLabel = when (changes[0].action) {
                    "Dodano" -> when (lang) { "en" -> "Added"; "uk" -> "Додано"; else -> "Dodano" }
                    "Usunięto" -> when (lang) { "en" -> "Removed"; "uk" -> "Видалено"; else -> "Usunięto" }
                    else -> when (lang) { "en" -> "Updated"; "uk" -> "Змінено"; else -> "Zmieniono" }
                }
                "$actionLabel: ${changes[0].title}"
            } else when (lang) {
                "en" -> "Changes found in USOS (${changes.size})"
                "uk" -> "Виявлено зміни в USOS (${changes.size})"
                else -> "Wykryto zmiany w USOS (${changes.size})"
            }
            val body = changes.take(3).joinToString("\n") { c -> "${c.title}: ${c.after.ifEmpty { c.before }}" }
            return title to body
        }
    }
}

/** In-process daemon scheduler for periodic sync and class reminders on Desktop. */
class DesktopSyncScheduler(
    private val repository: SharedRepository,
    private val onReminderTriggered: (String, String) -> Unit = { _, _ -> }
) : SyncScheduler {
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "vistula-desktop-scheduler").apply { isDaemon = true }
    }
    private var syncFuture: ScheduledFuture<*>? = null
    private var reminderFuture: ScheduledFuture<*>? = null
    private var periodicEnabled: Boolean = false
    private var lastReminderEnabled: Boolean = false
    private var lastReminderLead: Int = 15

    @Synchronized
    override fun schedulePeriodicSync(enabled: Boolean) {
        if (executor.isShutdown) return
        if (enabled == periodicEnabled && (!enabled || syncFuture != null)) return
        periodicEnabled = enabled
        syncFuture?.cancel(false)
        syncFuture = null
        if (enabled) {
            syncFuture = executor.scheduleWithFixedDelay(
                {
                    try {
                        repository.syncAndNotify(false) {}
                        if (lastReminderEnabled) scheduleNextReminder(null, lastReminderEnabled, lastReminderLead)
                    } catch (ignored: Exception) {}
                },
                30,
                30,
                TimeUnit.MINUTES
            )
        }
    }

    override fun scheduleNextReminder(snapshot: Snapshot?, enabled: Boolean, leadMinutes: Int) {
        synchronized(this) {
            lastReminderEnabled = enabled
            lastReminderLead = leadMinutes
            reminderFuture?.cancel(false)
            reminderFuture = null
            if (!enabled || executor.isShutdown) return
        }
        val account = try { repository.read() } catch (_: Exception) { return }
        if (account.optString("token").isEmpty() || account.optString("token") == "demo") return
        val effectiveSnapshot = snapshot
            ?: account.optJSONObject("snapshot")?.let { runCatching { Snapshot.from(it) }.getOrNull() }
            ?: return
        val delivered = buildSet {
            val arr = account.optJSONArray("reminderDeliveries")
            if (arr != null) for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotEmpty() }?.let(::add)
        }
        val now = Instant.now()
        val next = ReminderPlanner.next(effectiveSnapshot, delivered, now) ?: return
        val delayMs = (ReminderPlanner.triggerAt(next, leadMinutes, now) - now.toEpochMilli()).coerceAtLeast(1000L)
        val reminderKey = ReminderPlanner.key(next)
        val session = repository.editSession(account)
        synchronized(this) {
            if (!lastReminderEnabled || executor.isShutdown) return
            reminderFuture?.cancel(false)
            reminderFuture = executor.schedule(
                {
                    var notifyLesson: Pair<String, String>? = null
                    var latestSnapshot: Snapshot? = null
                    try {
                        repository.update(session) { s ->
                            latestSnapshot = s.optJSONObject("snapshot")?.let { runCatching { Snapshot.from(it) }.getOrNull() }
                            val existing = s.optJSONArray("reminderDeliveries") ?: org.json.JSONArray()
                            for (i in 0 until existing.length()) {
                                if (existing.optString(i) == reminderKey) return@update
                            }
                            val snapCheck = latestSnapshot
                            if (snapCheck != null && !snapCheck.records.containsKey(next.record.id)) return@update
                            val kept = org.json.JSONArray()
                            for (i in maxOf(0, existing.length() - 99) until existing.length()) {
                                kept.put(existing.optString(i))
                            }
                            kept.put(reminderKey)
                            s.put("reminderDeliveries", kept)
                            notifyLesson = next.record.title to next.record.value
                        }
                    } catch (_: Exception) {
                        return@schedule
                    }
                    notifyLesson?.let { (title, body) ->
                        onReminderTriggered(title, body)
                        scheduleNextReminder(latestSnapshot, lastReminderEnabled, lastReminderLead)
                    }
                },
                delayMs,
                TimeUnit.MILLISECONDS
            )
        }
    }

    @Synchronized
    fun shutdown() {
        syncFuture?.cancel(true)
        reminderFuture?.cancel(true)
        executor.shutdownNow()
    }
}

