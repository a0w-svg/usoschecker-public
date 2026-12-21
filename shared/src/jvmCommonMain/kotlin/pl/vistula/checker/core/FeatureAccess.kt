package pl.vistula.checker.core

/** Feature choices preserve custom scopes and never pretend to change an existing token. */
object FeatureAccess {
    /** Always-required core scopes for student accounts. Optional features must never be forced here. */
    val CORE_SCOPES = listOf("grades", "studies", "offline_access")

    /**
     * Default scopes requested for a new sign-in on both Android and Desktop.
     * Heavy/sensitive optional scopes (`mailclient`, `events`, `surveys_filling`, `surveys_reports`,
     * `placement_tests`, `slips`, `staff_perspective`, `photo`, `email`) are opt-in only.
     */
    const val DEFAULT_SCOPES = "grades|studies|payments|cards|adm_documents|crstests|offline_access"

    private val EXTRAS_KEYS = setOf("events", "mailclient", "surveys", "placement_tests", "slips", "lecturer_surveys")
    private val EXTRAS_SCOPES = setOf("events", "mailclient", "placement_tests", "slips", "surveys_reports", "surveys_filling")

    val optional = linkedMapOf(
        "payments" to setOf("payments"),
        "cards" to setOf("cards"),
        "documents" to setOf("adm_documents"),
        "tests" to setOf("crstests"),
        "profile" to setOf("photo", "email"),
        "mailclient" to setOf("mailclient"),
        "events" to setOf("events"),
        "surveys" to setOf("surveys_filling"),
        "placement_tests" to setOf("placement_tests"),
        "slips" to setOf("slips"),
        "lecturer" to setOf("staff_perspective", "crstests"),
        "lecturer_surveys" to setOf("surveys_reports")
    )

    private fun scopesFor(feature: String): Set<String> =
        if (feature == "extras") EXTRAS_SCOPES else optional.getValue(feature)

    fun withCoreScopes(scopes: String): String {
        val result = StudentServices.normalizeScopes(scopes).split('|').filter { it.isNotEmpty() }.toMutableSet()
        result.addAll(CORE_SCOPES)
        return result.joinToString("|")
    }

    fun selected(scopes: String, feature: String): Boolean =
        scopesFor(feature).all { StudentServices.hasScope(scopes, it) }

    fun change(scopes: String, feature: String, enabled: Boolean): String {
        val result = StudentServices.normalizeScopes(scopes).split('|').filter { it.isNotEmpty() }.toMutableSet()
        val values = scopesFor(feature)
        if (enabled) {
            result.addAll(values)
        } else {
            val excludedKeys = if (feature == "extras") EXTRAS_KEYS else setOf(feature)
            val stillNeeded = optional.entries
                .filter { it.key !in excludedKeys && selected(scopes, it.key) }
                .flatMap { it.value }
                .toSet()
            result.removeAll(values - stillNeeded)
        }
        result.addAll(CORE_SCOPES)
        return result.joinToString("|")
    }
}
