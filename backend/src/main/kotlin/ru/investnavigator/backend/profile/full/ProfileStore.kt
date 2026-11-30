package ru.investnavigator.backend.profile.full

import com.google.gson.JsonObject
import io.ktor.http.HttpStatusCode
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.api.models.Onboarding
import ru.investnavigator.api.models.Profile
import ru.investnavigator.api.models.ProfilePreferences
import ru.investnavigator.api.models.RiskAnswer
import ru.investnavigator.api.models.RiskAnswers
import ru.investnavigator.api.models.RiskProfile
import ru.investnavigator.api.models.ThemePreference
import ru.investnavigator.backend.auth.full.AccountFault
import ru.investnavigator.backend.auth.full.CurrentOwner
import ru.investnavigator.backend.auth.full.accountJson
import ru.investnavigator.backend.auth.full.databaseInstant
import ru.investnavigator.backend.auth.full.instant
import ru.investnavigator.backend.auth.full.invalid
import ru.investnavigator.backend.auth.full.optionalString
import ru.investnavigator.backend.auth.full.ownerLock
import ru.investnavigator.backend.auth.full.parseEnum
import ru.investnavigator.backend.auth.full.query
import ru.investnavigator.backend.auth.full.string
import ru.investnavigator.backend.auth.full.stringValue
import ru.investnavigator.backend.auth.full.transaction
import ru.investnavigator.backend.auth.full.unauthorized
import ru.investnavigator.backend.auth.full.update
import ru.investnavigator.backend.auth.full.utc
import java.sql.Connection
import java.sql.ResultSet
import java.time.Clock
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID
import javax.sql.DataSource

