package ru.clarity.app.feature

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.OffsetDateTime
import ru.clarity.app.R

private val deviceOverview = Overview(
    Money("31200", "RUB"), Money("28800", "RUB"), Money("2400", "RUB"), "8.33",
    Money("0", "RUB"), emptyList(),
    DataSource(SourceKind.SYNTHETIC, "Учебный портфель Clarity", OffsetDateTime.parse("2026-10-30T15:40:00Z"), FreshnessStatus.SNAPSHOT),
)

@Composable
internal fun DeviceDemoApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("clarity_launch", Context.MODE_PRIVATE) }
    var mode by remember { mutableStateOf(prefs.getString("mode", null)) }
    fun select(next: String?) {
        prefs.edit().putString("mode", next).apply()
        mode = next
    }
    BackHandler(mode != null) { select(null) }
    if (mode == "connected") {
        ClarityApp()
        return
    }
    val dark = themeIsDark(null)
    ClaritySystemBars(dark)
    ClarityTheme(ExperienceMode.BEGINNER, dark) {
        Surface(Modifier.fillMaxSize()) {
            FeatureColumn(
                if (mode == null) R.string.feature_app_name else R.string.clarity_screen_main_portfolio,
                "device_demo", modifier = Modifier.safeDrawingPadding(),
            ) {
                if (mode == null) {
                    PortfolioPreview(ExperienceMode.BEGINNER)
                    Text("Учебный аккаунт на телефоне", style = MaterialTheme.typography.titleLarge)
                    Text("Откройте пример портфеля и разберите новости Банка России. Регистрация и сервер для просмотра не нужны.")
                    Button(onClick = { select("device") }) { Text("Открыть демо") }
                    OutlinedButton(onClick = { select("connected") }) { Text("Подключиться к серверу") }
                } else {
                    Text("Clarity · Демо-аккаунт", style = MaterialTheme.typography.labelLarge)
                    PortfolioSummary(deviceOverview, pro = false)
                    NewsCard()
                    FeatureCard {
                        SectionTitle(R.string.clarity_screen_assets)
                        Text("Сбербанк · SBER")
                        Text("120 акций × 260 ₽ · учебная оценка на 30.10.2026")
                    }
                    TextButton(onClick = { select(null) }) { Text("Выйти из демо") }
                }
            }
        }
    }
}
