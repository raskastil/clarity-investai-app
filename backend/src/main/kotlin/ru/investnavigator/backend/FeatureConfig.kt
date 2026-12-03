package ru.investnavigator.backend

import ru.investnavigator.backend.assistant.full.AssistantProviderConfig
import ru.investnavigator.backend.auth.full.SmtpAccountConfig
import ru.investnavigator.backend.auth.full.SmtpAccountMailer
import ru.investnavigator.backend.auth.full.SmtpSecurity
import ru.investnavigator.backend.market.full.MarketConfig

internal class FeatureConfig(env: (String) -> String? = System::getenv) {
    val syntheticMarket = when (env("MARKET_DATA_MODE") ?: "synthetic") {
        "synthetic" -> true
        "live" -> false
        else -> error("MARKET_DATA_MODE must be synthetic or live")
    }
    val market = MarketConfig(
        moexQuotesEnabled = env("MARKET_MOEX_QUOTES") == "true",
        moexHistoryEnabled = env("MARKET_MOEX_HISTORY") == "true",
        moexQuotesDelayed = env("MARKET_MOEX_DELAYED") != "false",
        krakenEnabled = env("MARKET_KRAKEN") == "true",
        bankOfRussiaEnabled = env("MARKET_CBR") == "true",
        krakenDepthEnabled = env("MARKET_KRAKEN_DEPTH") == "true",
    )
    val assistant = AssistantProviderConfig.fromEnvironment { name ->
        env(name)?.takeIf(String::isNotBlank)
    }.createProvider()
    val remoteModelOwners = env("ASSISTANT_REMOTE_OWNER_IDS").orEmpty().split(',')
        .map(String::trim).filter(String::isNotEmpty)
        .map { requireNotNull(parseUuid(it)) { "ASSISTANT_REMOTE_OWNER_IDS must contain UUIDs" } }
        .toSet()
    val mailer = env("INVEST_SMTP_HOST")?.let { host ->
        SmtpAccountMailer(
            SmtpAccountConfig(
                host = host,
                port = (env("INVEST_SMTP_PORT") ?: "587").toInt(),
                from = requireNotNull(env("INVEST_SMTP_FROM")) { "INVEST_SMTP_FROM is required with SMTP" },
                security = SmtpSecurity.valueOf(env("INVEST_SMTP_SECURITY") ?: "STARTTLS"),
                username = env("INVEST_SMTP_USER"),
                password = env("INVEST_SMTP_PASSWORD"),
            )
        )
    }
}
