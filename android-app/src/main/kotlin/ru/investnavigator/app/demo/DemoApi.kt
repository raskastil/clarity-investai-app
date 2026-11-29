package ru.investnavigator.app.demo

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Response
import ru.investnavigator.api.apis.AssistantApi
import ru.investnavigator.api.apis.DemoApi as GeneratedDemoApi
import ru.investnavigator.api.apis.MarketApi
import ru.investnavigator.api.apis.PortfolioApi
import ru.investnavigator.api.infrastructure.ApiClient
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.CandleSeries
import ru.investnavigator.api.models.ChatRequest
import ru.investnavigator.api.models.DemoSessionRequest
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.Overview
import ru.investnavigator.api.models.Position
import ru.investnavigator.api.models.Quote
import ru.investnavigator.app.BuildConfig
import java.net.Proxy
import java.util.UUID

internal const val sberId = "MOEX:TQBR:SBER"

internal data class PortfolioData(val overview: Overview, val positions: List<Position>)
internal data class InstrumentData(val instrument: Instrument, val quote: Quote, val candles: CandleSeries?)

internal class DemoApi(token: String? = null) {
    private val transport = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
    private val client = if (token == null) ApiClient(BuildConfig.DEMO_API_URL, transport)
        else ApiClient(BuildConfig.DEMO_API_URL, transport, authName = "DemoBearer", bearerToken = token)

    suspend fun open(mode: ExperienceMode) =
        client.createService(GeneratedDemoApi::class.java).createDemoSession(DemoSessionRequest(mode)).value()

    suspend fun portfolio(): PortfolioData = coroutineScope {
        val api = client.createService(PortfolioApi::class.java)
        val overview = async { api.getPortfolioOverview().value() }
        val positions = async { api.listPortfolioPositions().value() }
        PortfolioData(overview.await(), positions.await())
    }

    suspend fun instrument(id: String): InstrumentData = coroutineScope {
        val api = client.createService(MarketApi::class.java)
        val instrument = async { api.getInstrument(id).value() }
        val quote = async { api.getInstrumentQuote(id).value() }
        val candles = if (id == sberId) async { api.getInstrumentCandles(id, CandleInterval._1D).value() } else null
        InstrumentData(instrument.await(), quote.await(), candles?.await())
    }

    suspend fun messages(conversation: UUID) =
        client.createService(AssistantApi::class.java).listChatMessages(conversation).value()

    suspend fun ask(conversation: UUID, request: ChatRequest) =
        client.createService(AssistantApi::class.java).postChatMessage(conversation, request).value()
}

private fun <T> Response<T>.value(): T {
    if (!isSuccessful) throw HttpException(this)
    return checkNotNull(body()) { "Expected a response body" }
}
