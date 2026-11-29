package ru.investnavigator.app.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ru.investnavigator.api.models.Candle
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.ChatMessage
import ru.investnavigator.api.models.DataSource
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Money
import ru.investnavigator.app.chart.CandleChart
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(title: String, back: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(title, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (back != null) TextButton(onClick = back) { Text("Назад") }
                }
            )
        }
    ) { inset ->
        Column(
            modifier = Modifier.fillMaxSize().padding(inset).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content
        )
    }
}

@Composable
internal fun WelcomeScreen(opening: Boolean, error: String?, selectMode: (ExperienceMode) -> Unit) {
    Page("ИнвестНавигатор") {
        SectionTitle("Учебный портфель")
        Text("Изучайте инвестиции на синтетических котировках. Выберите режим, чтобы открыть демо.")
        Card(onClick = { selectMode(ExperienceMode.BEGINNER) }, enabled = !opening, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionTitle("Новичок")
                Text("Линейный график и объяснения простыми словами.")
            }
        }
        Card(onClick = { selectMode(ExperienceMode.PRO) }, enabled = !opening, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionTitle("Профи")
                Text("Дневные свечи и формула изменения цены.")
            }
        }
        if (opening) Loading()
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun PortfolioScreen(
    mode: ExperienceMode?,
    data: Load<PortfolioData>,
    retry: () -> Unit,
    restart: () -> Unit,
    openInstrument: (String) -> Unit
) {
    Page("Портфель") {
        when (data) {
            Load.Pending -> Loading()
            is Load.Failed -> {
                Failure(data.message, retry)
                TextButton(onClick = restart) { Text("Начать новую учебную сессию") }
            }
            is Load.Ready -> {
                val overview = data.value.overview
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (mode == ExperienceMode.PRO) "Учебный портфель · Профи" else "Учебный портфель · Новичок")
                        Text(overview.openValue.formatted(), style = MaterialTheme.typography.displaySmall)
                        Text("Открытый результат ${overview.unrealizedGain.formatted(signed = true)} " +
                            "(${overview.unrealizedPercent.formatted(signed = true)} %)", color = MaterialTheme.colorScheme.primary)
                        Text("Вложено ${overview.costBasis.formatted()}")
                        DataStamp(overview.source)
                    }
                }
                SectionTitle("Распределение")
                for (entry in overview.allocation) {
                    val name = when (entry.kind) {
                        InstrumentKind.STOCK -> "Акции"
                        InstrumentKind.FUND -> "Фонды"
                        InstrumentKind.CRYPTO -> "Криптовалюты"
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(name)
                        Text("${entry.percent.formatted()} %")
                    }
                }
                SectionTitle("Позиции")
                for (position in data.value.positions) {
                    Card(onClick = { openInstrument(position.instrument.id) }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(position.instrument.symbol, style = MaterialTheme.typography.titleMedium)
                                Text(position.instrument.name)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(position.value.formatted())
                                Text("Количество ${position.quantity.formatted()}")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InstrumentScreen(
    data: Load<InstrumentData>,
    mode: ExperienceMode?,
    onBack: () -> Unit,
    retry: () -> Unit,
    ask: () -> Unit
) {
    val item = (data as? Load.Ready)?.value
    Page(item?.instrument?.symbol ?: "Инструмент", onBack) {
        when (data) {
            Load.Pending -> Loading()
            is Load.Failed -> Failure(data.message, retry)
            is Load.Ready -> {
                val (instrument, quote, candles) = data.value
                SectionTitle(instrument.name)
                Text(instrument.id, style = MaterialTheme.typography.labelLarge)
                Text(quote.price?.formatted() ?: "Цена недоступна", style = MaterialTheme.typography.displaySmall)
                val period = when (quote.changePeriod) {
                    ChangePeriod.PREVIOUS_CLOSE -> " к предыдущему закрытию"
                    ChangePeriod.ROLLING_24H -> " за 24 часа"
                    null -> ""
                }
                quote.changePercent?.let {
                    Text("${it.formatted(signed = true, minimumDigits = 2)} %$period", color = MaterialTheme.colorScheme.primary)
                }
                DataStamp(quote.source)
                if (candles != null) {
                    val pro = mode == ExperienceMode.PRO
                    SectionTitle(if (pro) "Дневные свечи" else "Цена закрытия")
                    CandleChart(candles.candles, Modifier.fillMaxWidth().height(245.dp), useCandles = pro)
                    CandleDetails(candles.candles, pro)
                    Button(onClick = ask, modifier = Modifier.fillMaxWidth()) { Text("Спросить о SBER") }
                }
            }
        }
    }
}

@Composable
private fun CandleDetails(candles: List<Candle>, pro: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Скрыть данные графика" else "Данные графика")
    }
    if (expanded) {
        for (candle in candles.asReversed()) {
            val date = candle.sessionDate?.format(dayFormatter) ?: candle.timestamp.format(dayFormatter)
            Text(
                if (pro) "$date · Открытие ${candle.open.formatted()}, максимум ${candle.high.formatted()}, " +
                    "минимум ${candle.low.formatted()}, закрытие ${candle.close.formatted()} ₽"
                else "$date · Закрытие ${candle.close.formatted()} ₽",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
internal fun AssistantScreen(
    state: DemoState,
    back: () -> Unit,
    retry: () -> Unit,
    edit: (String) -> Unit,
    send: () -> Unit
) {
    Page("Ассистент", back) {
        SectionTitle("Разбор SBER")
        when (val messages = state.messages) {
            Load.Pending -> Loading()
            is Load.Failed -> Failure(messages.message, retry)
            is Load.Ready -> {
                if (messages.value.isEmpty()) {
                    OutlinedButton(onClick = { edit("Почему изменилась цена SBER?") }) {
                        Text("Почему изменилась цена SBER?")
                    }
                }
                for (message in messages.value) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val author = if (message.role == ChatMessage.Role.USER) "Ваш вопрос" else "Учебный ассистент"
                            Text(author, style = MaterialTheme.typography.labelLarge)
                            Text(message.text)
                            message.source?.let { DataStamp(it) }
                        }
                    }
                }
                OutlinedTextField(
                    value = state.chatText,
                    onValueChange = edit,
                    enabled = !state.sending,
                    label = { Text("Вопрос о SBER") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = send, enabled = state.chatText.isNotBlank() && !state.sending) {
                    Text(if (state.sending) "Отправляем…" else "Отправить")
                }
                state.chatError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
}

@Composable
private fun DataStamp(source: DataSource) {
    val local = source.timestamp.atZoneSameInstant(moscow).format(momentFormatter)
    Text("${source.name} · $local", style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
internal fun Failure(message: String, retry: () -> Unit) {
    Text(message, color = MaterialTheme.colorScheme.error)
    OutlinedButton(onClick = retry) { Text("Повторить") }
}

private val russian = Locale.forLanguageTag("ru-RU")
private val moscow = ZoneId.of("Europe/Moscow")
private val dayFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", russian)
private val momentFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm 'МСК'", russian)

private fun Money.formatted(signed: Boolean = false): String {
    val suffix = when (currency) {
        "RUB" -> "₽"
        "USD" -> "$"
        else -> currency
    }
    return "${amount.formatted(signed = signed, minimumDigits = 2)} $suffix"
}

private fun String.formatted(signed: Boolean = false, minimumDigits: Int = 0): String {
    val amount = toBigDecimal()
    val format = NumberFormat.getNumberInstance(russian).apply {
        minimumFractionDigits = minimumDigits
        maximumFractionDigits = 8
    }
    val sign = if (signed && amount.signum() > 0) "+" else ""
    return sign + format.format(amount)
}
