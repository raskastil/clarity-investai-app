package ru.investnavigator.app.feature

import android.app.Activity
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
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
import java.time.LocalDate
import java.util.UUID
import ru.investnavigator.app.BuildConfig
import ru.investnavigator.app.R

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ClarityApp(baseUrl: String = BuildConfig.DEMO_API_URL) {
    val context = LocalContext.current.applicationContext
    val model: FeatureViewModel = viewModel(factory = remember(context, baseUrl) {
        FeatureFactory(context, baseUrl)
    })
    val state by model.state.collectAsStateWithLifecycle()
    val dark = themeIsDark(state.profile?.theme)
    ClaritySystemBars(dark)
    ClarityTheme(state.profile?.mode ?: state.setup.mode, dark) {
        Surface(
            Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
            color = MaterialTheme.colorScheme.background,
        ) {
            val profile = state.profile
            when {
                state.starting -> Box(Modifier.safeDrawingPadding().padding(24.dp)) { LoadingMark() }
                state.needsSetup -> OnboardingScreen(state, model, dark)
                profile == null -> AuthScreen(state, model)
                else -> key(profile.id) { FeatureNavigation(state, model, dark) }
            }
        }
    }
}

@Composable
internal fun ClaritySystemBars(dark: Boolean, restoreDark: Boolean = dark) {
    val view = LocalView.current
    val currentRestoreDark by rememberUpdatedState(restoreDark)
    val window = (view.context as? Activity)?.window ?: return
    DisposableEffect(window, dark) {
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
        onDispose {
            bars.isAppearanceLightStatusBars = !currentRestoreDark
            bars.isAppearanceLightNavigationBars = !currentRestoreDark
        }
    }
}

private class FeatureFactory(private val context: Context, private val baseUrl: String) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass == FeatureViewModel::class.java)
        val vault = KeystoreFeatureVault(context)
        val clock = java.time.Clock.systemUTC()
        val feed = DeviceFeed(clock) {
            context.assets.open("demo/candles.csv").bufferedReader().use { it.readLines() }
        }
        val local = DeviceDemoSession(AndroidDemoStorage(context), feed, clock)
        val repository = OfflineAwareRepository(RetrofitFeatureRepository(baseUrl, vault), local, vault)
        return FeatureViewModel(repository, DataStoreFeatureSettings(context), vault) as T
    }
}

private enum class FeatureTab(val route: String, @StringRes val label: Int) {
    PORTFOLIO("portfolio", R.string.feature_portfolio),
    MARKET("market", R.string.feature_market),
    ASSISTANT("assistant", R.string.feature_assistant_tab),
    PROFILE("profile", R.string.feature_profile),
}

private val qualifiedId = Regex("[A-Z0-9]+:[A-Z0-9]+:[A-Z0-9]+")
private const val noContext = "_"
private const val conversationDestination = "conversation/{id}/{instrument}/{range}/{session}/{question}"

