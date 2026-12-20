package pl.vistula.checker

import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.json.JSONObject
import pl.vistula.checker.core.PaymentInfo
import pl.vistula.checker.core.Snapshot
import pl.vistula.checker.ui.compose.ToolReadModels

class DesktopRegressionTest {
    @Test fun demoProvidesPhysicalCardsInTheDisplayedServiceEntry() {
        val cards = DemoStudentServices.data().getJSONObject("physicalCards").getJSONArray("data")
        assertEquals("student", cards.getJSONObject(0).getString("type"))
    }
    @Test fun aSecondDesktopInstanceCannotOpenTheSameAccountDirectory() {
        val directory = Files.createTempDirectory("desktop-instance-regression").toFile()
        try {
            DesktopInstanceLock(directory).use {
                assertFailsWith<DesktopInstanceLock.AlreadyRunning> { DesktopInstanceLock(directory) }
            }
            DesktopInstanceLock(directory).use { assertTrue(directory.resolve(".instance.lock").exists()) }
        } finally { directory.deleteRecursively() }
    }

    @Test fun legacyDemoRecoveryCannotClearAnAuthenticatedAccount() {
        val directory = Files.createTempDirectory("legacy-demo-recovery").toFile()
        try {
            val vault = DesktopVault(directory)
            val repository = SharedRepository(vault)
            vault.write(JSONObject().put("token", "fixture-personal-token"))
            assertFalse(repository.discardLegacyDemo())
            assertEquals("fixture-personal-token", vault.read().getString("token"))
            vault.write(JSONObject().put("token", "demo"))
            assertTrue(repository.discardLegacyDemo())
            assertEquals(0, vault.read().length())
        } finally { directory.deleteRecursively() }
    }

    @Test fun demoCannotOverwriteThePersonalVaultOrAttendancePreferences() {
        val directory = Files.createTempDirectory("desktop-demo-regression").toFile()
        try {
            val realVault = DesktopVault(directory)
            realVault.write(JSONObject().put("token", "fixture-personal-token").put("tasks", "personal-task"))
            val preferences = DesktopKeyValueStore(directory.resolve("prefs.json"))
            preferences.putString("attendance_data", "personal-attendance")
            val encrypted = directory.resolve("state.bin").readBytes()
            val demo = DemoWorkspace()
            demo.repository.update { it.put("tasks", "demo-task") }
            demo.preferences.putString("attendance_data", "demo-attendance")
            demo.reset(true)
            assertTrue(encrypted.contentEquals(directory.resolve("state.bin").readBytes()))
            assertEquals("fixture-personal-token", realVault.read().getString("token"))
            assertEquals("personal-attendance", preferences.getString("attendance_data"))
        } finally { directory.deleteRecursively() }
    }

    @Test fun demoRefreshNeverCallsAnAuthenticatedApiOrSnapshotSource() {
        val demo = DemoWorkspace()
        assertEquals("demo", demo.repository.read().optString("token"))
        assertTrue(demo.repository.sync(true, { error("Demo must remain offline") }).isEmpty())
        assertFailsWith<IllegalStateException> {
            StudentServiceLoader.refresh(demo.repository, "news", SharedRepository.ClientFactory { throw AssertionError("No live client for demo") })
        }
    }

