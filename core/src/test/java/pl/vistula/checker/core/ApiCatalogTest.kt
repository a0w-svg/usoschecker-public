package pl.vistula.checker.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ApiCatalogTest {
    @Test
    fun catalogSearchUsesPolishAliasesAndRespectsModuleSelection() {
        val cards = JSONObject().put("name", "services/cards/mcard2").put("brief_description", "Student card")
        assertTrue(ApiCatalog.matches(cards, "", "legitymacje"))
        assertFalse(ApiCatalog.matches(cards, "grades", "legitymacje"))
        assertEquals("examrep2", ApiCatalog.module("services/examrep2/exam/grades"))
        assertEquals(1, ApiCatalog.modules(JSONArray().put(cards))["cards"]!!.toInt())
    }

    @Test
    fun restoredDraftsExcludeCredentialsAndActivationData() {
        val draft = JSONObject().put("order_id", "42").put("token", "secret").put("distribution_pass", "secret")
            .put("code", "secret").put("key", "secret").put("fields", "id|status").put("__transport", 1)
        val safe = ApiCatalog.restorableDrafts(JSONObject().put("services/cards/mcard_order2", draft))
        assertFalse(safe.toString().contains("secret"))
        assertTrue(safe.toString().contains("42"))
        assertTrue(safe.toString().contains("__transport"))
        assertTrue(ApiCatalog.sensitiveParameter("key"))
    }

    @Test
    fun permissionCheckUsesWholeScopeNames() {
        val metadata = JSONObject().put("auth_options", JSONObject().put("scopes", JSONArray().put("cards").put("grades")))
        assertEquals(listOf("cards"), ApiCatalog.missingScopes(metadata, "grades|old_cards"))
        assertTrue(ApiCatalog.missingScopes(metadata, "grades|cards").isEmpty())
    }

    @Test
    fun credentialResponsesIncludeLegacyAndCurrentMobileActivationEndpoints() {
        for (method in listOf(
            "services/cards/mcard", "services/cards/mcard2", "services/cards/mcard_order",
            "services/cards/mcard_order2", "services/oauth/access_token", "services/oauth2/impersonated_token"
        )) {
            assertTrue(method, ApiCatalog.credentialResponse(method))
        }
        assertFalse(ApiCatalog.credentialResponse("services/cards/user"))
        assertFalse(ApiCatalog.credentialResponse("services/apisrv/installation"))
    }

    @Test
    fun everyReviewedReadHasOfflineMetadataAndCompleteForm() {
        val dir = java.io.File("../app/src/main/assets/api")
        val index = JSONArray(dir.resolve("index.json").readText())
        val reads = ApiReadMethods.filter(index)
        assertEquals(592, index.length())
        assertEquals(365, reads.length())
        val seen = mutableSetOf<String>()
        for (i in 0 until reads.length()) {
            val name = reads.getJSONObject(i).getString("name")
            assertTrue(name, seen.add(name))
            val meta = JSONObject(dir.resolve(name.replace("/", "__") + ".json").readText())
            assertEquals(name, meta.getString("name"))
            assertFalse(name, meta.getJSONObject("auth_options").getBoolean("administrative_only"))
            assertFalse(name, ApiCatalog.credentialResponse(name))
            assertFalse(name, ApiCatalog.lecturerWriteMethod(name))
            val args = meta.getJSONArray("arguments")
            val fields = ApiCatalog.formArguments(meta)
            val keys = fields.map { it.getString("name") }
            assertEquals(name, keys.size, keys.distinct().size)
            for (j in 0 until args.length()) {
                val key = args.getJSONObject(j).getString("name")
                if (!key.startsWith("oauth_")) assertTrue("$name/$key", key in keys)
            }
        }
        assertEquals(ApiReadMethods.names, seen)
        assertTrue("services/attendance/student_attendances" in seen)
        assertFalse("services/attendance/update_student_attendances" in seen)
        assertFalse("services/committees/member" in seen)
    }

    @Test
    fun readableResultsHandleLanguagesListsAndNonJson() {
        val input = """[{"course_name":{"pl":"Analiza","en":"Calculus"},"grades":[5,null],"done":false}]"""
        val text = ApiResultText.readable(input, "uk")!!
        assertTrue(text.contains("course name  Calculus"))
        assertTrue(text.contains("#1  5"))
        assertTrue(text.contains("#2  —"))
        assertTrue(text.contains("done  false"))
        assertTrue(ApiResultText.readable(input, "pl")!!.contains("Analiza"))
        assertEquals("—", ApiResultText.readable("[]", "pl"))
        assertNull(ApiResultText.readable("{", "en"))
        assertNull(ApiResultText.readable("text", "en"))
        assertNull(ApiResultText.readable("[" + " ".repeat(100000) + "]", "en"))
    }
}
