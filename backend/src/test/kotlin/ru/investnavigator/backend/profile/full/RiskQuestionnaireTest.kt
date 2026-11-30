package ru.investnavigator.backend.profile.full

import ru.investnavigator.api.models.RiskAnswer
import ru.investnavigator.api.models.RiskAnswers
import ru.investnavigator.api.models.RiskProfile.Level
import ru.investnavigator.backend.auth.full.AccountFault
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RiskQuestionnaireTest {
    private val questions = listOf(
        "experience" to listOf("none", "under_one_year", "over_one_year"),
        "drawdown_tolerance" to listOf("up_to_5_percent", "up_to_15_percent", "up_to_30_percent"),
        "investment_horizon" to listOf("under_one_year", "one_to_five_years", "over_five_years"),
        "liquidity_need" to listOf("within_three_months", "within_one_year", "flexible"),
    )
    private val at = OffsetDateTime.parse("2026-11-06T13:00:00Z")

    @Test
    fun allLevelBoundaries() {
        val boundaries = listOf(
            listOf(0, 0, 0, 0) to Level.CONSERVATIVE,
            listOf(2, 0, 0, 0) to Level.CONSERVATIVE,
            listOf(2, 1, 0, 0) to Level.BALANCED,
            listOf(2, 2, 1, 0) to Level.BALANCED,
            listOf(2, 2, 2, 0) to Level.AGGRESSIVE,
            listOf(2, 2, 2, 2) to Level.AGGRESSIVE,
        )
        for ((scores, expected) in boundaries) {
            assertEquals(expected, RiskQuestionnaire.assess(RiskAnswers("1", answers(scores)), at).level)
        }
    }

    @Test
    fun invalidQuestionnaireVersionAndDuplicateQuestionAreRejected() {
        val valid = answers(listOf(0, 0, 0, 0))
        assertFailsWith<AccountFault> { RiskQuestionnaire.assess(RiskAnswers("3", valid), at) }
        assertFailsWith<AccountFault> { RiskQuestionnaire.assess(RiskAnswers("2", valid), at) }
        assertFailsWith<AccountFault> { RiskQuestionnaire.assess(RiskAnswers("1", valid.dropLast(1) + valid.first()), at) }
    }

    @Test
    fun directRiskChoiceUsesOnlyTheVersionTwoAnswer() {
        val choices = mapOf("conservative" to Level.CONSERVATIVE, "balanced" to Level.BALANCED, "aggressive" to Level.AGGRESSIVE)
        for ((option, level) in choices) {
            val input = RiskAnswers("2", listOf(RiskAnswer("risk_preference", option)))
            assertEquals(level, RiskQuestionnaire.assess(input, at).level)
        }
        assertFailsWith<AccountFault> {
            RiskQuestionnaire.assess(RiskAnswers("2", listOf(RiskAnswer("risk_preference", "skip"))), at)
        }
        assertFailsWith<AccountFault> {
            RiskQuestionnaire.assess(RiskAnswers("2", listOf(RiskAnswer("experience", "balanced"))), at)
        }
    }

    private fun answers(scores: List<Int>) = questions.zip(scores).map { (question, score) ->
        RiskAnswer(question.first, question.second[score])
    }
}
