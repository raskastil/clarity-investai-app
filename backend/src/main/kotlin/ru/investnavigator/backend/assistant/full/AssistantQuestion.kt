package ru.investnavigator.backend.assistant.full

import java.time.LocalDate
import java.util.Locale

internal enum class AssistantIntent { INSTRUMENT, PORTFOLIO, DEFINITION, RISK_GUIDANCE, CLARIFY, GENERAL }
internal data class AssistantQuestion(
    val intent: AssistantIntent,
    val instrumentId: String? = null,
    val definition: String? = null,
    val questions: List<String> = emptyList(),
    val warning: String? = null,
    val marketFocus: AssistantMarketFocus? = null,
)

internal data class AssistantMarketFocus(
    val range: AssistantChartRange?,
    val sessionDate: LocalDate?,
) {
    val candleLimit: Int
        get() = if (sessionDate != null) MAX_ASSISTANT_CANDLES else
            maxOf(ASSISTANT_CANDLE_LIMIT, (range?.days ?: 0).toInt() + 1)
}

private val inTextInstrument = Regex(
    "(?<![a-z0-9:])[a-z0-9]{1,20}:[a-z0-9]{1,20}:[a-z0-9]{1,20}(?![a-z0-9:])", RegexOption.IGNORE_CASE,
)
private val bareSymbol = Regex("(?<![A-Z0-9])[A-Z][A-Z0-9]{1,14}(?![A-Z0-9])", RegexOption.IGNORE_CASE)
private val commonAcronyms = setOf("DEMO", "ETF", "FX", "RUB", "USD", "EUR", "BUY", "SELL", "API", "MOEX")
private val marketWords = Regex("цен[аыуе]|котиров|тикер|свеч|акци[яи]|инструмент|курс|сбер")
private val portfolioWords = Regex("портфел|концентрац|аллокац|риск.профил|распределен.*актив|дол[яюие].*актив|стоимость.*позиц")
private val definitionWords = Regex("что такое|что значит|что означа|определени|чем отличается|объясни термин")
private val tradeWords = Regex("гарант|без риска|без потерь|что купить|что продать|стоит ли (купить|продать)|(?<![а-я])(купи|продай)(?![а-я])")
private val sessionWords = Regex("сегодня|сесси|за день|дневное движени|дневн[а-я]+ изменени")
private val sberAlias = Regex("(?<![а-я])сбер(?:банк)?(?:а|у|ом|е)?(?![а-я])")

internal fun AssistantMessageRequest.initialContext(): AssistantContext =
    context ?: instrumentId?.let { AssistantContext(AssistantContextKind.INSTRUMENT, it) }
    ?: text.qualifiedIds().singleOrNull()?.let { AssistantContext(AssistantContextKind.INSTRUMENT, it) }
    ?: AssistantContext(AssistantContextKind.PORTFOLIO)