internal class ProfileStore(
    private val dataSource: DataSource,
    private val clock: Clock,
    private val supportedBases: (Boolean) -> Set<String>,
) {
    fun read(owner: CurrentOwner): JsonObject = dataSource.connection.use { read(it, owner.id).wire() }

    fun read(db: Connection, id: UUID): OwnerProfile = db.query("SELECT * FROM demo_owner WHERE id = ?", id) {
        if (!it.next()) unauthorized()
        OwnerProfile(
            Profile(
                id = id,
                mode = parseEnum(it.getString("mode")),
                demo = it.getString("owner_type") == "DEMO",
                baseCurrency = it.getString("base_currency"),
                preferences = ProfilePreferences(
                    theme = parseEnum<ThemePreference>(it.getString("theme")),
                    mode = parseEnum<ExperienceMode>(it.getString("mode")),
                    baseCurrency = it.getString("base_currency"),
                ),
                onboarding = it.onboarding(),
            ),
            it.getString("first_name"),
            it.getString("last_name"),
            it.getString("age_band"),
            (it.getArray("preferred_markets").array as Array<*>).map { market -> market as String },
            it.getBoolean("allow_external_models"),
            it.getString("onboarding_experience"),
        )
    }

    fun patch(owner: CurrentOwner, body: JsonObject): JsonObject {
        val mode = body.optionalString("mode", 12)?.let { parseEnum<ExperienceMode>(it).name }
        val theme = body.optionalString("theme", 12)?.let { parseEnum<ThemePreference>(it).name }
        val base = body.optionalString("baseCurrency", 3)?.also {
            if (it !in supportedBases(owner.syntheticDataset)) invalid("Валюта портфеля не поддерживается.")
        }
        val identity = ProfileIdentity.parse(body)
        val markets = body.get("markets")?.let {
            if (!it.isJsonArray || it.asJsonArray.size() > 32) invalid()
            it.asJsonArray.map { entry ->
                entry.stringValue(24).also { market -> if (!marketFormat.matches(market)) invalid() }
            }.also { values -> if (values.distinct().size != values.size) invalid() }
        }
        val externalModels = body.get("allowExternalModels")?.let {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isBoolean) invalid()
            it.asBoolean
        }
        return dataSource.transaction { db ->
            db.ownerLock(owner.id)
            db.update(
                """
                UPDATE demo_owner SET
                    mode = coalesce(?, mode), theme = coalesce(?, theme), base_currency = coalesce(?, base_currency),
                    first_name = CASE WHEN ? THEN ? ELSE first_name END,
                    last_name = CASE WHEN ? THEN ? ELSE last_name END,
                    age_band = CASE WHEN ? THEN ? ELSE age_band END,
                    preferred_markets = coalesce(?, preferred_markets),
                    allow_external_models = coalesce(?, allow_external_models)
                WHERE id = ?
                """.trimIndent(),
                mode, theme, base, body.has("firstName"), identity.firstName, body.has("lastName"), identity.lastName,
                body.has("ageBand"), identity.ageBand, markets?.let { db.createArrayOf("text", it.toTypedArray()) },
                externalModels, owner.id,
            )
            read(db, owner.id).wire()
        }
    }

    fun onboarding(owner: CurrentOwner): JsonObject = dataSource.connection.use { db ->
        db.query("SELECT mode, onboarding_completed_at, onboarding_experience FROM demo_owner WHERE id = ?", owner.id) {
            if (!it.next()) unauthorized()
            it.onboarding().wire(it.getString("onboarding_experience"))
        }
    }

    fun saveOnboarding(owner: CurrentOwner, body: JsonObject): JsonObject {
        val mode = parseEnum<ExperienceMode>(body.string("mode", 12))
        val experience = body.get("experience")?.let { parseEnum<OnboardingExperience>(it.stringValue(16)) }
        val completion = body.optionalString("completedAt", 40)?.let {
            try {
                OffsetDateTime.parse(it).toInstant()
            } catch (_: DateTimeParseException) {
                invalid()
            }
        } ?: clock.databaseInstant()
        return dataSource.connection.use { db ->
            db.query(
                """
                UPDATE demo_owner SET mode = ?, onboarding_completed_at = ?,
                    onboarding_experience = coalesce(?, onboarding_experience)
                WHERE id = ? RETURNING mode, onboarding_completed_at, onboarding_experience
                """.trimIndent(),
                mode.name, completion, experience?.name, owner.id,
            ) {
                if (!it.next()) unauthorized()
                it.onboarding().wire(it.getString("onboarding_experience"))
            }
        }
    }

    fun risk(owner: CurrentOwner): RiskProfile = assessedRisk(owner.id)
        ?: throw AccountFault(HttpStatusCode.NotFound, "not_found", "Учебный профиль риска ещё не рассчитан.")

    fun assessedRisk(ownerId: UUID): RiskProfile? = dataSource.connection.use { db ->
        db.query("SELECT risk_level, risk_version, risk_assessed_at FROM demo_owner WHERE id = ?", ownerId) {
            if (!it.next()) unauthorized()
            val level = it.getString("risk_level") ?: return@query null
            RiskProfile(parseEnum(level), it.instant("risk_assessed_at")?.utc(), it.getString("risk_version"))
        }
    }

    fun saveRisk(owner: CurrentOwner, body: JsonObject): RiskProfile {
        val input = RiskQuestionnaire.parse(body)
        val risk = RiskQuestionnaire.assess(input, clock.databaseInstant().utc())
        dataSource.connection.use { db ->
            db.update(
                """
                UPDATE demo_owner SET risk_level = ?, risk_version = ?, risk_assessed_at = ?, risk_answers = ?::jsonb
                WHERE id = ?
                """.trimIndent(),
                risk.level.name, risk.questionnaireVersion, risk.assessedAt, accountJson.toJson(input), owner.id,
            )
        }
        return risk
    }

    private fun ResultSet.onboarding() = Onboarding(
        mode = parseEnum(getString("mode")),
        completedAt = instant("onboarding_completed_at")?.utc(),
    )

    private companion object {
        val marketFormat = Regex("[A-Z][A-Z0-9_]{0,23}")
    }
}