    @Test fun concurrentForegroundRequestsAcquireOnlyOneOperation() {
        val gate = OperationGate()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val start = CountDownLatch(1)
            val tasks = (1..24).map { pool.submit(Callable { start.await(); gate.tryStart() }) }
            start.countDown()
            assertEquals(1, tasks.count { it.get(5, TimeUnit.SECONDS) })
            gate.finish()
            assertTrue(gate.tryStart())
            gate.finish()
        } finally { pool.shutdownNow() }
    }

    @Test fun twoVaultInstancesShareOneKeyDuringConcurrentWrites() {
        val directory = Files.createTempDirectory("desktop-vault-concurrent").toFile()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val vaults = listOf(DesktopVault(directory), DesktopVault(directory.resolve("../${directory.name}")))
            val start = CountDownLatch(1)
            val tasks = vaults.mapIndexed { writer, vault -> pool.submit(Callable {
                start.await()
                repeat(20) {
                    vault.write(JSONObject().put("writer", writer).put("iteration", it))
                    assertTrue(vault.read().getInt("writer") in 0..1)
                }
            }) }
            start.countDown()
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
            assertTrue(vaults[0].read().getInt("writer") in 0..1)
        } finally { pool.shutdownNow(); directory.deleteRecursively() }
    }

    @Test fun logoutDeletesTheEncryptionKeyAndAllowsANewAccount() {
        val directory = Files.createTempDirectory("desktop-logout-key").toFile()
        try {
            val vault = DesktopVault(directory)
            vault.write(JSONObject().put("token", "old-fixture"))
            vault.clear()
            assertFalse(directory.resolve("state.bin").exists())
            assertFalse(directory.resolve("vault.key").exists())
            vault.write(JSONObject().put("token", "new-fixture"))
            assertEquals("new-fixture", vault.read().getString("token"))
        } finally { directory.deleteRecursively() }
    }

    @Test fun symlinkedStateIsNotReadAndExportDoesNotFollowDestinationSymlinks() {
        val directory = Files.createTempDirectory("desktop-symlink-regression").toFile()
        try {
            if (!directory.toPath().fileSystem.supportedFileAttributeViews().contains("posix")) return
            val vault = DesktopVault(directory)
            vault.write(JSONObject().put("token", "fixture"))
            val victim = directory.resolve("victim.txt")
            victim.writeText("keep")
            Files.delete(directory.resolve("state.bin").toPath())
            Files.createSymbolicLink(directory.resolve("state.bin").toPath(), victim.toPath())
            assertFailsWith<java.io.IOException> { vault.read() }
            val export = directory.resolve("export.ics")
            Files.createSymbolicLink(export.toPath(), victim.toPath())
            DesktopPlatform.writeExport(export, "calendar")
            assertEquals("keep", victim.readText())
            assertEquals("calendar", export.readText())
        } finally { directory.deleteRecursively() }
    }

    @Test fun publicReadsSurviveRefreshButNotAccountSwitches() {
        val anonymous = JSONObject()
        assertTrue(SharedRepository.sameSession(anonymous, JSONObject().put("retryAt", 10)))
        assertFalse(SharedRepository.sameAccount(anonymous, anonymous))
        val signedIn = JSONObject().put("token", "fixture").put("accountSession", "first")
        assertFalse(SharedRepository.sameSession(anonymous, signedIn))
        assertFalse(SharedRepository.sameSession(signedIn, JSONObject(signedIn.toString()).put("accountSession", "second")))
        assertTrue(SharedRepository.sameAccount(signedIn, JSONObject(signedIn.toString())))
    }

    @Test fun apiExportPreservesBinaryBytesAndFullResponse() {
        val directory = java.nio.file.Files.createTempDirectory("api-export").toFile()
        try {
            val file = directory.resolve("report.pdf")
            val payload = ByteArray(150_000) { it.toByte() }
            DesktopPlatform.writeExport(file, payload)
            assertTrue(file.readBytes().contentEquals(payload))
        } finally { directory.deleteRecursively() }
    }

    @Test fun desktopBrowserCannotLaunchLocalFilesOrExecutableSchemes() {
        for (url in listOf("file:///etc/passwd", "javascript:alert(1)", "data:text/html,payload", "mailto:target@example.org", "https://user@host.test/", "https://example.org/\nrun")) {
            assertFailsWith<IllegalArgumentException>(url) { DesktopPlatform.browserUri(url) }
        }
        assertEquals("https", DesktopPlatform.browserUri("https://usosweb.vistula.edu.pl/").scheme)
    }

    @Test fun paymentRefreshUsesNewerServiceCacheAndKeepsFreshFullSyncData() {
        fun payments(amount: Double) = PaymentInfo(listOf(PaymentInfo.Account("1", "Account", "PLN", "", amount)), emptyList())
        val snapshot = Snapshot("2026-10-20", "2026-10-27").apply { this.payments = payments(10.0) }
        val state = JSONObject().put("successAt", 100L).put("studentServices", JSONObject().put("payments", JSONObject()
            .put("fetchedAt", 200L).put("data", JSONObject().put("en", payments(20.0).json()))))
        assertEquals(20.0, ToolReadModels.payments(state, snapshot, "en")!!.accounts[0].balance)
        state.put("successAt", 300L)
        assertEquals(10.0, ToolReadModels.payments(state, snapshot, "en")!!.accounts[0].balance)
    }

    @Test fun newsReadModelReadsCampusServiceCacheAndFallsBackToSnapshot() {
        val demoState = DemoWorkspace().repository.read()
        val snapshot = Snapshot.from(demoState.getJSONObject("snapshot"))
        assertEquals(2, ToolReadModels.news(demoState, snapshot, "pl").size)
        val unit = demoState.getJSONObject("studentServices").getJSONObject("affiliation")
            .getJSONObject("data").getJSONArray("units").getJSONObject(0)
        assertEquals("0000", unit.getString("campus"))
    }

    @Test fun newsReadModelResolvesUsosLanguageArrayAndFallsBackOnErrorWithoutData() {
        val snapshot = Snapshot("2026-10-20", "2026-10-27").apply {
            news.add(pl.vistula.checker.core.NewsArticle("snap-1", "Snapshot Headline", "2026-10-20", "", "", "https://vistula.edu.pl"))
        }
        val usosNewsData = JSONObject()
            .put("source", "usos")
            .put("campus", "0000")
            .put("pl", org.json.JSONArray().put(JSONObject().put("id", "u-pl").put("title", "Komunikat USOS").put("date", "2026-10-21")))
            .put("en", org.json.JSONArray().put(JSONObject().put("id", "u-en").put("title", "USOS Announcement").put("date", "2026-10-21")))
        val stateWithUsosNews = JSONObject()
            .put("campusOverride", "0000")
            .put(
                "studentServices",
                JSONObject().put("news", JSONObject().put("fetchedAt", 500L).put("data", usosNewsData))
            )
        assertEquals(listOf("USOS Announcement"), ToolReadModels.news(stateWithUsosNews, snapshot, "en").map { it.title })
        assertEquals(listOf("Komunikat USOS"), ToolReadModels.news(stateWithUsosNews, snapshot, "pl").map { it.title })

        val stateErrorWithoutData = JSONObject().put(
            "studentServices",
            JSONObject().put("news", JSONObject().put("error", "offline"))
        )
        assertEquals(listOf("Snapshot Headline"), ToolReadModels.news(stateErrorWithoutData, snapshot, "en").map { it.title })
    }

    @Test fun desktopVaultStampChangesAndClearUpdatesSharedKeyAcrossInstances() {
        val dir = Files.createTempDirectory("desktop-vault-stamp").toFile()
        try {
            val a = DesktopVault(dir)
            val b = DesktopVault(dir)
            val initialStamp = a.stamp()
            a.write(JSONObject().put("token", "first"))
            val afterWrite = a.stamp()
            assertTrue(initialStamp != afterWrite)
            assertEquals("first", b.read().getString("token"))
            a.clear()
            val afterClear = a.stamp()
            assertTrue(afterWrite != afterClear)
            b.write(JSONObject().put("token", "second"))
            assertEquals("second", a.read().getString("token"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun oauthQuerySortsByEncodedKeyThenValue() {
        assertEquals("a=1&a0=2", pl.vistula.checker.core.OAuth.query(mapOf("a0" to "2", "a" to "1")))
        assertEquals("answers=1&answers%5B0%5D=2", pl.vistula.checker.core.OAuth.query(mapOf("answers[0]" to "2", "answers" to "1")))
    }

    @Test fun usosParserGradesSkipsNullEntriesAndNewsStripsHtmlCleanly() {
        val snap = Snapshot("2026-10-20", "2026-10-27")
        val grades = JSONObject().put("2026Z", JSONObject.NULL)
            .put("2026L", JSONObject().put("INF", JSONObject.NULL))
        pl.vistula.checker.core.UsosParser.grades(snap, grades, emptyMap())

        val news = pl.vistula.checker.core.UsosParser.newsArticles(
            org.json.JSONArray().put(
                JSONObject()
                    .put("id", "1")
                    .put("title", JSONObject().put("pl", "<b>Ogłoszenie &ndash; test</b>"))
                    .put("headline_html", JSONObject().put("pl", "<script>alert(1)</script><p>Treść &amp; info</p>"))
                    .put("content_html", JSONObject().put("pl", "<p>A</p><p>B &#8211; C</p>"))
            )
        )
        assertEquals(1, news.size)
        assertEquals("Ogłoszenie – test", news[0].title)
        assertEquals("Treść & info", news[0].headline)
        assertEquals("A\nB – C", pl.vistula.checker.core.StudentExtras.plainTextIfHtml(news[0].content))
        assertEquals("A\nB < C", pl.vistula.checker.core.StudentExtras.plainTextIfHtml("A\nB < C"))
        assertEquals("A\nB", pl.vistula.checker.core.StudentExtras.plainTextIfHtml("<p>A</p><p>B</p>"))
    }

    @Test fun lecturerServicesSanitizeReportsOmitNonTaskPointsAndPreferThesisTitles() {
        val reports = pl.vistula.checker.core.LecturerServices.safeLecturerReports(
            org.json.JSONArray().put(
                JSONObject().put("id", "s1").put("name", "Ankieta")
                    .put("headline_html", "<script>x()</script><b>Info</b>")
            ),
            org.json.JSONArray()
        )
        assertEquals("Info", reports.getJSONArray("surveys").getJSONObject(0).getString("headline"))

        val node = pl.vistula.checker.core.LecturerServices.safeNodeDetail(
            JSONObject().put("id", "n1").put("type", "folder").put("name", "Folder")
        )
        assertFalse(node.has("points_min"))
        assertFalse(node.has("points_max"))

        val thesis = pl.vistula.checker.core.LecturerServices.safeThesisDetail(
            JSONObject().put("id", "t1")
                .put("title", "Plain")
                .put("titles", JSONObject().put("pl", "Polski tytuł").put("en", "English title"))
        )
        assertEquals("English title", thesis.getJSONObject("title").getString("en"))
    }

    @Test fun paymentIbanAndProxyErrorsFormatConsistently() {
        assertEquals("12 3456 7890 1234 5678 9012 3456", pl.vistula.checker.core.PaymentAmounts.formatIban("12345678901234567890123456"))
        assertEquals("PL 12 3456 7890 1234 5678 9012 3456", pl.vistula.checker.core.PaymentAmounts.formatIban("PL12345678901234567890123456"))
        assertTrue(pl.vistula.checker.core.SyncProgress.cachedError(
            JSONObject().put("errorKind", "http").put("httpStatus", 401).put("errorCode", "proxy_unauthorized"), "en"
        ).contains("access token"))
        assertTrue(pl.vistula.checker.core.SyncProgress.cachedError(
            JSONObject().put("errorKind", "http").put("httpStatus", 503).put("errorCode", "proxy_misconfigured"), "en"
        ).contains("USOS_CONSUMER_KEY/SECRET"))
    }

    @Test fun timelineLanePlannerFiltersDayAndClampsBounds() {
        val day = java.time.LocalDate.of(2026, 10, 19)
        val prevDay = pl.vistula.checker.core.LessonTime.of(
            pl.vistula.checker.core.Record("p", "plan", "Prev", "", "", "2026-10-18", "", "2026-10-18 18:00:00", "2026-10-18 19:30:00")
        )
        val subMin = pl.vistula.checker.core.LessonTime.of(
            pl.vistula.checker.core.Record("s", "plan", "Sub", "", "", "2026-10-19", "", "2026-10-19 20:00:00", "2026-10-19 20:00:30")
        )
        val late = pl.vistula.checker.core.LessonTime.of(
            pl.vistula.checker.core.Record("l", "plan", "Late", "", "", "2026-10-19", "", "2026-10-19 23:55:00", "2026-10-19 23:59:00")
        )
        val placed = pl.vistula.checker.ui.compose.TimelineLanePlanner.placeLessons(listOf(prevDay, subMin, late), day)
        assertEquals(2, placed.size)
        assertTrue(placed.all { it.endMinutes <= 1440 })
        val bounds = pl.vistula.checker.ui.compose.TimelineLanePlanner.hourBounds(listOf(prevDay, subMin, late), day)
        assertEquals(24, bounds[1])
        assertTrue(bounds[0] <= 8)
    }

    @Test fun gradeTableAndDesktopTasksAndDemoCourseEditionHandleEdgeCases() {
        val blankRow = pl.vistula.checker.core.Record("g1", "ocena", "Course", "", "", "", "", "", "", Double.NaN,
            JSONObject().put("classTypeCanonical", "Projekt"))
        assertEquals("—", pl.vistula.checker.ui.compose.GradeTable.values(listOf(blankRow), "project", null))
        assertEquals("Project", pl.vistula.checker.ui.compose.GradeTable.fullLabel("project", "en"))
        assertEquals("Seminar", pl.vistula.checker.ui.compose.GradeTable.fullLabel("seminar", "en"))

        val legacy = org.json.JSONArray().put(JSONObject().put("title", "Legacy").put("done", false))
        val toggled = DesktopTaskActions.toggle(legacy, legacy.getJSONObject(0))
        assertTrue(toggled.getJSONObject(0).getBoolean("done"))
        assertTrue(toggled.getJSONObject(0).optString("id").isNotEmpty())
        assertEquals(0, DesktopTaskActions.delete(toggled, toggled.getJSONObject(0)).length())

        val edition = DemoStudentServices.demoCourseEdition("INF-201", "2026Z")
        assertTrue(edition.getJSONArray("coordinators").get(0) is String)
        assertTrue(edition.getJSONArray("lecturers").get(0) is String)

        val localized = DesktopNotifier.message(
            listOf(pl.vistula.checker.core.Change(null, pl.vistula.checker.core.Record("c1", "ocena", "Math", "5", "", "", "", "", ""), 1000L)), "en"
        )
        assertTrue(localized.first.startsWith("Added:"))
    }

    @Test fun desktopVaultIsolatesProtectorsAndPreservesMissingKeyFailure() {
        val dir = Files.createTempDirectory("desktop-vault-protector-iso").toFile()
        try {
            val a = DesktopVault(dir, object : KeyProtector {
                override fun protect(plain: ByteArray): ByteArray = plain.map { (it.toInt() xor 0x11).toByte() }.toByteArray()
                override fun unprotect(protected: ByteArray): ByteArray = protected.map { (it.toInt() xor 0x11).toByte() }.toByteArray()
            })
            val b = DesktopVault(dir, object : KeyProtector {
                override fun protect(plain: ByteArray): ByteArray = plain.map { (it.toInt() xor 0x22).toByte() }.toByteArray()
                override fun unprotect(protected: ByteArray): ByteArray = protected.map { (it.toInt() xor 0x22).toByte() }.toByteArray()
            })
            a.write(JSONObject().put("token", "secret-token"))
            assertFailsWith<VaultUnreadableException> { b.read() }
            Files.delete(dir.resolve("vault.key").toPath())
            assertFailsWith<VaultUnreadableException> { a.read() }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun toolServiceDataAcceptsCompositeSurveyIdAndGatesScopesProperly() {
        val seen = ArrayList<String>()
        val client = UsosClient(JSONObject().put("key", "k").put("secret", "sec").put("token", "t").put("tokenSecret", "s")) { address ->
            seen.add(address)
            object : java.net.HttpURLConnection(java.net.URL(address)) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy(): Boolean = false
                override fun getResponseCode(): Int = 200
                override fun getContentType(): String = "application/json"
                override fun getInputStream() = java.io.ByteArrayInputStream(
                    (if (address.contains("survey2")) """{"id":"C|123|456","questions":[]}""" else "[]").toByteArray()
                )
            }
        }
        val survey = ToolServiceData.fetchSurveyDetail(client, "C|123|456")
        assertEquals("C|123|456", survey.getString("id"))
        assertTrue(seen.any { it.contains("fields=") && it.contains("questions") && !it.contains("questions%5B") })

        seen.clear()
        val stateStudiesOnly = JSONObject().put("scopes", "studies").put("studentStatusCode", 2)
        ToolServiceData.fetch(client, "academicCalendar", "0000", stateStudiesOnly)
        assertFalse(seen.any { it.contains("csgroups/user") })

        val lecturerNoStaff = JSONObject().put("scopes", "studies").put("staffStatus", 2).put("studentStatusCode", 0)
        assertFailsWith<IllegalStateException> {
            StudentServiceLoader.refresh(
                SharedRepository(DesktopVault(Files.createTempDirectory("lec-scope").toFile())),
                "lecturerAttendance",
                SharedRepository.ClientFactory { client }
            )
        }
        val att = ToolServiceData.fetch(client, "lecturerAttendance", "0000", lecturerNoStaff)
        assertEquals(0, att.getJSONArray("lists").length())
    }

    @Test
    fun desktopTaskUpdateEditsExistingRowAndPreservesId() {
        val created = DesktopTaskActions.create(null, "Draft", "Math", "2026-12-24")
        val row = created.getJSONObject(0)
        val updated = DesktopTaskActions.update(created, row, "Final report", "Calculus", "2026-12-28", "Submit PDF")
        assertEquals(1, updated.length())
        assertEquals(row.getString("id"), updated.getJSONObject(0).getString("id"))
        assertEquals("Final report", updated.getJSONObject(0).getString("title"))
        assertEquals("Calculus", updated.getJSONObject(0).getString("course"))
        assertEquals("2026-12-28", updated.getJSONObject(0).getString("due"))
        assertEquals("Submit PDF", updated.getJSONObject(0).getString("notes"))
    }
}
