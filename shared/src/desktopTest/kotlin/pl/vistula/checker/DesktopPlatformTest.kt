package pl.vistula.checker

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail
import org.json.JSONObject

class DesktopPlatformTest {
    @Test
    fun atomicWritesIgnorePredictableTempSymlinksAndKeepFilesPrivate() {
        val directory = Files.createTempDirectory("vistula-private-test")
        try {
            if (!directory.fileSystem.supportedFileAttributeViews().contains("posix")) return
            val victim = directory.resolve("victim")
            Files.writeString(victim, "keep")
            Files.createSymbolicLink(directory.resolve("vault.key.tmp"), victim)
            DesktopVault(directory.toFile()).write(JSONObject().put("token", "fixture"))
            assertEquals("keep", Files.readString(victim))
            assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(directory.resolve("vault.key")))
            Files.list(directory).use { files -> assertFalse(files.anyMatch { it.fileName.toString().startsWith(".vistula-") }) }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun invalidExistingKeyIsNeverReplaced() {
        val directory = Files.createTempDirectory("vistula-invalid-key")
        try {
            val key = directory.resolve("vault.key")
            Files.writeString(key, "invalid")
            kotlin.test.assertFailsWith<java.io.IOException> { DesktopVault(directory.toFile()).write(JSONObject()) }
            assertEquals("invalid", Files.readString(key))
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun desktopVaultRoundTripsAndEncryptsState() {
        val tempDir = Files.createTempDirectory("vistula_desktop_vault_test").toFile()
        try {
            val vault = DesktopVault(tempDir)
            assertEquals(0, vault.read().length())

            val secretToken = "secret_oauth_token_987654"
            val state = JSONObject()
                .put("token", secretToken)
                .put("tokenSecret", "secret_value")
                .put("user", "Jan Kowalski")
            vault.write(state)

            val rawBytes = Files.readAllBytes(tempDir.resolve("state.bin").toPath())
            assertEquals(2, rawBytes[0].toInt())
            assertFalse(String(rawBytes, Charsets.UTF_8).contains(secretToken))

            // Tampering the version header byte must fail GCM AAD authentication.
            val tampered = rawBytes.copyOf()
            tampered[0] = 1
            Files.write(tempDir.resolve("state.bin").toPath(), tampered)
            kotlin.test.assertFailsWith<VaultUnreadableException> {
                DesktopVault(tempDir).read()
            }
            Files.write(tempDir.resolve("state.bin").toPath(), rawBytes)

            val loaded = vault.read()
            assertEquals(secretToken, loaded.getString("token"))
            assertEquals("Jan Kowalski", loaded.getString("user"))

            vault.clear()
            assertEquals(0, vault.read().length())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun desktopKeyValueStorePersistsPreferences() {
        val tempDir = Files.createTempDirectory("vistula_desktop_prefs_test").toFile()
        try {
            val store = DesktopKeyValueStore(tempDir.resolve("prefs.json"))
            assertEquals("default", store.getString("lang", "default"))
            assertFalse(store.getBoolean("dark", false))
            assertEquals(0L, store.getLong("checkedAt", 0L))

            store.putString("lang", "en")
            store.putBoolean("dark", true)
            store.putLong("checkedAt", 123456789L)

            val reloaded = DesktopKeyValueStore(tempDir.resolve("prefs.json"))
            assertEquals("en", reloaded.getString("lang", "default"))
            assertTrue(reloaded.getBoolean("dark", false))
            assertEquals(123456789L, reloaded.getLong("checkedAt", 0L))

            reloaded.clear()
            assertEquals("default", reloaded.getString("lang", "default"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun sharedRepositorySupportsEditSessionsAndDemoState() {
        val tempDir = Files.createTempDirectory("vistula_shared_repo_test").toFile()
        try {
            val vault = DesktopVault(tempDir)
            val repo = SharedRepository(vault, { "pl" })
            val demo = Demo.state(true)
            repo.update { state ->
                for (key in demo.keys()) {
                    state.put(key, demo.get(key))
                }
            }
            val readBack = repo.read()
            assertEquals("Konto demonstracyjne", readBack.getString("user"))
            assertTrue(readBack.getJSONObject("snapshot").getJSONArray("records").length() > 0)

            val session = repo.editSession(readBack)
            repo.update(session) { state -> state.put("customNote", "ok") }
            assertEquals("ok", repo.read().getString("customNote"))

            repo.disconnect()
            assertEquals(0, repo.read().length())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun failingKeyProtectorFailsClosedWithoutWritingPlaintextKey() {
        val tempDir = Files.createTempDirectory("vistula_dpapi_fail_closed").toFile()
        try {
            val failingProtector = object : KeyProtector {
                override fun protect(raw: ByteArray): ByteArray = throw java.io.IOException("DPAPI blocked")
                override fun unprotect(blob: ByteArray): ByteArray = throw java.io.IOException("DPAPI blocked")
            }
            val vault = DesktopVault(tempDir, failingProtector)
            kotlin.test.assertFailsWith<java.io.IOException> {
                vault.write(JSONObject().put("token", "secret"))
            }
            assertFalse(tempDir.resolve("vault.key").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun desktopVaultReadsLegacyV1CiphertextWithoutAad() {
        val tempDir = Files.createTempDirectory("vistula_v1_compat").toFile()
        try {
            val rawKey = ByteArray(32) { (it + 1).toByte() }
            Files.write(tempDir.resolve("vault.key").toPath(), rawKey)
            val iv = ByteArray(12) { (it + 10).toByte() }
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                javax.crypto.Cipher.ENCRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(rawKey, "AES"),
                javax.crypto.spec.GCMParameterSpec(128, iv)
            )
            val encrypted = cipher.doFinal(JSONObject().put("user", "Legacy Student").toString().toByteArray(Charsets.UTF_8))
            val out = ByteArray(1 + iv.size + encrypted.size)
            out[0] = 1
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(encrypted, 0, out, 1 + iv.size, encrypted.size)
            Files.write(tempDir.resolve("state.bin").toPath(), out)
            assertEquals("Legacy Student", DesktopVault(tempDir).read().getString("user"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun desktopKeyValueStorePreservesCorruptFileInsteadOfOverwriting() {
        val tempDir = Files.createTempDirectory("vistula_kv_preserve").toFile()
        try {
            val file = tempDir.resolve("preferences.json")
            file.writeText("{corrupt")
            val store = DesktopKeyValueStore(file)
            assertEquals("fallback", store.getString("missing", "fallback"))
            try {
                store.putString("a", "b")
                fail("Expected IOException when overwriting unreadable preferences")
            } catch (_: java.io.IOException) {
                assertEquals("{corrupt", file.readText())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