internal fun AssistantMessageRequest.question(conversationContext: AssistantContext): AssistantQuestion {
    val normalized = text.lowercase(Locale.ROOT).replace('ё', 'е')
    val tradeWarning = if (tradeWords.containsMatchIn(normalized)) {
        "Будущая доходность не гарантирована, возможны убытки."
    } else null
    if (definitionWords.containsMatchIn(normalized)) {
        definition(normalized)?.let { return AssistantQuestion(AssistantIntent.DEFINITION, definition = it, warning = tradeWarning) }
    }
    if (tradeWarning != null) return AssistantQuestion(
        AssistantIntent.RISK_GUIDANCE,
        questions = listOf("Объяснить, какие риски связаны с изменением цены?"),
        warning = tradeWarning,
    )

    val explicitId = context?.instrumentId ?: instrumentId
    val inText = text.qualifiedIds()
    val describedId = inText.singleOrNull()
    if (inText.size > 1 || (explicitId != null && describedId != null && explicitId != describedId) ||
        (context?.kind == AssistantContextKind.PORTFOLIO && describedId != null)
    ) {
        return clarify("Какой из инструментов разобрать? Укажите один идентификатор площадки, режима и тикера.", tradeWarning)
    }
    val inheritedId = if (context == null) conversationContext.instrumentId else null
    val id = explicitId ?: describedId ?: inheritedId
    if (explicitId == null && describedId == null &&
        (context?.kind == AssistantContextKind.PORTFOLIO || portfolioWords.containsMatchIn(normalized))
    ) {
        return AssistantQuestion(AssistantIntent.PORTFOLIO, warning = tradeWarning)
    }
    val bare = bareSymbol.findAll(inTextInstrument.replace(text, " "))
        .map { it.value.uppercase(Locale.ROOT) }.filterNot(commonAcronyms::contains).toMutableSet()
    if (sberAlias.containsMatchIn(normalized) && bare.none { it == "SBER" || it == "SBERP" } &&
        inText.none { it.substringAfterLast(':') in setOf("SBER", "SBERP") }
    ) {
        bare.add(if ("привилегирован" in normalized) "SBERP" else "SBER")
    }
    if (bare.any { it !in id.orEmpty().split(':').drop(1) }) {
        return clarify("Какой инструмент вы имеете в виду? Укажите площадку, режим торгов и тикер.", tradeWarning)
    }
    if (id != null) {
        val focus = if (chartRange != null || sessionDate != null || sessionWords.containsMatchIn(normalized)) {
            AssistantMarketFocus(chartRange, sessionDate)
        } else null
        return AssistantQuestion(AssistantIntent.INSTRUMENT, id, marketFocus = focus)
    }
    if (marketWords.containsMatchIn(normalized)) {
        return clarify("Для какой площадки, режима торгов и тикера нужен разбор?", tradeWarning)
    }
    return AssistantQuestion(
        AssistantIntent.GENERAL,
        questions = listOf("Разобрать котировку, распределение портфеля или значение термина?"),
        warning = tradeWarning,
    )
}

private fun String.qualifiedIds() = inTextInstrument.findAll(this).map { it.value.uppercase(Locale.ROOT) }.distinct().toList()

private fun clarify(question: String, warning: String?) =
    AssistantQuestion(AssistantIntent.CLARIFY, questions = listOf(question), warning = warning)

private fun definition(text: String): String? = when {
    "концентрац" in text -> "Концентрация показывает, насколько стоимость портфеля зависит от отдельных позиций или групп активов."
    "диверсификац" in text -> "Диверсификация — распределение вложений между активами с разными источниками риска. Она может уменьшить зависимость от одного актива, но убытки всё равно возможны."
    "аллокац" in text || "распределен" in text -> "Распределение портфеля показывает, какую долю стоимости занимают классы активов."
    "свеч" in text -> "Свеча объединяет цену открытия, максимум, минимум и цену закрытия за выбранный интервал. У завершённой свечи этот интервал уже закончился."
    "цен" in text && "закрыти" in text -> "Цена закрытия — последняя цена, которую источник зафиксировал за выбранный торговый интервал."
    "сесси" in text -> "Торговая сессия — период, в течение которого биржа проводит торги по своим правилам."
    "волатильност" in text -> "Волатильность описывает изменчивость цены за выбранный период. Она сама по себе не определяет направление движения цены."
    "котиров" in text -> "Котировка показывает известную источнику цену инструмента на определённый момент. У цены есть валюта и время наблюдения."
    "доходност" in text -> "Доходность показывает изменение стоимости относительно исходной суммы за указанный период. Будущая доходность не гарантирована."
    "нереализован" in text -> "Нереализованный результат — разница между текущей оценкой открытой позиции и её себестоимостью. Он меняется вместе с оценкой позиции."
    "риск" in text -> "Риск-профиль описывает отношение к возможным потерям и способность их переносить."
    "дивиденд" in text -> "Дивиденд — выплата владельцам акций по решению компании. Её размер и факт выплаты могут измениться."
    "etf" in text || "фонд" in text -> "Биржевой фонд — набор активов, доли которого обращаются на бирже. Цена доли может меняться вместе со стоимостью активов фонда."
    else -> null
}
