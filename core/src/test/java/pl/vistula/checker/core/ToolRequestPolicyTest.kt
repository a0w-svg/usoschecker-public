package pl.vistula.checker.core

import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class ToolRequestPolicyTest {
    @Test fun featureChoicesPreserveCustomAccessAndRequireFreshConsent() {
        val changed = FeatureAccess.change("grades|studies|custom|email", "documents", true)
        assertTrue(StudentServices.hasScope(changed, "adm_documents"))
        assertTrue(StudentServices.hasScope(changed, "custom"))
        assertTrue(StudentServices.hasScope(changed, "email"))
        assertFalse(FeatureAccess.selected(changed, "profile"))
        assertFalse(FeatureAccess.selected(FeatureAccess.change(changed, "documents", false), "documents"))
        assertTrue(StudentServices.hasScope(FeatureAccess.change(changed, "profile", false), "offline_access"))
    }

    @Test fun defaultScopesExcludeOptionalHeavyScopesIncludingMailclient() {
        for (optional in listOf("mailclient", "events", "surveys_filling", "surveys_reports", "placement_tests", "slips", "staff_perspective", "photo", "email")) {
            assertFalse("DEFAULT_SCOPES must not force optional scope $optional", StudentServices.hasScope(FeatureAccess.DEFAULT_SCOPES, optional))
        }
        for (core in FeatureAccess.CORE_SCOPES) {
            assertTrue("DEFAULT_SCOPES must include core scope $core", StudentServices.hasScope(FeatureAccess.DEFAULT_SCOPES, core))
        }
    }

    @Test fun granularOptionalScopesToggleIndependently() {
        val base = FeatureAccess.DEFAULT_SCOPES
        val withMail = FeatureAccess.change(base, "mailclient", true)
        assertTrue(FeatureAccess.selected(withMail, "mailclient"))
        assertFalse(FeatureAccess.selected(withMail, "events"))
        assertFalse(FeatureAccess.selected(withMail, "surveys"))
        assertFalse(FeatureAccess.selected(withMail, "placement_tests"))
        assertFalse(FeatureAccess.selected(withMail, "slips"))
        assertFalse(FeatureAccess.selected(withMail, "lecturer_surveys"))
        val withoutMail = FeatureAccess.change(withMail, "mailclient", false)
        assertFalse(FeatureAccess.selected(withoutMail, "mailclient"))
        assertTrue(StudentServices.hasScope(withoutMail, "grades"))
        assertTrue(StudentServices.hasScope(withoutMail, "studies"))
        assertTrue(StudentServices.hasScope(withoutMail, "offline_access"))
    }

    @Test fun withCoreScopesNormalizesAndEnsuresCoreAccess() {
        val result = FeatureAccess.withCoreScopes("mailclient| |mailclient|custom")
        assertTrue(StudentServices.hasScope(result, "mailclient"))
        assertTrue(StudentServices.hasScope(result, "custom"))
        assertTrue(StudentServices.hasScope(result, "grades"))
        assertTrue(StudentServices.hasScope(result, "studies"))
        assertTrue(StudentServices.hasScope(result, "offline_access"))
    }

    @Test fun stalledAndSlowContinuousResponsesShareABoundedBudget() {
        var time = 0L
        val budget = RequestBudget { time }
        assertEquals(20_000, budget.readTimeout())
        time = 44_000_000_000L
        assertEquals(1000, budget.readTimeout())
        time = 45_000_000_000L
        assertThrows(SocketTimeoutException::class.java) { budget.readTimeout() }
    }

    @Test fun interruptedRequestsDoNotContinueReading() {
        try {
            Thread.currentThread().interrupt()
            assertThrows(InterruptedIOException::class.java) { RequestBudget().readTimeout() }
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun customBudgetSharesTheSameDeadlineAcrossReads() {
        var time = 0L
        val budget = RequestBudget(20_000L) { time }
        assertEquals(20_000, budget.readTimeout())
        time = 19_500_000_000L
        assertEquals(500, budget.readTimeout())
        time = 20_000_000_000L
        assertTrue(budget.expired())
        assertThrows(SocketTimeoutException::class.java) { budget.readTimeout() }
    }

    @Test fun absentServerCooldownUsesASafeFallbackWithoutAutomaticReplay() {
        assertEquals(31_000L, ApiFailure(429, "{}", null, 1000).retryAt)
        assertEquals(6_000L, ApiFailure(503, "{}", null, 1000).retryAt)
        assertEquals(0L, ApiFailure(403, "{}", null, 1000).retryAt)
    }
}
