package pl.vistula.checker.core

/** Feature choices preserve custom scopes and never pretend to change an existing token. */
object FeatureAccess {
    val optional = linkedMapOf(
        "payments" to setOf("payments"),
        "cards" to setOf("cards"),
        "documents" to setOf("adm_documents"),
        "tests" to setOf("crstests"),
        "lecturer" to setOf("staff_perspective", "crstests"),
        "profile" to setOf("photo", "email"),
        "extras" to setOf("events", "mailclient", "placement_tests", "slips", "surveys_reports", "surveys_filling")
    )

    fun selected(scopes: String, feature: String): Boolean =
        optional.getValue(feature).all { StudentServices.hasScope(scopes, it) }

    fun change(scopes: String, feature: String, enabled: Boolean): String {
        val result = StudentServices.normalizeScopes(scopes).split('|').filter { it.isNotEmpty() }.toMutableSet()
        val values = optional.getValue(feature)
        if (enabled) {
            result.addAll(values)
        } else {
            val stillNeeded = optional.entries
                .filter { it.key != feature && selected(scopes, it.key) }
                .flatMap { it.value }
                .toSet()
            result.removeAll(values - stillNeeded)
        }
        result.addAll(listOf("grades", "studies", "offline_access"))
        return result.joinToString("|")
    }
}
