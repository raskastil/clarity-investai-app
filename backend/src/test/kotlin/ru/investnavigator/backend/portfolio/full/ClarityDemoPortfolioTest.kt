package ru.investnavigator.backend.portfolio.full

import org.flywaydb.core.Flyway
import org.junit.Assume.assumeTrue
import org.postgresql.ds.PGSimpleDataSource
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.Overview
import ru.investnavigator.api.models.TradeSide
import ru.investnavigator.api.models.TransactionRequest
import ru.investnavigator.backend.auth.full.AccountSecrets
import ru.investnavigator.backend.auth.full.AccountsFeature
import ru.investnavigator.backend.auth.full.transaction
import ru.investnavigator.backend.market.full.MarketHttp
import ru.investnavigator.backend.market.full.MarketService
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ClarityDemoPortfolioTest {
    @Test
    fun migratingPreservesExistingLedgerAndNewDemoComparesTheSameHoldingsAtBothMarks() {
        val url = System.getenv("INVEST_ACCOUNTS_TEST_JDBC_URL")
        assumeTrue("Set INVEST_ACCOUNTS_TEST_JDBC_URL to run PostgreSQL integration tests", url != null)
        val schema = "clarity_demo_" + UUID.randomUUID().toString().replace("-", "")
        val db = PGSimpleDataSource().apply {
            setURL(requireNotNull(url))
            System.getenv("INVEST_ACCOUNTS_TEST_DB_USER")?.let { user = it }
            System.getenv("INVEST_ACCOUNTS_TEST_DB_PASSWORD")?.let { password = it }
            currentSchema = schema
        }
        val clock = Clock.fixed(Instant.parse("2026-11-01T12:00:00Z"), ZoneOffset.UTC)
        val market = MarketService(db, clock = clock, http = MarketHttp { error("Demo must stay offline") })
        val portfolioMarket = PortfolioMarket(
            eligibleInstrument = { demo, id ->
                val instrument = market.instrument(demo, id)
                val increment = market.quantityIncrement(demo, id)
                if (instrument != null && increment != null) EligibleInstrument(instrument, increment) else null
            },
            quote = market::quote,
            datedFx = market::fx,
            source = market::portfolioSource,
        )
        fun flyway() = Flyway.configure().dataSource(db).schemas(schema)

        try {
            flyway().target("5").load().migrate()
            val sale = TransactionRequest(
                UUID.randomUUID(), SBER, TradeSide.SELL, "20", rub("260"), rub("0"),
            )
            val (legacyToken, legacyLedger) = AccountsFeature(db, portfolioMarket, clock = clock).use { app ->
                val token = AccountSecrets.newToken()
                db.transaction { connection ->
                    val id = app.accounts.demo(connection, ExperienceMode.BEGINNER, token)
                    app.portfolio.seed(connection, id)
                }
                val owner = assertNotNull(app.accounts.resolve(token))
                assertEquals(rub("400.00"), app.portfolio.create(owner, sale).realizedGain)
                token to app.portfolio.transactions(owner)
            }

            flyway().load().migrate()
            val token = AccountsFeature(db, portfolioMarket, clock = clock).use { app ->
                val legacyOwner = assertNotNull(app.accounts.resolve(legacyToken))
                assertEquals(legacyLedger, app.portfolio.transactions(legacyOwner))
                assertEquals(rub("243300.00"), app.portfolio.overview(legacyOwner).openValue)

                val token = app.demo(ExperienceMode.BEGINNER).get("accessToken").asString
                val owner = assertNotNull(app.accounts.resolve(token))
                val positions = app.portfolio.positions(owner)
                assertEquals(
                    mapOf(
                        SBER to listOf("120", "28800.00", "31200.00"),
                        "MOEX:TQBR:VTBR" to listOf("1000", "107200.00", "122300.00"),
                        "DEMOCRYPTO:ETH:USD" to listOf("0.02", "6000.00", "6000.00"),
                        "DEMOCRYPTO:BTC:USD" to listOf("0.004", "22000.00", "24000.00"),
                        "DEMO:FICTIONAL:BLB" to listOf("4000", "60000.00", "65000.00"),
                    ),
                    positions.associate {
                        it.getAsJsonObject("instrument").get("id").asString to listOf(
                            it.get("quantity").asString,
                            it.getAsJsonObject("costBasis").get("amount").asString,
                            it.getAsJsonObject("value").get("amount").asString,
                        )
                    },
                )
                val sber = positions.single { it.getAsJsonObject("instrument").get("id").asString == SBER }
                assertEquals("642.00", sber.getAsJsonObject("dailyGain").get("amount").asString)
                assertEquals("2.10", sber.get("dailyPercent").asString)
                assertEquals("PREVIOUS_CLOSE", sber.get("dailyBasis").asString)

                val ether = positions.single { it.getAsJsonObject("instrument").get("id").asString == "DEMOCRYPTO:ETH:USD" }
                assertEquals("-42.00", ether.getAsJsonObject("dailyGain").get("amount").asString)
                assertEquals("ROLLING_24H", ether.get("dailyBasis").asString)

                val overview = app.portfolio.overview(owner)
                assertEquals(rub("248500.00"), overview.openValue)
                assertEquals(rub("224000.00"), overview.costBasis)
                assertEquals(rub("24500.00"), overview.unrealizedGain)
                assertEquals("10.94", overview.unrealizedPercent)
                assertEquals(rub("244600.00"), overview.previousOpenValue)
                assertEquals(rub("3900.00"), overview.dailyGain)
                assertEquals("1.59", overview.dailyPercent)
                assertEquals(Overview.DailyBasis.DEMO_REFERENCE, overview.dailyBasis)
                assertEquals(
                    mapOf(InstrumentKind.STOCK to "61.77", InstrumentKind.FUND to "26.16", InstrumentKind.CRYPTO to "12.07"),
                    overview.allocation.associate { it.kind to it.percent },
                )

                val recorded = app.portfolio.create(owner, sale)
                assertEquals(rub("400.00"), recorded.realizedGain)
                assertEquals(recorded, app.portfolio.create(owner, sale))
                assertEquals(6, app.portfolio.transactions(owner).size)
                val after = app.portfolio.overview(owner)
                assertEquals(rub("243300.00"), after.openValue)
                assertEquals(rub("239507.00"), after.previousOpenValue)
                assertEquals(rub("3793.00"), after.dailyGain)
                assertEquals("1.58", after.dailyPercent)
                assertEquals(legacyLedger, app.portfolio.transactions(legacyOwner))
                token
            }

            AccountsFeature(db, portfolioMarket, clock = clock).use { restarted ->
                val owner = assertNotNull(restarted.accounts.resolve(token))
                assertEquals(rub("243300.00"), restarted.portfolio.overview(owner).openValue)
                assertEquals(rub("400.00"), restarted.portfolio.transactions(owner).first().realizedGain)
                restarted.portfolio.reset(owner)
                assertEquals(rub("248500.00"), restarted.portfolio.overview(owner).openValue)
                assertEquals(5, restarted.portfolio.transactions(owner).size)
            }
        } finally {
            db.connection.use { connection ->
                connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE") }
            }
        }
    }

    private fun rub(amount: String) = Money(amount, "RUB")

    private companion object {
        const val SBER = "MOEX:TQBR:SBER"
    }
}