internal data class ProfileIdentity(val firstName: String?, val lastName: String?, val ageBand: String?) {
    companion object {
        private val ageBandFormat = Regex("[A-Za-z0-9][A-Za-z0-9_+\\-]{0,23}")

        fun parse(body: JsonObject) = ProfileIdentity(
            body.optionalString("firstName", 80)?.validatedName(),
            body.optionalString("lastName", 80)?.validatedName(),
            body.optionalString("ageBand", 24)?.also { if (!ageBandFormat.matches(it)) invalid() },
        )

        private fun String.validatedName() = trim().also {
            if (it.isEmpty() || it.any(Char::isISOControl)) invalid()
        }
    }
}

private enum class OnboardingExperience { NONE, UNDER_ONE_YEAR, OVER_ONE_YEAR }

private fun Onboarding.wire(experience: String?): JsonObject = accountJson.toJsonTree(this).asJsonObject.apply {
    experience?.let { addProperty("experience", it) }
}

internal class OwnerProfile(
    val profile: Profile,
    private val firstName: String?,
    private val lastName: String?,
    private val ageBand: String?,
    private val markets: List<String>,
    private val allowExternalModels: Boolean,
    private val experience: String?,
) {
    fun wire(): JsonObject = accountJson.toJsonTree(profile).asJsonObject.apply {
        getAsJsonObject("preferences").apply {
            firstName?.let { addProperty("firstName", it) }
            lastName?.let { addProperty("lastName", it) }
            ageBand?.let { addProperty("ageBand", it) }
            add("markets", accountJson.toJsonTree(markets))
            addProperty("allowExternalModels", allowExternalModels)
        }
        experience?.let { getAsJsonObject("onboarding").addProperty("experience", it) }
    }
}

internal object RiskQuestionnaire {
    private val choices = mapOf(
        "experience" to listOf("none", "under_one_year", "over_one_year"),
        "drawdown_tolerance" to listOf("up_to_5_percent", "up_to_15_percent", "up_to_30_percent"),
        "investment_horizon" to listOf("under_one_year", "one_to_five_years", "over_five_years"),
        "liquidity_need" to listOf("within_three_months", "within_one_year", "flexible"),
    )

    fun parse(body: JsonObject): RiskAnswers {
        val version = body.string("questionnaireVersion", 8)
        val entries = body.get("answers")?.takeIf { it.isJsonArray }?.asJsonArray ?: invalid()
        if (entries.size() !in 1..choices.size) invalid()
        val answers = entries.map {
            if (!it.isJsonObject) invalid()
            RiskAnswer(it.asJsonObject.string("questionId", 32), it.asJsonObject.string("optionId", 32))
        }
        return RiskAnswers(version, answers)
    }

    fun assess(input: RiskAnswers, at: OffsetDateTime): RiskProfile {
        val level = when (input.questionnaireVersion) {
            "1" -> scoreQuestionnaire(input.answers)
            "2" -> selectedRisk(input.answers)
            else -> invalid()
        }
        return RiskProfile(level, at, input.questionnaireVersion)
    }

    private fun scoreQuestionnaire(answers: List<RiskAnswer>): RiskProfile.Level {
        if (answers.size != choices.size || answers.map { it.questionId }.toSet() != choices.keys) invalid()
        val score = answers.sumOf { answer ->
            choices.getValue(answer.questionId).indexOf(answer.optionId).also { if (it < 0) invalid() }
        }
        return when (score) {
            in 0..2 -> RiskProfile.Level.CONSERVATIVE
            in 3..5 -> RiskProfile.Level.BALANCED
            else -> RiskProfile.Level.AGGRESSIVE
        }
    }

    private fun selectedRisk(answers: List<RiskAnswer>): RiskProfile.Level {
        val choice = answers.singleOrNull()?.takeIf { it.questionId == "risk_preference" } ?: invalid()
        return when (choice.optionId) {
            "conservative" -> RiskProfile.Level.CONSERVATIVE
            "balanced" -> RiskProfile.Level.BALANCED
            "aggressive" -> RiskProfile.Level.AGGRESSIVE
            else -> invalid()
        }
    }
}
