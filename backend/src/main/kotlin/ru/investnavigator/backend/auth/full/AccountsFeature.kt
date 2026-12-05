package ru.investnavigator.backend.auth.full

import com.google.gson.JsonObject
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.investnavigator.api.models.Capabilities
import ru.investnavigator.api.models.DemoSession
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.backend.portfolio.full.PortfolioMarket
import ru.investnavigator.backend.portfolio.full.PortfolioStore
import ru.investnavigator.backend.profile.full.ProfileIdentity
import ru.investnavigator.backend.profile.full.ProfileStore
import java.sql.Connection
import java.time.Clock
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class AccountsFeature(
    private val dataSource: DataSource,
    private val market: PortfolioMarket,
    private val mailer: AccountMailer? = null,
    clock: Clock = Clock.systemUTC(),
    private val educationalMarketMode: Boolean = true,
    resetAssistantHistory: (Connection, UUID) -> Unit = { _, _ -> },
) : AutoCloseable {
    internal val accounts = AccountStore(dataSource, clock, educationalMarketMode)
    internal val profiles = ProfileStore(dataSource, clock, market.supportedBases)
    internal val portfolio = PortfolioStore(dataSource, market, clock, resetAssistantHistory)

    internal val rankings = ru.investnavigator.backend.portfolio.full.RankingStore(dataSource, clock, portfolio::readEntry)

    private val mailQueue = ThreadPoolExecutor(
        1, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(64),
        { task -> Thread(task, "account-smtp").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    suspend fun requireOwner(call: ApplicationCall): CurrentOwner {
        val header = call.request.headers[HttpHeaders.Authorization] ?: unauthorized()
        val token = header.substringAfter(' ', "")
        if (!header.substringBefore(' ').equals("Bearer", ignoreCase = true) ||
            token.length !in 20..128 || token.any { it.code !in 33..126 }
        ) unauthorized()
        return withContext(Dispatchers.IO) { accounts.resolve(token) ?: unauthorized() }
    }

    internal fun capabilities() = Capabilities(
        demo = true,
        accounts = mailer != null,
        portfolioWrites = true,
        dataSource = market.source(educationalMarketMode).kind,
    )

    internal fun demo(mode: ExperienceMode): JsonObject = dataSource.transaction { db ->
        val token = AccountSecrets.newToken()
        val id = accounts.demo(db, mode, token)
        portfolio.seed(db, id)
        val profile = profiles.read(db, id)
        accountJson.toJsonTree(DemoSession(token, profile.profile)).asJsonObject.apply {
            add("profile", profile.wire())
        }
    }

    internal fun register(email: String, password: String, identity: ProfileIdentity) {
        requireMail()
        if (accounts.register(email, password, identity)) deliver(email, AccountEmailPurpose.VERIFY)
    }

    internal fun deliver(email: String, purpose: AccountEmailPurpose) {
        val transport = requireMail()
        mailQueue.execute {
            // Every email request has the same accepted response. A resend issues a fresh code
            // after a failed delivery, without storing the original code or the message body.
            runCatching {
                accounts.issueEmailSecret(email, purpose)?.let { transport.send(email, purpose, it) }
            }
        }
    }

    private fun requireMail(): AccountMailer = mailer ?: unavailable("Почтовый сервис недоступен.")

    override fun close() {
        mailQueue.shutdown()
    }
}