private fun String.uuidOrNull(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()
private fun String.dateOrNull(): LocalDate? = runCatching { LocalDate.parse(this) }.getOrNull()
private fun String.rangeOrNull(): ChartRange? = ChartRange.entries.find { it.name == this }

private fun conversationRoute(
    id: UUID, instrument: String?, range: ChartRange?, session: LocalDate?,
    question: Boolean = false, recommendation: Boolean = false,
): String {
    val prompt = if (recommendation) "recommendation" else question.toString()
    return "conversation/$id/${instrument ?: noContext}/${range?.name ?: noContext}/${session ?: noContext}/$prompt"
}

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

private fun NavHostController.openPortfolio() {
    navigate("portfolio") {
        popUpTo("portfolio")
        launchSingleTop = true
    }
}

@Composable
private fun FeatureNavigation(state: FeatureState, model: FeatureViewModel, dark: Boolean) {
    val profile = checkNotNull(state.profile)
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val activeRoute = entry?.resolvedRoute()
    val tab = FeatureTab.entries.firstOrNull { it.route == activeRoute }
    val snackbar = remember { SnackbarHostState() }
    val currencyUnavailable = stringResource(R.string.feature_setup_currency_unavailable)
    LaunchedEffect(state.setupCurrencyUnavailable) {
        if (state.setupCurrencyUnavailable) {
            snackbar.showSnackbar(currencyUnavailable)
            model.consumeSetupCurrencyNotice()
        }
    }

    LaunchedEffect(activeRoute) {
        if (activeRoute == null) return@LaunchedEffect
        model.clearError()
    }

    val openInstrument: (String) -> Unit = { id ->
        if (id.matches(qualifiedId)) nav.open("instrument/$id")
    }
    val openTrade: (String, TradeSide) -> Unit = { id, side ->
        if (id.matches(qualifiedId)) nav.open("trade/$id/${side.name}")
    }
    val openConversation: (UUID) -> Unit = { id ->
        val instrument = state.conversations.value?.find { it.id == id }?.context?.instrumentId
        nav.open(conversationRoute(id, instrument, null, null))
    }
    val startChat: (ChatContext, Boolean) -> Unit = { context, question ->
        model.createConversation(context) { id -> nav.open(conversationRoute(id, context.instrumentId, null, null, question)) }
    }
    val askAboutRange: (String, ChartRange) -> Unit = { id, range ->
        model.createConversation(ChatContext(ChatContext.Kind.INSTRUMENT, id)) { chat ->
            nav.open(conversationRoute(chat, id, range, null, recommendation = true))
        }
    }
    val back: () -> Unit = { nav.popBackStack() }

    Scaffold(
        topBar = {
            if (tab != null) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Row(
                        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(horizontal = ClaritySpacing.screen).heightIn(min = 56.dp),
                        horizontalArrangement = Arrangement.spacedBy(ClaritySpacing.item),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ClarityWordmark(Modifier.weight(1f))
                        if (profile.demo && tab == FeatureTab.PORTFOLIO) {
                            Surface(
                                Modifier.testTag("demo_account_badge"),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                shape = MaterialTheme.shapes.extraSmall,
                            ) {
                                Text(
                                    stringResource(R.string.feature_demo_account_badge),
                                    Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (tab != null) {
                ClarityBottomBar(tab) { nav.switchTab(it.route) }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            NavHost(
                nav, startDestination = "portfolio", modifier = Modifier.weight(1f),
                enterTransition = { fadeIn(tween(ClarityMotion.page)) }, exitTransition = { fadeOut(tween(ClarityMotion.control)) },
            ) {
                composable("portfolio") {
                    PortfolioScreen(state, model, openInstrument,
                        history = { nav.open("ledger/all") }, resumeTrade = openTrade,
                        ask = { startChat(ChatContext(ChatContext.Kind.PORTFOLIO), true) },
                        holdings = { nav.open("holdings") })
                }
                composable("holdings") { HoldingsScreen(state, model, back, openInstrument) }
                composable("market") { MarketScreen(state, model, openInstrument) }
                composable("assistant") {
                    LaunchedEffect(profile.id) { model.conversations() }
                    val ordinary = state.conversations.value.orEmpty().filter { it.context.kind == ChatContext.Kind.PORTFOLIO }
                        .maxByOrNull { it.createdAt }
                    if (ordinary == null) {
                        AssistantHome(state, model, openConversation, { startChat(it, false) })
                    } else {
                        ConversationScreen(ordinary.id, state, model, back = null, instrument = openInstrument,
                            historyAction = { nav.open("chat_history") }, portfolio = { nav.openPortfolio() })
                    }
                }
                composable("chat_history") {
                    AssistantHome(state, model, openConversation, { startChat(it, false) }, back)
                }
                composable("profile") {
                    ProfileScreen(state, model, { nav.open("interests") }, { nav.open("setup_retake") },
                        { nav.open("demo_verification") }, { nav.open("ranking") })
                }
                composable("ranking") { RankingScreen(state, model, back) }
                composable("setup_retake") {
                    SetupRetakeScreen(state, model, back, done = { nav.openPortfolio() })
                }
                composable("interests") { InterestsScreen(state, model, back) }
                composable("risk") { RiskScreen(state, model, back) }
                composable("experience") { ExperienceScreen(state, model, back) }
                composable("demo_verification") { VerificationScreen(back) }
                composable("instrument/{id}") { destination ->
                    val id = destination.arguments?.getString("id").orEmpty()
                    val chat = ChatContext(ChatContext.Kind.INSTRUMENT, id)
                    InstrumentScreen(id, state, model, dark, back,
                        trade = { side -> openTrade(id, side) },
                        ask = { startChat(chat, true) },
                        switchMode = { model.changeMode() },
                        askChart = { range, session ->
                            model.createConversation(chat) { conversation ->
                                nav.open(conversationRoute(conversation, id, range, session, true))
                            }
                        },
                        onOpenFullChart = { nav.open("full_chart/$id") },
                        onOpenDepth = { nav.open("depth/$id") },
                    )
                }
                composable("full_chart/{id}") { destination ->
                    val id = destination.arguments?.getString("id")?.takeIf { it.matches(qualifiedId) } ?: return@composable
                    FullChartScreen(id, state, model, dark, back, { openTrade(id, it) }, { askAboutRange(id, it) })
                }
                composable("depth/{id}") { destination ->
                    val id = destination.arguments?.getString("id")?.takeIf { it.matches(qualifiedId) } ?: return@composable
                    MarketDepthScreen(id, state, model, back)
                }
                composable("trade/{id}/{side}") { destination ->
                    val id = destination.arguments?.getString("id").orEmpty()
                    val side = if (destination.arguments?.getString("side") == "SELL") TradeSide.SELL else TradeSide.BUY
                    val range = rememberSaveable(id) { model.chartDisplay(id).range }
                    TradeScreen(id, side, state, model, back, range, { askAboutRange(id, range) }) { transaction ->
                        nav.navigate("ledger/$transaction") {
                            popUpTo("trade/{id}/{side}") { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }
                composable("ledger/{selected}") { destination ->
                    LedgerScreen(destination.arguments?.getString("selected")?.uuidOrNull(),
                        state, model, back, openInstrument, portfolio = { nav.openPortfolio() })
                }
                composable(conversationDestination) { destination ->
                    val id = destination.arguments?.getString("id")?.uuidOrNull() ?: return@composable
                    val range = destination.arguments?.getString("range")?.rangeOrNull()
                    val session = destination.arguments?.getString("session")?.dateOrNull()
                    val question = destination.arguments?.getString("question")
                    val recommendation = question == "recommendation"
                    val ask = question == "true" || recommendation
                    val instrument = destination.arguments?.getString("instrument")?.takeIf { it.matches(qualifiedId) }
                    val hint = when {
                        instrument != null -> ChatContext(ChatContext.Kind.INSTRUMENT, instrument)
                        ask -> ChatContext(ChatContext.Kind.PORTFOLIO)
                        else -> null
                    }
                    ConversationScreen(id, state, model, back, openInstrument,
                        askOnEntry = ask, recommendationQuestion = recommendation, contextHint = hint,
                        chartRange = range, sessionDate = session,
                        portfolio = { nav.openPortfolio() })
                }
            }
        }
    }
}

@Composable
private fun ClarityBottomBar(tab: FeatureTab, select: (FeatureTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tabs = FeatureTab.entries
    Surface(color = colors.surface, contentColor = colors.onSurface) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = colors.outlineVariant)
            BoxWithConstraints(
                Modifier.fillMaxWidth().windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                ).padding(horizontal = 4.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                val columns = if (maxWidth / LocalDensity.current.fontScale < 250.dp) 2 else tabs.size
                Box(Modifier.widthIn(max = 720.dp)) {
                    SlidingSelection(tab.ordinal, tabs.size, columns) { index ->
                        val item = tabs[index]
                        val active = tab == item
                        val color by animateColorAsState(
                            if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            tween(ClarityMotion.control), label = "tab text",
                        )
                        Column(
                            Modifier.weight(1f).fillMaxHeight().heightIn(min = 56.dp)
                                .clip(MaterialTheme.shapes.small)
                                .selectable(active, role = Role.Tab, onClick = { if (!active) select(item) })
                                .testTag("tab_${item.route}").padding(horizontal = 2.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        ) {
                            CompositionLocalProvider(LocalContentColor provides color) { TabIcon(item) }
                            Text(stringResource(item.label), color = color, textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: FeatureTab) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp).clearAndSetSemantics {}) {
        fun point(x: Float, y: Float) = Offset(x * size.width, y * size.height)
        val stroke = 1.7.dp.toPx()
        fun strokePath(vararg xy: Pair<Float, Float>, closed: Boolean = false) {
            val path = Path()
            val (x, y) = xy.first()
            path.moveTo(x * size.width, y * size.height)
            xy.drop(1).forEach { (nextX, nextY) -> path.lineTo(nextX * size.width, nextY * size.height) }
            if (closed) path.close()
            drawPath(path, color, style = Stroke(stroke))
        }
        when (tab) {
            FeatureTab.PORTFOLIO -> {
                drawRoundRect(color, point(.13f, .26f), Size(size.width * .74f, size.height * .57f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), style = Stroke(stroke))
                strokePath(.34f to .26f, .34f to .13f, .66f to .13f, .66f to .26f)
            }
            FeatureTab.MARKET -> {
                strokePath(.11f to .78f, .11f to .24f)
                strokePath(.11f to .78f, .92f to .78f)
                strokePath(.24f to .65f, .43f to .42f, .60f to .55f, .86f to .23f)
            }
            FeatureTab.ASSISTANT -> strokePath(.5f to .08f, .63f to .38f, .92f to .50f, .63f to .63f,
                .5f to .92f, .37f to .63f, .08f to .50f, .37f to .38f, closed = true)
            FeatureTab.PROFILE -> {
                drawCircle(color, size.width * .16f, point(.5f, .28f), style = Stroke(stroke))
                drawArc(color, 180f, 180f, false, point(.16f, .52f), Size(size.width * .68f, size.height * .62f), style = Stroke(stroke))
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
    compactHeader: Boolean = false,
    titleAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxSize().testTag(tag), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().imePadding()) {
            // Drill-downs keep their return target within reach while the content scrolls.
            if (back != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ClarityBack(back)
                    Text(stringResource(title), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    titleAction?.invoke()
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(
                    horizontal = ClaritySpacing.screen, vertical = if (back == null) 12.dp else 8.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(if (compactHeader) 8.dp else ClaritySpacing.item),
            ) {
                if (back == null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(title), Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.headlineMedium)
                        titleAction?.invoke()
                    }
                }
                content()
            }
        }
    }
}

@Composable
internal fun FeatureCard(
    colors: CardColors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(Modifier.fillMaxWidth(), colors = colors, shape = MaterialTheme.shapes.large,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(ClaritySpacing.screen), verticalArrangement = Arrangement.spacedBy(ClaritySpacing.item), content = content)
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
