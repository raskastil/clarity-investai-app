package ru.investnavigator.backend.market.full

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.w3c.dom.Element
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import ru.investnavigator.api.models.FxEvidence
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

internal class BankOfRussiaFx(private val http: MarketHttp, private val clock: Clock) {
    private val documents = ProviderCache<LocalDate, Rates>(clock, Duration.ofHours(2), Duration.ofDays(7), capacity = 64)

    fun rate(from: String, to: String, date: LocalDate): FxEvidence? {
        if (date.year < 1992 || date > LocalDate.now(clock.withZone(MOSCOW))) return null
        val result = documents.get(date) { load(date) }
        val rates = result.observation?.value ?: return null
        val fromRub = rates.rubPerUnit[from] ?: return null
        val toRub = rates.rubPerUnit[to] ?: return null
        val status = if (rates.effectiveDate == date) MarketStatus.FRESH else MarketStatus.DELAYED
        return FxEvidence(from, to, fxRate(fromRub, toRub), Feed.CBR.source(result, clock.instant(), status))
    }

    private fun load(date: LocalDate): Observation<Rates>? {
        for (offset in 0..MAX_MISSING_DATE_PROBES) {
            val requested = date.minusDays(offset.toLong())
            val rates = try {
                readRates(http.get(URL.newBuilder().addQueryParameter("date_req", requested.format(REQUEST_DATE)).build()))
            } catch (error: MarketHttpStatus) {
                if (error.status != 404) throw error
                null
            } ?: continue

            if (rates.effectiveDate > requested) throw InvalidMarketData()
            if (rates.effectiveDate < date.minusDays(MAX_CARRY_DAYS)) return null
            val effectiveAt = rates.effectiveDate.atStartOfDay(MOSCOW).toInstant()
            return Observation(rates, effectiveAt, clock.instant())
        }
        return null
    }

    private companion object {
        val URL = "https://www.cbr.ru/scripts/XML_daily.asp".toHttpUrl()
        val REQUEST_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
        const val MAX_MISSING_DATE_PROBES = 3
        const val MAX_CARRY_DAYS = 14L
    }
}

private data class Rates(val effectiveDate: LocalDate, val rubPerUnit: Map<String, BigDecimal>)

private val effectiveDateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)

private fun readRates(bytes: ByteArray): Rates? {
    val factory = DocumentBuilderFactory.newDefaultInstance().apply {
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        isXIncludeAware = false
        isExpandEntityReferences = false
    }
    val root = try {
        factory.newDocumentBuilder().apply { setErrorHandler(DefaultHandler()) }
            .parse(bytes.inputStream()).documentElement
    } catch (_: SAXException) {
        throw InvalidMarketData()
    } catch (_: IOException) {
        throw InvalidMarketData()
    }
    if (root.tagName != "ValCurs") throw InvalidMarketData()
    val effective = try {
        LocalDate.parse(root.getAttribute("Date"), effectiveDateFormat)
    } catch (_: DateTimeParseException) {
        throw InvalidMarketData()
    }

    val rates = mutableMapOf("RUB" to BigDecimal.ONE)
    val currencies = root.getElementsByTagName("Valute")
    if (currencies.length == 0) return null
    for (i in 0 until currencies.length) {
        val row = currencies.item(i) as? Element ?: throw InvalidMarketData()
        if (row.parentNode != root) throw InvalidMarketData()
        val currency = row.field("CharCode")
        val nominal = row.field("Nominal").toIntOrNull()?.takeIf { it > 0 }
        val value = row.field("Value").trim().replace(',', '.')
            .takeIf { it.length <= 24 && it.matches(Regex("[0-9]+(\\.[0-9]+)?")) }
            ?.toBigDecimalOrNull()?.positive()
        if (!CURRENCY_CODE.matches(currency) || nominal == null || value == null) throw InvalidMarketData()
        if (rates.put(currency, value.divide(BigDecimal.valueOf(nominal.toLong()), MathContext.DECIMAL128)) != null) {
            throw InvalidMarketData()
        }
    }
    return Rates(effective, rates)
}

private fun Element.field(name: String): String {
    val fields = getElementsByTagName(name)
    val field = fields.item(0)
    if (fields.length != 1 || field.parentNode != this) throw InvalidMarketData()
    return field.textContent.trim()
}
