package ru.investnavigator.backend.profile.full

import com.google.gson.JsonParser
import ru.investnavigator.backend.auth.full.AccountsTestServer
import ru.investnavigator.backend.auth.full.query
import ru.investnavigator.backend.auth.full.update
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileIntegrationTest {
    @Test
    fun preferencesAndOnboardingPersistAndDemoResetRestoresOnlyItsFixtures() {
        val resetOwner = AtomicReference<UUID>()
        AccountsTestServer(resetHistory = { connection, owner ->
            assertFalse(connection.autoCommit)
            resetOwner.set(owner)
        }).use { app ->
            val first = app.demo()
            val second = app.demo("PRO")
            val firstId = app.ownerId(first)
            val secondId = app.ownerId(second)
            val response = app.request(
                "me", "PATCH",
                """{
                    "mode":"PRO","theme":"DARK","baseCurrency":"RUB","firstName":"Анна","lastName":"Смирнова",
                    "ageBand":"25_34","markets":["MOEX","DEMOCRYPTO"],"allowExternalModels":true
                }""".trimIndent(),
                first,
            )
            assertEquals(200, response.status)
            val preferences = app.request("me", bearer = first).json.getAsJsonObject("preferences")
            assertEquals("Анна", preferences.get("firstName").asString)
            assertEquals("Смирнова", preferences.get("lastName").asString)
            assertEquals("25_34", preferences.get("ageBand").asString)
            assertEquals("DARK", preferences.get("theme").asString)
            assertEquals(listOf("MOEX", "DEMOCRYPTO"), preferences.getAsJsonArray("markets").map { it.asString })
            assertTrue(preferences.get("allowExternalModels").asBoolean)
            val other = app.request("me", bearer = second).json
            assertFalse(other.getAsJsonObject("preferences").has("firstName"))
            assertFalse(other.getAsJsonObject("preferences").get("allowExternalModels").asBoolean)
            val completed = app.request("me/onboarding", "PUT", """{"mode":"BEGINNER"}""", first)
            assertEquals(200, completed.status)
            assertEquals(app.clock.instant().toString(), completed.json.get("completedAt").asString)
            assertEquals(completed.body, app.request("me/onboarding", bearer = first).body)
            app.request("me", "PATCH", """{"baseCurrency":"ZZZ"}""", first).assertError(400, "invalid_request")
            assertEquals(200, app.request("me", "PATCH", """{"firstName":null}""", first).status)
            assertFalse(app.request("me", bearer = first).json.getAsJsonObject("preferences").has("firstName"))

            app.db.connection.use { db ->
                listOf(firstId, secondId).forEach { owner ->
                    db.update(
                        """
                        INSERT INTO chat_turn (owner_id, conversation_id, message_id, instrument_id,
                            question, answer_id, answer, mode, observed_at)
                        VALUES (?, ?, ?, 'MOEX:TQBR:SBER', 'Question', ?, 'Answer', 'BEGINNER', ?)
                        """.trimIndent(),
                        owner, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), app.clock.instant(),
                    )
                }
            }
            val trade = """{
                "id":"${UUID.randomUUID()}", "instrumentId":"MOEX:TQBR:SBER", "side":"BUY", "quantity":"5",
                "unitPrice":{"amount":"240","currency":"RUB"}, "fee":{"amount":"0","currency":"RUB"}
            }""".trimIndent()
            assertEquals(201, app.request("portfolio/transactions", "POST", trade, first).status)
            assertEquals(201, app.request("portfolio/transactions", "POST", trade, second).status)
            assertEquals(204, app.request("demo/reset", "POST", bearer = first).status)
            assertEquals(firstId, resetOwner.get())
            assertEquals(firstId, app.ownerId(first))
            assertEquals(5, JsonParser.parseString(app.request("portfolio/transactions", bearer = first).body).asJsonArray.size())
            assertEquals(6, JsonParser.parseString(app.request("portfolio/transactions", bearer = second).body).asJsonArray.size())
            assertEquals("BEGINNER", app.request("me", bearer = first).json.get("mode").asString)
            app.db.connection.use { db ->
                assertEquals(listOf(secondId), db.query("SELECT owner_id FROM chat_turn") { rows ->
                    buildList { while (rows.next()) add(rows.getObject(1, UUID::class.java)) }
                })
            }
            app.clock.advance(Duration.ofDays(7))
            app.request("me", bearer = first).assertError(401, "unauthorized")
        }
    }

    @Test
    fun riskRetakeReplacesResultAndSkippingLeavesNoAssessment() = AccountsTestServer().use { app ->
        val bearer = app.demo()
        app.request("me/risk-profile", bearer = bearer).assertError(404, "not_found")
        val first = app.request("me/risk-profile", "PUT", risk("none", "up_to_5_percent"), bearer)
        assertEquals(200, first.status)
        assertEquals("CONSERVATIVE", first.json.get("level").asString)
        app.clock.advance(Duration.ofSeconds(5))
        val retake = app.request("me/risk-profile", "PUT", risk("over_one_year", "up_to_30_percent"), bearer)
        assertEquals(200, retake.status)
        assertEquals("BALANCED", retake.json.get("level").asString)
        assertEquals(app.clock.instant().toString(), retake.json.get("assessedAt").asString)
        assertEquals(retake.body, app.request("me/risk-profile", bearer = bearer).body)
        app.request("me/risk-profile", "PUT", risk("invalid", "up_to_30_percent"), bearer).assertError(400, "invalid_request")
    }

    @Test
    fun upgradePreservesExistingSessionAndIndependentProfileChoices() = AccountsTestServer(schemaVersion = "5").use { app ->
        val email = "prior-account@example.test"
        val login = app.verifiedAccount(email)
        val bearer = login.get("accessToken").asString
        app.db.connection.use { db ->
            assertEquals(1, db.update(
                """
                UPDATE demo_owner SET mode = 'PRO', theme = 'DARK', base_currency = 'USD',
                    first_name = 'Анна', last_name = 'Смирнова', age_band = '25_34',
                    preferred_markets = ARRAY['MOEX', 'DEMOCRYPTO'], onboarding_completed_at = ?
                WHERE email = ?
                """.trimIndent(),
                app.clock.instant(), email,
            ))
        }
        val legacyRisk = app.request("me/risk-profile", "PUT", risk("none", "up_to_5_percent"), bearer)
        assertEquals(200, legacyRisk.status)

        app.restart()

        val profile = app.request("me", bearer = bearer)
        assertEquals(200, profile.status)
        val ownerId = profile.json.get("id").asString
        val preferences = profile.json.getAsJsonObject("preferences")
        assertEquals("PRO", preferences.get("mode").asString)
        assertEquals("DARK", preferences.get("theme").asString)
        assertEquals("USD", preferences.get("baseCurrency").asString)
        assertEquals("Анна", preferences.get("firstName").asString)
        assertEquals("Смирнова", preferences.get("lastName").asString)
        assertEquals("25_34", preferences.get("ageBand").asString)
        assertEquals(listOf("MOEX", "DEMOCRYPTO"), preferences.getAsJsonArray("markets").map { it.asString })
        val legacyOnboarding = app.request("me/onboarding", bearer = bearer).json
        assertEquals(app.clock.instant().toString(), legacyOnboarding.get("completedAt").asString)
        assertFalse(legacyOnboarding.has("experience"))
        assertEquals(legacyRisk.body, app.request("me/risk-profile", bearer = bearer).body)

        val experience = app.request("me/onboarding", "PUT", """{"mode":"PRO","experience":"NONE"}""", bearer)
        assertEquals(200, experience.status)
        assertEquals("NONE", experience.json.get("experience").asString)
        assertEquals(legacyRisk.body, app.request("me/risk-profile", bearer = bearer).body)
        assertEquals(200, app.request("me", "PATCH", """{"mode":"BEGINNER","markets":["NASDAQ","FOREX"]}""", bearer).status)

        val riskChoice = app.request("me/risk-profile", "PUT", """{
            "questionnaireVersion":"2", "answers":[{"questionId":"risk_preference","optionId":"aggressive"}]
        }""".trimIndent(), bearer)
        assertEquals(200, riskChoice.status)
        assertEquals("AGGRESSIVE", riskChoice.json.get("level").asString)
        assertEquals("2", riskChoice.json.get("questionnaireVersion").asString)
        val saved = app.request("me/onboarding", "PUT", """{"mode":"BEGINNER"}""", bearer)
        assertEquals("NONE", saved.json.get("experience").asString)
        app.request("me/onboarding", "PUT", """{"mode":"PRO","experience":"PRO"}""", bearer)
            .assertError(400, "invalid_request")

        app.restart()
        val refreshBody = """{"refreshToken":"${login.get("refreshToken").asString}"}"""
        val restored = app.request("auth/refresh", "POST", refreshBody)
        assertEquals(200, restored.status)
        val newBearer = restored.json.get("accessToken").asString
        val afterRestart = app.request("me", bearer = newBearer).json
        assertEquals(ownerId, afterRestart.get("id").asString)
        assertEquals("BEGINNER", afterRestart.get("mode").asString)
        assertEquals(saved.json, afterRestart.getAsJsonObject("onboarding"))
        assertEquals(listOf("NASDAQ", "FOREX"), afterRestart.getAsJsonObject("preferences").getAsJsonArray("markets").map { it.asString })
        assertEquals(riskChoice.body, app.request("me/risk-profile", bearer = newBearer).body)
    }

    @Test
    fun liveDatasetSelectionSeparatesDemoAndRegisteredOwners() = AccountsTestServer(educationalMarketMode = false).use { app ->
        val demo = app.demo()
        val account = app.verifiedAccount("live@example.test").get("accessToken").asString
        assertEquals("EXCHANGE", app.request("capabilities").json.get("dataSource").asString)
        assertFalse(app.request("me", bearer = account).json.get("demo").asBoolean)
        assertEquals("EXCHANGE", app.request("portfolio/overview", bearer = account).json.getAsJsonObject("source").get("kind").asString)
        assertEquals("SYNTHETIC", app.request("portfolio/overview", bearer = demo).json.getAsJsonObject("source").get("kind").asString)
        assertTrue(app.market.observedDatasets.isNotEmpty() && app.market.observedDatasets.all { it })
        app.request("demo/reset", "POST", bearer = account).assertError(401, "unauthorized")
    }

    private fun risk(experience: String, drawdown: String) = """{
        "questionnaireVersion":"1",
        "answers":[
            {"questionId":"experience","optionId":"$experience"},
            {"questionId":"drawdown_tolerance","optionId":"$drawdown"},
            {"questionId":"investment_horizon","optionId":"under_one_year"},
            {"questionId":"liquidity_need","optionId":"within_three_months"}
        ]
    }""".trimIndent()
}
