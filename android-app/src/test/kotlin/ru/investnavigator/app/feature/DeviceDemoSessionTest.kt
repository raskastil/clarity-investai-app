package ru.investnavigator.app.feature

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import ru.investnavigator.api.infrastructure.Serializer
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class DeviceDemoSessionTest {
    private val sber = "MOEX:TQBR:SBER"
    private val clock = DemoClock()
    private val persistence = JsonArchive()
    private val feed = DeviceFeed(clock) {
        listOf("MOEX:TQBR:SBER,2026-10-30,255.10,262.40,253.20,260.00,45000")
    }
    private fun session() = DeviceDemoSession(persistence, feed, clock)

    @Test
    fun salesAndMessagesSurviveProcessRestartAndReplayExactlyOnce() = runTest {
        val app = session()
        val user = app.open(ExperienceMode.BEGINNER)
        assertEquals("248500.00", app.overview().openValue.amount)
        assertEquals("120", app.positions().single { it.instrument.id == sber }.quantity)
        assertEquals(5, app.positions().size)
        val empty = app.ranking()
        assertTrue(empty.demo)
        assertNull(empty.viewer.rank)
        val sale = TransactionRequest(UUID.randomUUID(), sber, TradeSide.SELL, "20", Money("260", "RUB"), Money("0", "RUB"))
        val receipts = listOf(async { app.trade(sale) }, async { app.trade(sale) }).awaitAll()
        assertEquals(receipts.first(), receipts.last())
        assertEquals("400.00", receipts.first().realizedGain?.amount)
        assertEquals("243300.00", app.overview().openValue.amount)
        assertEquals("100", app.positions().single { it.instrument.id == sber }.quantity)
        val ranking = app.ranking()
        assertEquals("2026-11", ranking.month)
        assertEquals("5200.00", ranking.viewer.proceedsRub)
        assertEquals("400.00", ranking.viewer.realizedRub)
        assertEquals("8.33", ranking.viewer.returnPercent)
        assertEquals(1, ranking.viewer.sales)
        assertTrue(ranking.rows.any { it.viewer })
        assertEquals(2, ranking.rows.count { it.rank == ranking.viewer.rank })
        val tooMany = runCatching { app.trade(sale.copy(id = UUID.randomUUID(), quantity = "110")) }.exceptionOrNull()
        assertEquals("insufficient_position", (tooMany as FeatureFailure).code)
        assertEquals(409, (runCatching { app.trade(sale.copy(quantity = "10")) }.exceptionOrNull() as FeatureFailure).status)

        val context = ChatContext(ChatContext.Kind.INSTRUMENT, sber)
        val convo = app.conversation(ConversationRequest(UUID.randomUUID(), context))
        val question = ChatRequest(UUID.randomUUID(), "Что показывает график?", sber, context, chartRange = ChartRange.DAY)
        val reply = app.send(convo.id, question)
        assertTrue(reply.assistant.text.contains("260"))
        assertTrue(reply.assistant.warnings!!.single().contains("на устройстве"))
        assertEquals(sber, reply.assistant.evidence!!.first().instrumentId)
        val restored = session()
        assertEquals(user.id, restored.open(ExperienceMode.PRO).id)
        assertEquals(receipts.first(), restored.trade(sale))
        assertEquals(6, restored.transactions().size)
        assertEquals(reply, restored.send(convo.id, question))
        assertEquals(2, restored.messages(convo.id).size)
        assertEquals(1, restored.conversations().size)
        assertEquals(409, (runCatching { restored.send(convo.id, question.copy(text = "Другой текст")) }.exceptionOrNull() as FeatureFailure).status)
        app.updateProfile(ProfilePreferences(baseCurrency = "USD", mode = ExperienceMode.PRO, theme = ThemePreference.DARK))
        assertEquals("2433.00", restored.overview().openValue.amount)
        assertEquals(ranking, restored.ranking())
        assertEquals(receipts.first(), restored.trade(sale))
        assertEquals(ThemePreference.DARK, restored.profile().theme)

        clock.now = Instant.parse("2026-11-30T21:00:00Z")
        assertEquals("2026-12", restored.ranking().month)
        assertNull(restored.ranking().viewer.returnPercent)
        val loss = sale.copy(id = UUID.randomUUID(), quantity = "10", unitPrice = Money("200", "RUB"), fee = Money("5", "RUB"))
        restored.trade(loss)
        assertEquals("-405.00", restored.ranking().viewer.realizedRub)
        assertEquals("-16.88", restored.ranking().viewer.returnPercent)
        assertTrue(restored.ranking().rows.last().viewer)
        val buy = sale.copy(id = UUID.randomUUID(), quantity = "10", side = TradeSide.BUY)
        restored.trade(buy)
        assertEquals(buy.id, restored.transactions().first().id)
        assertEquals("100", restored.positions().single { it.instrument.id == sber }.quantity)
        assertEquals(1, restored.ranking().viewer.sales)
    }

    @Test
    fun dashboardReevaluatesTheSeedAfterAConfirmedSaleAndBuy() = runTest {
        val vault = DemoVault()
        val remote = object : FeatureRepository by unsupportedRepository() {
            override suspend fun restore(): Pair<Credentials, Profile>? = null
            override suspend fun capabilities(): Capabilities = throw java.io.IOException()
        }
        val model = FeatureViewModel(OfflineAwareRepository(remote, session(), vault), TestFeatureStorage(), vault,
            CoroutineScope(Dispatchers.Unconfined))
        model.skipSetup(SetupDraft())
        model.portfolio()
        val original = checkNotNull(model.state.value.recommendation)
        assertTrue(original.finding.contains("ВТБ занимает 49,22 %"))
        model.refreshRecommendations()
        assertTrue(model.state.value.sameRecommendationSnapshot)
        assertSame(original, model.state.value.recommendation)

        val sale = TransactionRequest(UUID.randomUUID(), sber, TradeSide.SELL, "20", Money("260", "RUB"), Money("0", "RUB"))
        model.submitTrade(sale) {}
        val afterSale = checkNotNull(model.state.value.recommendation)
        assertTrue(afterSale.finding.contains("ВТБ занимает 50,27 %"))
        assertFalse(model.state.value.sameRecommendationSnapshot)
        model.submitTrade(sale.copy(id = UUID.randomUUID(), side = TradeSide.BUY)) {}
        assertEquals(original.finding, model.state.value.recommendation?.finding)
    }

    @Test
    fun chartAndDepthObserveTheAdvancingSyntheticFixture() = runTest {
        val app = session()
        app.open(ExperienceMode.PRO)
        val first = app.candles(sber, CandleInterval.FIFTEEN_MINUTES)
        val book = app.marketDepth(sber).snapshot!!
        clock.now = clock.now.plusSeconds(5)
        val next = app.candles(sber, CandleInterval.FIFTEEN_MINUTES)
        assertEquals(first.candles.dropLast(1), next.candles.dropLast(1))
        assertNotEquals(first.candles.last().close, next.candles.last().close)
        assertNotEquals(first.candles.last().volume, next.candles.last().volume)
        assertTrue(next.source.timestamp > first.source.timestamp)
        val updated = app.marketDepth(sber).snapshot!!
        assertNotEquals(book.bids, updated.bids)
        assertEquals(DepthSource.DEMO_SYNTHETIC, updated.source)
        assertTrue(updated.asks.first().price.toBigDecimal() > updated.bids.first().price.toBigDecimal())
    }

    @Test
    fun offlineOpeningAndRestorationKeepTheRemoteDemoCredentialInItsOwnSlot() = runTest {
        val vault = DemoVault()
        val remote = object : FeatureRepository by unsupportedRepository() {
            override suspend fun capabilities(): Capabilities = throw java.io.IOException()
        }
        val repository = OfflineAwareRepository(remote, session(), vault)
        val first = repository.demo(ExperienceMode.PRO)
        assertTrue(first.first.deviceDemo)
        assertEquals(first.second.id, vault.active()?.owner)
        assertEquals("248500.00", repository.overview().openValue.amount)
        val serverDemo = Credentials(UUID.randomUUID(), true, "existing-server-demo")
        vault.server = serverDemo
        val reopened = OfflineAwareRepository(remote, session(), vault)
        assertEquals(first, reopened.restore())
        reopened.signOut()
        assertEquals(serverDemo, vault.demo())
        assertNull(vault.active())
        assertEquals(first, reopened.deviceDemo(ExperienceMode.BEGINNER))
    }

    @Test
    fun skipWithNoSelectionsOpensDevicePortfolioAndKeepsItThroughRetake() = checkDeviceOnboarding(skip = true)

    @Test
    fun explicitDeviceEntryOpensDevicePortfolioAndKeepsItThroughRetake() = checkDeviceOnboarding(skip = false)

    private fun checkDeviceOnboarding(skip: Boolean) = runTest {
        val vault = DemoVault()
        val settings = TestFeatureStorage()
        val remote = object : FeatureRepository by unsupportedRepository() {
            override suspend fun restore(): Pair<Credentials, Profile>? = null
            override suspend fun capabilities(): Capabilities = throw java.io.IOException()
        }
        fun start() = FeatureViewModel(OfflineAwareRepository(remote, session(), vault), settings, vault,
            CoroutineScope(Dispatchers.Unconfined))
        val app = start()
        assertTrue(app.state.value.needsSetup)
        if (skip) app.skipSetup(SetupDraft()) else {
            app.saveSetupDraft(SetupDraft(stage = SetupStage.ACCESS))
            app.deviceDemo()
        }
        assertNull(app.state.value.error)
        assertTrue(vault.active()!!.deviceDemo)
        assertFalse(app.state.value.needsSetup)
        val owner = checkNotNull(app.state.value.profile)
        assertEquals(ExperienceMode.BEGINNER, owner.mode)
        app.portfolio()
        assertEquals("248500.00", app.state.value.portfolio.value!!.overview.openValue.amount)
        assertEquals(5, app.state.value.portfolio.value!!.positions.size)

        val before = app.state.value.setupRetake()
        val preview = before.copy(mode = ExperienceMode.PRO, risk = RiskProfile.Level.BALANCED)
        // The wizard owns the preview locally. Closing it performs no repository operation.
        assertEquals(before, start().state.value.setupRetake())
        var saved = false
        app.saveSetupRetake(preview) { saved = true }
        assertTrue(saved)
        val restored = start()
        restored.risk()
        restored.portfolio()
        assertEquals(owner.id, restored.state.value.profile!!.id)
        assertEquals(preview, restored.state.value.setupRetake())
        assertEquals("248500.00", restored.state.value.portfolio.value!!.overview.openValue.amount)
        assertFalse(restored.state.value.needsSetup)
    }

    private fun unsupportedRepository(): FeatureRepository = java.lang.reflect.Proxy.newProxyInstance(
        FeatureRepository::class.java.classLoader, arrayOf(FeatureRepository::class.java),
    ) { _, method, _ -> error("Remote call " + method.name) } as FeatureRepository

    private class DemoVault : FeatureVault {
        var server: Credentials? = null
        private var device: Credentials? = null
        private var selected: Credentials? = null
        override suspend fun active() = selected
        override suspend fun demo() = server
        override suspend fun deviceDemo() = device
        override suspend fun activate(credentials: Credentials) {
            selected = credentials
            if (credentials.deviceDemo) device = credentials else server = credentials
        }
        override suspend fun signOut(credentials: Credentials) { selected = null }
        override suspend fun pendingMessage(owner: UUID): PendingMessage? = null
        override suspend fun saveMessage(owner: UUID, message: PendingMessage?) = Unit
        override suspend fun pendingTrade(owner: UUID): TransactionRequest? = null
        override suspend fun saveTrade(owner: UUID, request: TransactionRequest?) = Unit
    }

    private class JsonArchive : DeviceDemoStorage {
        private var disk: String? = null
        override suspend fun read() = disk?.let { Serializer.gson.fromJson(it, DeviceDemoData::class.java) }
        override suspend fun edit(transform: (DeviceDemoData?) -> DeviceDemoData): DeviceDemoData =
            transform(read()).also { disk = Serializer.gson.toJson(it) }
    }

    private class DemoClock(var now: Instant = Instant.parse("2026-11-30T20:59:59Z")) : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
    }
}
