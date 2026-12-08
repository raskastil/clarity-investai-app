package ru.investnavigator.app.feature

import com.google.gson.Gson
import java.io.IOException
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import retrofit2.Response
import ru.investnavigator.api.apis.AssistantApi
import ru.investnavigator.api.apis.AuthApi
import ru.investnavigator.api.apis.DemoApi
import ru.investnavigator.api.apis.MarketApi
import ru.investnavigator.api.apis.PortfolioApi
import ru.investnavigator.api.apis.ProfilesApi
import ru.investnavigator.api.infrastructure.ApiClient
import ru.investnavigator.api.models.DemoSessionRequest
import ru.investnavigator.api.models.EmailRequest
import ru.investnavigator.api.models.InvestorExperience as ApiInvestorExperience
import ru.investnavigator.api.models.LoginRequest
import ru.investnavigator.api.models.OrderBookAvailability
import ru.investnavigator.api.models.RefreshRequest
import ru.investnavigator.api.models.RegisterRequest
import ru.investnavigator.api.models.ResetPasswordRequest
import ru.investnavigator.api.models.VerifyEmailRequest
import ru.investnavigator.api.models.Onboarding as ApiOnboarding

internal data class Credentials(val owner: UUID, val demo: Boolean, val access: String, val refresh: String? = null)

internal class FeatureFailure(val status: Int, val code: String? = null) : RuntimeException()

internal interface FeatureRepository : PortfolioSession {
    suspend fun capabilities(): Capabilities
    suspend fun restore(): Pair<Credentials, Profile>?
    suspend fun demo(mode: ExperienceMode = ExperienceMode.BEGINNER): Pair<Credentials, Profile>
    suspend fun deviceDemo(mode: ExperienceMode): Pair<Credentials, Profile> = demo(mode)
    suspend fun login(email: String, password: String): Pair<Credentials, Profile>
    suspend fun register(email: String, password: String, details: RegistrationDetails)
    suspend fun verify(code: String)
    suspend fun resend(email: String)
    suspend fun forgot(email: String)
    suspend fun resetPassword(code: String, password: String)
    suspend fun signOut()
}

internal interface PortfolioSession {
    suspend fun ranking(): MonthlyRanking
    suspend fun rankingParticipation(alias: String?): MonthlyRanking
    suspend fun resetDemo()
    suspend fun updateProfile(preferences: ProfilePreferences): Profile
    suspend fun onboard(
        mode: ExperienceMode,
        experience: InvestingExperience? = null,
        completedAt: OffsetDateTime? = null,
    ): Onboarding
    suspend fun risk(): RiskProfile
    suspend fun assess(answers: RiskAnswers): RiskProfile
    suspend fun markets(): List<Market>
    suspend fun instruments(): List<Instrument>
    suspend fun instrument(id: String): Instrument
    suspend fun quote(id: String): Quote
    suspend fun candles(id: String, interval: CandleInterval): CandleSeries
    suspend fun marketDepth(id: String): MarketDepth
    suspend fun overview(): Overview
    suspend fun positions(): List<Position>
    suspend fun transactions(): List<Transaction>
    suspend fun trade(request: TransactionRequest): Transaction
    suspend fun conversations(): List<Conversation>
    suspend fun conversation(request: ConversationRequest): Conversation
    suspend fun messages(id: UUID): List<ChatMessage>
    suspend fun send(id: UUID, request: ChatRequest): ChatTurn
}

