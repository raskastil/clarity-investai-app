package ru.investnavigator.app.feature

import android.app.Activity
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.semantics.contentDescription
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
        return FeatureViewModel(RetrofitFeatureRepository(baseUrl, vault), DataStoreFeatureSettings(context), vault) as T
    }
}

private enum class FeatureTab(val route: String, @StringRes val label: Int) {
    PORTFOLIO("portfolio", R.string.feature_portfolio),
    MARKET("market", R.string.feature_market),
    ASSISTANT("assistant", R.string.feature_assistant),
    PROFILE("profile", R.string.feature_profile),
}

private val qualifiedId = Regex("[A-Z0-9]+:[A-Z0-9]+:[A-Z0-9]+")
private const val noContext = "_"
private const val conversationDestination = "conversation/{id}/{instrument}/{range}/{session}"

private fun String.uuidOrNull(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()
private fun String.dateOrNull(): LocalDate? = runCatching { LocalDate.parse(this) }.getOrNull()
private fun String.rangeOrNull(): ChartRange? = ChartRange.entries.find { it.name == this }

private fun conversationRoute(id: UUID, instrument: String?, range: ChartRange?, session: LocalDate?) =
    "conversation/$id/${instrument ?: noContext}/${range?.name ?: noContext}/${session ?: noContext}"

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

private fun NavHostController.restoreFeatureRoute(route: String) {
    val parts = route.split('/')
    val id = parts.getOrNull(1)
    when (parts.first()) {
        "portfolio", "market", "assistant", "profile" -> switchTab(parts.first())
        "holdings" -> open("holdings")
        "instrument", "full_chart", "depth" -> if (id?.matches(qualifiedId) == true) {
            switchTab("market")
            open("instrument/$id")
            if (parts.first() != "instrument") open("${parts.first()}/$id")
        }
        "trade" -> if (id?.matches(qualifiedId) == true && parts.getOrNull(2) in listOf("BUY", "SELL")) {
            switchTab("market")
            open("instrument/$id")
            open("trade/$id/${parts[2]}")
        }
        "conversation" -> id?.uuidOrNull()?.let { conversation ->
            val instrument = parts.getOrNull(2)?.takeIf { it.matches(qualifiedId) }
            val range = parts.getOrNull(3)?.rangeOrNull()
            val session = parts.getOrNull(4)?.dateOrNull()
            if (instrument != null && range != null) {
                switchTab("market")
                open("instrument/$instrument")
            } else switchTab("assistant")
            open(conversationRoute(conversation, instrument, range, session))
        }
        "ledger" -> if (id == "all" || id?.uuidOrNull() != null) open("ledger/$id")
        "risk", "interests", "experience" -> {
            switchTab("profile")
            open(parts.first())
        }
        // Verification is intentionally omitted so a restart leaves the photo picker.
        "demo_verification" -> switchTab("profile")
    }
}

@Composable
private fun FeatureNavigation(state: FeatureState, model: FeatureViewModel, dark: Boolean) {
    val profile = checkNotNull(state.profile)
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val activeRoute = entry?.resolvedRoute()
    val tab = FeatureTab.entries.firstOrNull { it.route == activeRoute }
    var restored by rememberSaveable { mutableStateOf(false) }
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
        if (!restored) {
            restored = true
            if (activeRoute == "portfolio" && state.settings.route != "portfolio") {
                nav.restoreFeatureRoute(state.settings.route)
                return@LaunchedEffect
            }
        }
        model.saveRoute(profile.id, when (activeRoute) {
            "demo_verification", "setup_retake" -> "profile"
            else -> activeRoute
        })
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
    val startChat: (ChatContext) -> Unit = { context ->
        model.createConversation(context) { id -> nav.open(conversationRoute(id, context.instrumentId, null, null)) }
    }
    val back: () -> Unit = { nav.popBackStack() }

    BoxWithConstraints {
        val useRail = maxWidth >= 720.dp
        val compactModeLabel = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.15f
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
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text(
                                        stringResource(R.string.feature_demo_account_badge),
                                        Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                            val modeName = stringResource(modeLabel(profile.mode))
                            val modeDescription = stringResource(R.string.feature_active_mode, modeName)
                            OutlinedButton(
                                onClick = { model.changeMode() }, enabled = !state.busy,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.heightIn(min = ClaritySpacing.touch).testTag("shell_mode")
                                    .semantics { contentDescription = modeDescription },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(if (compactModeLabel) modeName else modeDescription)
                            }
                        }
                    }
                }
            },
            bottomBar = {
                if (tab != null && !useRail) {
                    ClarityBottomBar(tab) { nav.switchTab(it.route) }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (tab != null && useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        FeatureTab.entries.forEach { item ->
                            NavigationRailItem(
                                selected = item == tab, onClick = { if (item != tab) nav.switchTab(item.route) },
                                label = { TabLabel(item) }, icon = { TabIcon(item) },
                                colors = NavigationRailItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
                                modifier = Modifier.testTag("tab_${item.route}"),
                            )
                        }
                    }
                }
                NavHost(
                    nav, startDestination = "portfolio", modifier = Modifier.weight(1f),
                    enterTransition = { fadeIn(tween(200)) }, exitTransition = { fadeOut(tween(130)) },
                ) {
                    composable("portfolio") {
                        PortfolioScreen(state, model, openInstrument,
                            history = { nav.open("ledger/all") }, resumeTrade = openTrade,
                            ask = { startChat(ChatContext(ChatContext.Kind.PORTFOLIO)) },
                            holdings = { nav.open("holdings") })
                    }
                    composable("holdings") { HoldingsScreen(state, model, back, openInstrument) }
                    composable("market") { MarketScreen(state, model, openInstrument) }
                    composable("assistant") { AssistantHome(state, model, openConversation, startChat) }
                    composable("profile") {
                        ProfileScreen(state, model, { nav.open("interests") }, { nav.open("setup_retake") },
                            { nav.open("demo_verification") })
                    }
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
                            ask = { startChat(chat) },
                            switchMode = { model.changeMode() },
                            askChart = { range, session ->
                                model.createConversation(chat) { conversation ->
                                    nav.open(conversationRoute(conversation, id, range, session))
                                }
                            },
                            onOpenFullChart = { nav.open("full_chart/$id") },
                            onOpenDepth = { nav.open("depth/$id") },
                        )
                    }
                    composable("full_chart/{id}") { destination ->
                        val id = destination.arguments?.getString("id")?.takeIf { it.matches(qualifiedId) } ?: return@composable
                        FullChartScreen(id, state, model, dark, back)
                    }
                    composable("depth/{id}") { destination ->
                        val id = destination.arguments?.getString("id")?.takeIf { it.matches(qualifiedId) } ?: return@composable
                        MarketDepthScreen(id, state, model, back)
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
                        LedgerScreen(destination.arguments?.getString("selected")?.uuidOrNull(),
                            state, model, back, openInstrument, portfolio = { nav.openPortfolio() })
                    }
                    composable(conversationDestination) { destination ->
                        val id = destination.arguments?.getString("id")?.uuidOrNull() ?: return@composable
                        val contextId = destination.arguments?.getString("instrument")?.takeIf { it.matches(qualifiedId) }
                            ?: state.conversations.value?.find { it.id == id }?.context?.instrumentId
                        val range = destination.arguments?.getString("range")?.rangeOrNull()
                        val session = destination.arguments?.getString("session")?.dateOrNull()
                        val returnToInstrument: (() -> Unit)? = contextId?.let { instrument ->
                            {
                                if (nav.previousBackStackEntry?.resolvedRoute() == "instrument/$instrument") back()
                                else nav.navigate("instrument/$instrument") {
                                    popUpTo(conversationDestination) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        }
                        ConversationScreen(id, state, model, back, openInstrument,
                            returnToInstrument = returnToInstrument, chartRange = range, sessionDate = session,
                            portfolio = { nav.openPortfolio() })
                    }
                }
            }
        }
    }
}

