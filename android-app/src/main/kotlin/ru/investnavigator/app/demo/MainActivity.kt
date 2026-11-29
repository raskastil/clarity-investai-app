package ru.investnavigator.app.demo

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val model = ViewModelProvider(this)[DemoViewModel::class.java]
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColors else lightColors
            MaterialTheme(colorScheme = colors) {
                DemoApp(model)
            }
        }
    }
}

@Composable
private fun DemoApp(model: DemoViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    when (val session = state.session) {
        Load.Pending -> Page("ИнвестНавигатор") { Loading() }
        is Load.Failed -> Page("ИнвестНавигатор") { Failure(session.message, model::restore) }
        is Load.Ready -> key(session.value?.conversation) {
            val nav = rememberNavController()
            NavHost(nav, startDestination = if (session.value == null) "welcome" else "portfolio") {
                composable("welcome") {
                    WelcomeScreen(state.opening, state.welcomeError, model::open)
                }
                composable("portfolio") {
                    LaunchedEffect(Unit) { model.loadPortfolio() }
                    PortfolioScreen(
                        session.value?.mode,
                        state.portfolio,
                        model::loadPortfolio,
                        model::restart
                    ) { id -> nav.navigate("instrument/${Uri.encode(id)}") }
                }
                composable("instrument/{id}", listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                    val id = checkNotNull(entry.arguments?.getString("id"))
                    LaunchedEffect(id) { model.loadInstrument(id) }
                    InstrumentScreen(
                        data = state.instrument,
                        mode = session.value?.mode,
                        onBack = { nav.popBackStack() },
                        retry = { model.loadInstrument(id) },
                        ask = { nav.navigate("assistant") }
                    )
                }
                composable("assistant") {
                    LaunchedEffect(Unit) { model.loadChat() }
                    AssistantScreen(state, { nav.popBackStack() }, model::loadChat, model::editQuestion, model::ask)
                }
            }
        }
    }
}

private val lightColors = lightColorScheme(
    primary = Color(0xff006b58),
    onPrimary = Color.White,
    primaryContainer = Color(0xffa8f2dd),
    onPrimaryContainer = Color(0xff002018),
    background = Color(0xfff8faf9),
    surface = Color(0xfff8faf9),
    surfaceContainer = Color(0xffebf1ee)
)

private val darkColors = darkColorScheme(
    primary = Color(0xff84d6bd),
    onPrimary = Color(0xff00382c),
    primaryContainer = Color(0xff005040),
    onPrimaryContainer = Color(0xffa8f2dd),
    background = Color(0xff101a18),
    surface = Color(0xff101a18),
    surfaceContainer = Color(0xff1b2825)
)