internal class RetrofitFeatureRepository(
    private val baseUrl: String,
    private val vault: FeatureVault,
) : FeatureRepository {
    private val client = OkHttpClient.Builder().followRedirects(false).build()
    private val anonymous = api(null)
    private val gson = Gson()
    private val sessionLock = Mutex()
    @Volatile private var active: Credentials? = null

    private fun api(token: String?): ApiClient {
        val builder = client.newBuilder()
        if (token != null) builder.addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $token").build())
        }
        return ApiClient(baseUrl, builder)
    }

    private fun Response<*>.check(invalidCode: Boolean = false) {
        if (isSuccessful) return
        val error = errorBody()?.use { body ->
            runCatching { gson.fromJson(body.charStream(), ru.investnavigator.api.models.Error::class.java) }
                .getOrNull()
        }
        throw FeatureFailure(code(), if (invalidCode && code() == 400) "invalid_code" else error?.code)
    }

    private fun <T> Response<T>.value(): T {
        check()
        return body() ?: throw FeatureFailure(502)
    }

    private suspend fun <T> authorized(call: suspend (ApiClient) -> Response<T>): T {
        val before = active ?: throw FeatureFailure(401)
        val response = call(api(before.access))
        if (response.code() != 401) return response.value()
        response.errorBody()?.close()
        val current = refresh(before)
        return call(api(current.access)).value()
    }

    private suspend fun refresh(before: Credentials): Credentials = sessionLock.withLock {
        val current = active?.takeIf { it.owner == before.owner } ?: throw FeatureFailure(401)
        if (current.access != before.access) return@withLock current
        val refresh = current.refresh ?: throw FeatureFailure(401)
        val result = anonymous.createService(AuthApi::class.java).refreshAuth(RefreshRequest(refresh)).value()
        current.copy(access = result.accessToken, refresh = result.refreshToken).also {
            vault.activate(it)
            active = it
        }
    }

    override suspend fun capabilities() =
        anonymous.createService(ProfilesApi::class.java).getCapabilities().value().toPresentation()

    override suspend fun restore(): Pair<Credentials, Profile>? {
        val saved = vault.active() ?: return null
        active = saved
        return try {
            val profile = authorized { it.createService(ProfilesApi::class.java).getMe() }
            val current = active ?: return null
            if (profile.id != current.owner || profile.demo != current.demo) throw FeatureFailure(401)
            current to profile.toPresentation()
        } catch (error: FeatureFailure) {
            if (error.status !in listOf(400, 401, 403)) throw error
            vault.signOut(saved)
            active = null
            null
        }
    }

    override suspend fun demo(mode: ExperienceMode): Pair<Credentials, Profile> = sessionLock.withLock {
        val saved = vault.demo()
        if (saved != null) {
            val response = api(saved.access).createService(ProfilesApi::class.java).getMe()
            if (response.code() != 401) {
                val profile = response.value()
                if (profile.id != saved.owner || !profile.demo) throw FeatureFailure(401)
                vault.activate(saved)
                active = saved
                return@withLock saved to profile.toPresentation()
            }
            response.errorBody()?.close()
        }
        val result = anonymous.createService(DemoApi::class.java)
            .createDemoSession(DemoSessionRequest(mode.toApi())).value()
        val credentials = Credentials(result.profile.id, true, result.accessToken)
        vault.activate(credentials)
        active = credentials
        credentials to result.profile.toPresentation()
    }

    override suspend fun login(email: String, password: String): Pair<Credentials, Profile> = sessionLock.withLock {
        val tokens = anonymous.createService(AuthApi::class.java).login(LoginRequest(email, password)).value()
        val profile = api(tokens.accessToken).createService(ProfilesApi::class.java).getMe().value()
        val credentials = Credentials(profile.id, false, tokens.accessToken, tokens.refreshToken)
        vault.activate(credentials)
        active = credentials
        credentials to profile.toPresentation()
    }

    override suspend fun register(email: String, password: String, details: RegistrationDetails) =
        anonymous.createService(AuthApi::class.java).register(RegisterRequest(
            email = email, password = password, firstName = details.firstName,
            lastName = details.lastName, ageBand = details.ageBand,
        )).check()

    override suspend fun verify(code: String) =
        anonymous.createService(AuthApi::class.java).verifyEmail(VerifyEmailRequest(code)).check(invalidCode = true)

    override suspend fun resend(email: String) =
        anonymous.createService(AuthApi::class.java).resendVerification(EmailRequest(email)).check()

    override suspend fun forgot(email: String) =
        anonymous.createService(AuthApi::class.java).forgotPassword(EmailRequest(email)).check()

    override suspend fun resetPassword(code: String, password: String) =
        anonymous.createService(AuthApi::class.java).resetPassword(ResetPasswordRequest(code, password)).check(invalidCode = true)

    override suspend fun signOut() = sessionLock.withLock {
        val current = active ?: return@withLock
        current.refresh?.let {
            try {
                val response = api(current.access).createService(AuthApi::class.java).logout(RefreshRequest(it))
                if (response.code() == 401) response.errorBody()?.close() else response.check()
            } catch (_: IOException) {
                // Clear the device credentials even when server revocation cannot be reached.
            }
        }
        vault.signOut(current)
        active = null
    }

    override suspend fun resetDemo() {
        val current = active?.takeIf { it.demo } ?: throw FeatureFailure(403)
        api(current.access).createService(DemoApi::class.java).resetDemoSession().check()
    }

    override suspend fun updateProfile(preferences: ProfilePreferences) =
        authorized { it.createService(ProfilesApi::class.java).patchMe(preferences.toApi()) }.toPresentation()
    override suspend fun onboard(mode: ExperienceMode, experience: InvestingExperience?, completedAt: OffsetDateTime?) =
        authorized { it.createService(ProfilesApi::class.java).putOnboarding(ApiOnboarding(
            mode = mode.toApi(), completedAt = completedAt,
            experience = experience?.let { ApiInvestorExperience.valueOf(it.name) },
        )) }.toPresentation()
    override suspend fun risk() =
        authorized { it.createService(ProfilesApi::class.java).getRiskProfile() }.toPresentation()
    override suspend fun assess(answers: RiskAnswers) =
        authorized { it.createService(ProfilesApi::class.java).putRiskProfile(answers.toApi()) }.toPresentation()

    override suspend fun markets() =
        authorized { it.createService(MarketApi::class.java).listMarkets() }.map { it.toPresentation() }
    override suspend fun instruments() =
        authorized { it.createService(MarketApi::class.java).listInstruments() }.map { it.toPresentation() }
    override suspend fun instrument(id: String) =
        authorized { it.createService(MarketApi::class.java).getInstrument(id) }.toPresentation()
    override suspend fun quote(id: String) =
        authorized { it.createService(MarketApi::class.java).getInstrumentQuote(id) }.toPresentation()
    override suspend fun candles(id: String, interval: CandleInterval) =
        authorized { it.createService(MarketApi::class.java).getInstrumentCandles(id, interval.toApi()) }.toPresentation()
    override suspend fun marketDepth(id: String): MarketDepth {
        val result = authorized { it.createService(MarketApi::class.java).getInstrumentOrderBook(id, 20) }
        if (result.instrumentId != id) throw FeatureFailure(502)
        val snapshot = result.snapshot?.takeIf { result.availability == OrderBookAvailability.AVAILABLE }?.let {
            DepthSnapshot(it.symbol, it.baseAsset, it.quoteAsset, DepthSource.valueOf(it.source.name), it.observedAt,
                FreshnessStatus.valueOf(it.freshness.name), it.bids.map { level -> DepthLevel(level.price, level.quantity) },
                it.asks.map { level -> DepthLevel(level.price, level.quantity) }, it.spread)
        }
        return MarketDepth(snapshot, result.unavailableReason?.let { DepthUnavailableReason.valueOf(it.name) })
    }

    override suspend fun ranking() =
        authorized { it.createService(ProfilesApi::class.java).getMonthlyRanking() }.toPresentation()

    override suspend fun rankingParticipation(alias: String?) =
        authorized { it.createService(ProfilesApi::class.java).setRankingParticipation(
            ru.investnavigator.api.models.RankingParticipation(alias),
        ) }.toPresentation()

    override suspend fun overview() =
        authorized { it.createService(PortfolioApi::class.java).getPortfolioOverview() }.toPresentation()
    override suspend fun positions() =
        authorized { it.createService(PortfolioApi::class.java).listPortfolioPositions() }.map { it.toPresentation() }
    override suspend fun transactions() =
        authorized { it.createService(PortfolioApi::class.java).listPortfolioTransactions() }.map { it.toPresentation() }
    override suspend fun trade(request: TransactionRequest) =
        authorized { it.createService(PortfolioApi::class.java).createPortfolioTransaction(request.toApi()) }.toPresentation()

    override suspend fun conversations() =
        authorized { it.createService(AssistantApi::class.java).listConversations() }.map { it.toPresentation() }
    override suspend fun conversation(request: ConversationRequest) =
        authorized { it.createService(AssistantApi::class.java).createConversation(request.toApi()) }.toPresentation()
    override suspend fun messages(id: UUID) =
        authorized { it.createService(AssistantApi::class.java).listChatMessages(id) }.map { it.toPresentation() }
    override suspend fun send(id: UUID, request: ChatRequest) =
        authorized { it.createService(AssistantApi::class.java).postChatMessage(id, request.toApi()) }.toPresentation()
}