@Composable
private fun ClarityBottomBar(tab: FeatureTab, select: (FeatureTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale
    val rows = FeatureTab.entries.chunked(if (fontScale >= 1.45f) 2 else FeatureTab.entries.size)
    Surface(
        color = if (fontScale > 1.15f) colors.surface else colors.surface.copy(alpha = .96f),
        contentColor = colors.onSurface,
    ) {
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ).selectableGroup(),
        ) {
            HorizontalDivider(color = colors.outlineVariant)
            rows.forEach { items ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items.forEach { item ->
                        val active = item == tab
                        val fullLabel = stringResource(item.label)
                        val compactLabel = if (item == FeatureTab.ASSISTANT) {
                            stringResource(R.string.feature_assistant_tab)
                        } else {
                            fullLabel
                        }
                        val color by animateColorAsState(
                            if (active) colors.primary else colors.onSurfaceVariant,
                            spring(stiffness = 480f), label = "tab color",
                        )
                        Column(
                            Modifier.weight(1f).heightIn(min = 56.dp).clip(MaterialTheme.shapes.small)
                                .selectable(active, role = Role.Tab, onClick = { if (!active) select(item) })
                                .semantics { if (compactLabel != fullLabel) contentDescription = fullLabel }
                                .testTag("tab_${item.route}").padding(horizontal = 2.dp, vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                        ) {
                            Box(Modifier.size(16.dp, 2.dp).background(if (active) color else androidx.compose.ui.graphics.Color.Transparent))
                            CompositionLocalProvider(LocalContentColor provides color) { TabIcon(item) }
                            Text(
                                compactLabel, color = color, textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabLabel(tab: FeatureTab) {
    Text(stringResource(tab.label), textAlign = TextAlign.Center)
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
    Box(modifier.fillMaxSize().testTag(tag)) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .align(androidx.compose.ui.Alignment.TopCenter)
                .fillMaxHeight()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ClaritySpacing.screen, vertical = if (titleAction == null && !compactHeader) ClaritySpacing.section else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (compactHeader) 6.dp else ClaritySpacing.item),
        ) {
            if (!compactHeader && back != null) TextButton(
                onClick = back, modifier = Modifier.heightIn(min = ClaritySpacing.touch).testTag("navigate_back"),
            ) {
                Text(stringResource(R.string.feature_back))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (compactHeader && back != null) TextButton(onClick = back, modifier = Modifier.testTag("navigate_back")) {
                    Text(stringResource(R.string.feature_back))
                }
                Text(
                    stringResource(title), Modifier.weight(1f).semantics { heading() },
                    style = when {
                        compactHeader -> MaterialTheme.typography.titleMedium
                        titleAction != null -> MaterialTheme.typography.headlineSmall
                        else -> MaterialTheme.typography.headlineMedium
                    },
                    fontWeight = FontWeight.Bold,
                )
                titleAction?.invoke()
            }
            content()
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
