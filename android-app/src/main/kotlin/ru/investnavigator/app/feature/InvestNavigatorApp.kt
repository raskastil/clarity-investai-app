package ru.investnavigator.app.feature

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import java.util.UUID
import ru.investnavigator.api.models.ChatContext
import ru.investnavigator.api.models.ThemePreference
import ru.investnavigator.api.models.TradeSide
import ru.investnavigator.app.BuildConfig
import ru.investnavigator.app.R

/** The Android host can call this directly from ComponentActivity.setContent. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun InvestNavigatorApp(baseUrl: String = BuildConfig.DEMO_API_URL) {
    val context = LocalContext.current.applicationContext
    val model: FeatureViewModel = viewModel(factory = remember(context, baseUrl) {
        FeatureFactory(context, baseUrl)
    })
    val state by model.state.collectAsStateWithLifecycle()
    val dark = when (state.profile?.preferences?.theme) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) featureDark else featureLight) {
        Surface(
            Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
            color = MaterialTheme.colorScheme.background,
        ) {
            val profile = state.profile
            when {
                state.starting -> Box(Modifier.safeDrawingPadding().padding(24.dp)) { LoadingMark() }
                profile == null -> AuthScreen(state, model)
                else -> key(profile.id) { FeatureNavigation(state, model, dark) }
            }
        }
    }
}

private class FeatureFactory(private val context: Context, private val baseUrl: String) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass == FeatureViewModel::class.java)
        val vault = KeystoreFeatureVault(context)
        return FeatureViewModel(RetrofitFeatureRepository(baseUrl, vault), DataStoreFeatureSettings(context), vault) as T
    }
}

private val featureLight = lightColorScheme(
    primary = Color(0xff353880), onPrimary = Color.White, primaryContainer = Color(0xffe2e3ff),
    onPrimaryContainer = Color(0xff191b58), secondary = Color(0xff405d74),
    background = Color(0xfff4f7fa), surface = Color.White, onSurface = Color(0xff171a30),
    surfaceVariant = Color(0xffe4ebf1), onSurfaceVariant = Color(0xff435763),
)
private val featureDark = darkColorScheme(
    primary = Color(0xffc4c6ff), onPrimary = Color(0xff191b58), primaryContainer = Color(0xff42458e),
    onPrimaryContainer = Color(0xffe2e3ff), secondary = Color(0xffa8cae3),
    background = Color(0xff0c1520), surface = Color(0xff1a1e32), onSurface = Color(0xffeef0ff),
    surfaceVariant = Color(0xff233443), onSurfaceVariant = Color(0xffb8c8d6),
)

private enum class FeatureTab(val route: String, @StringRes val label: Int, val symbol: String) {
    PORTFOLIO("portfolio", R.string.feature_portfolio, "◫"),
    MARKET("market", R.string.feature_market, "⌁"),
    ASSISTANT("assistant", R.string.feature_assistant, "✧"),
    PROFILE("profile", R.string.feature_profile, "○"),
}

private val qualifiedId = Regex("[A-Z0-9]+:[A-Z0-9]+:[A-Z0-9]+")

private fun String.uuidOrNull(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()

private fun NavBackStackEntry.resolvedRoute(): String? {
    val route = destination.route ?: return null
    return (arguments?.keySet().orEmpty()).fold(route) { value, key ->
        value.replace("{$key}", arguments?.getString(key).orEmpty())
    }
}

private fun NavHostController.open(route: String) {
    if (currentBackStackEntry?.resolvedRoute() != route) navigate(route) { launchSingleTop = true }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo("portfolio") { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun NavHostController.restoreRoute(route: String) {
    val parts = route.split('/')
    when (parts.first()) {
        "portfolio", "market", "assistant", "profile" -> switchTab(parts.first())
        "instrument" -> if (parts.getOrNull(1)?.matches(qualifiedId) == true) {
            switchTab("market")
            open(route)
        }
        "trade" -> if (parts.getOrNull(1)?.matches(qualifiedId) == true && parts.getOrNull(2) in listOf("BUY", "SELL")) {
            switchTab("market")
            open("instrument/${parts[1]}")
            open(route)
        }
        "conversation" -> if (parts.getOrNull(1)?.uuidOrNull() != null) {
            switchTab("assistant")
            open(route)
        }
        "ledger" -> if (parts.getOrNull(1) == "all" || parts.getOrNull(1)?.uuidOrNull() != null) open(route)
        "risk", "interests" -> {
            switchTab("profile")
            open(parts.first())
        }
    }
}

@Composable
private fun FeatureNavigation(state: FeatureState, model: FeatureViewModel, dark: Boolean) {
    val profile = checkNotNull(state.profile)
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val activeRoute = entry?.resolvedRoute()
    val tab = FeatureTab.entries.firstOrNull { it.route == activeRoute }
    val initialRoute = remember { if (profile.demo || profile.onboarding?.completedAt != null || state.settings.onboardingDone) "portfolio" else "setup" }
    var restored by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(activeRoute, restored) {
        if (activeRoute == null) return@LaunchedEffect
        model.clearError()
        if (!restored) {
            if (initialRoute == "portfolio" && activeRoute == "portfolio") nav.restoreRoute(state.settings.route)
            if (initialRoute == "setup" && activeRoute == "setup") {
                val saved = state.settings.route
                if (saved == "setup_interests" || saved == "setup_risk") nav.open("setup_interests")
                if (saved == "setup_risk") nav.open("setup_risk")
            }
            restored = true
        } else {
            model.saveRoute(profile.id, activeRoute)
        }
    }

    val openInstrument: (String) -> Unit = { id ->
        if (id.matches(qualifiedId)) nav.open("instrument/$id")
    }
    val openTrade: (String, TradeSide) -> Unit = { id, side ->
        if (id.matches(qualifiedId)) nav.open("trade/$id/${side.name}")
    }
    val openConversation: (UUID) -> Unit = { id -> nav.open("conversation/$id") }
    val startChat: (ChatContext) -> Unit = { context -> model.createConversation(context, openConversation) }
    val finishSetup = {
        model.finishOnboarding {
            nav.navigate("portfolio") { popUpTo("setup") { inclusive = true } }
        }
    }
    val back: () -> Unit = { nav.popBackStack() }

    Scaffold(
        bottomBar = {
            if (tab != null) {
                NavigationBar {
                    FeatureTab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = item == tab,
                            onClick = { if (item != tab) nav.switchTab(item.route) },
                            label = { Text(stringResource(item.label), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            icon = { Text(item.symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge) },
                            modifier = Modifier.testTag("tab_${item.route}"),
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = initialRoute, Modifier.padding(padding)) {
            composable("setup") {
                SetupScreen(state, model) { nav.open("setup_interests") }
            }
            composable("setup_interests") {
                InterestsScreen(state, model, back) { nav.open("setup_risk") }
            }
            composable("setup_risk") {
                RiskScreen(state, model, back, finishSetup)
            }
            composable("portfolio") {
                PortfolioScreen(state, model, openInstrument,
                    history = { nav.open("ledger/all") }, resumeTrade = openTrade,
                    ask = { startChat(ChatContext(ChatContext.Kind.PORTFOLIO)) })
            }
            composable("market") { MarketScreen(state, model, openInstrument) }
            composable("assistant") {
                AssistantHome(state, model, openConversation, startChat)
            }
            composable("profile") {
                ProfileScreen(state, model, { nav.open("interests") }, { nav.open("risk") })
            }
            composable("interests") {
                InterestsScreen(state, model, back, back)
            }
            composable("risk") {
                RiskScreen(state, model, back, null)
            }
            composable("instrument/{id}") { destination ->
                val id = destination.arguments?.getString("id").orEmpty()
                InstrumentScreen(id, state, model, dark, back,
                    trade = { side -> openTrade(id, side) },
                    ask = { startChat(ChatContext(ChatContext.Kind.INSTRUMENT, id)) })
            }
            composable("trade/{id}/{side}") { destination ->
                val id = destination.arguments?.getString("id").orEmpty()
                val side = if (destination.arguments?.getString("side") == "SELL") TradeSide.SELL else TradeSide.BUY
                TradeScreen(id, side, state, model, back) { transaction ->
                    nav.navigate("ledger/$transaction") {
                        popUpTo("trade/{id}/{side}") { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
            composable("ledger/{selected}") { destination ->
                LedgerScreen(destination.arguments?.getString("selected")?.uuidOrNull(), state, model, back, openInstrument)
            }
            composable("conversation/{id}") { destination ->
                val id = destination.arguments?.getString("id")?.uuidOrNull()
                if (id != null) ConversationScreen(id, state, model, back, openInstrument) { nav.open("portfolio") }
            }
        }
    }
}

@Composable
internal fun FeatureColumn(
    title: Int,
    tag: String,
    back: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxSize().testTag(tag)) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .align(androidx.compose.ui.Alignment.TopCenter)
                .fillMaxHeight()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (back != null) TextButton(onClick = back, modifier = Modifier.testTag("navigate_back")) {
                Text(stringResource(R.string.feature_back))
            }
            Text(
                stringResource(title), Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
            )
            content()
        }
    }
}

@Composable
internal fun FeatureCard(
    colors: CardColors = CardDefaults.elevatedCardColors(),
    content: @Composable ColumnScope.() -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth(), colors = colors) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun SectionTitle(@StringRes title: Int) {
    Text(
        stringResource(title), Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun LoadingMark() {
    LinearProgressIndicator(Modifier.fillMaxWidth().testTag("loading"))
}

@Composable
internal fun ErrorLine(@StringRes error: Int?, retry: (() -> Unit)? = null) {
    if (error == null) return
    Column {
        Text(stringResource(error), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("error").semantics { liveRegion = LiveRegionMode.Polite })
        if (retry != null) TextButton(onClick = retry, modifier = Modifier.testTag("retry")) {
            Text(stringResource(R.string.feature_retry))
        }
    }
}

@Composable
internal fun <T> ResultBlock(result: ResultState<T>, retry: () -> Unit, content: @Composable (T) -> Unit) {
    if (result.loading) LoadingMark()
    ErrorLine(result.error, retry)
    result.value?.let { content(it) }
}

@Composable
internal fun ActionStatus(state: FeatureState) {
    if (state.busy) LoadingMark()
    ErrorLine(state.error)
}
