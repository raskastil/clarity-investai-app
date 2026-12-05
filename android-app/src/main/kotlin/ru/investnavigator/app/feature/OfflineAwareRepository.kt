package ru.investnavigator.app.feature

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.OffsetDateTime
import java.util.UUID

private const val DEVICE_SESSION = "clarity-device-demo-v1"
internal val Credentials.deviceDemo get() = demo && access == DEVICE_SESSION

/** An account or an existing server demo keeps its original owner, including during an outage. */
internal class OfflineAwareRepository(
    private val remote: FeatureRepository, private val local: DeviceDemoSession, private val vault: FeatureVault,
) : FeatureRepository by remote {
    @Volatile private var deviceOwner: Credentials? = null
    private val session: PortfolioSession get() = if (deviceOwner == null) remote else local

    override suspend fun restore(): Pair<Credentials, Profile>? {
        val saved = vault.active()
        if (saved?.deviceDemo == true) {
            val profile = local.profile()
            if (profile.id != saved.owner) throw FeatureFailure(409)
            deviceOwner = saved
            return saved to profile
        }
        deviceOwner = null
        return remote.restore()
    }

    private suspend fun probe() = try {
        withTimeoutOrNull(1_500) { remote.capabilities() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        null
    } catch (failure: FeatureFailure) {
        if (failure.status in 500..599) null else throw failure
    }

    override suspend fun capabilities(): Capabilities = if (deviceOwner != null) {
        Capabilities(true, true, true)
    } else probe() ?: Capabilities(true, true, true)

    override suspend fun demo(mode: ExperienceMode): Pair<Credentials, Profile> {
        val saved = vault.demo()
        if (saved != null) return remote.demo(mode)
        if (vault.deviceDemo() == null && probe() != null) {
            // Once submitted, a server operation can succeed even if its response is lost.
            return remote.demo(mode)
        }
        return deviceDemo(mode)
    }

    override suspend fun deviceDemo(mode: ExperienceMode): Pair<Credentials, Profile> {
        val saved = vault.deviceDemo()
        val profile = local.open(mode)
        if (saved != null && profile.id != saved.owner) throw FeatureFailure(409)
        val credentials = Credentials(profile.id, true, DEVICE_SESSION)
        vault.activate(credentials)
        deviceOwner = credentials
        return credentials to profile
    }

    override suspend fun login(email: String, password: String) = remote.login(email, password).also { deviceOwner = null }

    override suspend fun signOut() {
        val saved = deviceOwner
        if (saved == null) remote.signOut() else {
            vault.signOut(saved)
            deviceOwner = null
        }
    }

    override suspend fun resetDemo() = session.resetDemo()
    override suspend fun updateProfile(preferences: ProfilePreferences) = session.updateProfile(preferences)
    override suspend fun onboard(mode: ExperienceMode, experience: InvestingExperience?, completedAt: OffsetDateTime?) =
        session.onboard(mode, experience, completedAt)
    override suspend fun risk() = session.risk()
    override suspend fun assess(answers: RiskAnswers) = session.assess(answers)
    override suspend fun markets() = session.markets()
    override suspend fun instruments() = session.instruments()
    override suspend fun instrument(id: String) = session.instrument(id)
    override suspend fun quote(id: String) = session.quote(id)
    override suspend fun candles(id: String, interval: CandleInterval) = session.candles(id, interval)
    override suspend fun marketDepth(id: String) = session.marketDepth(id)
    override suspend fun overview() = session.overview()
    override suspend fun positions() = session.positions()
    override suspend fun transactions() = session.transactions()
    override suspend fun trade(request: TransactionRequest) = session.trade(request)
    override suspend fun ranking() = session.ranking()
    override suspend fun rankingParticipation(alias: String?) = session.rankingParticipation(alias)
    override suspend fun conversations() = session.conversations()
    override suspend fun conversation(request: ConversationRequest) = session.conversation(request)
    override suspend fun messages(id: UUID) = session.messages(id)
    override suspend fun send(id: UUID, request: ChatRequest) = session.send(id, request)


}
