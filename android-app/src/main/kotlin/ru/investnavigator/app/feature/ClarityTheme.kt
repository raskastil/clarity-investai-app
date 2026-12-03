package ru.investnavigator.app.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val liteLight = lightColorScheme(
    primary = Color(0xff353880), onPrimary = Color.White,
    primaryContainer = Color(0xffe5e5ff), onPrimaryContainer = Color(0xff282a70),
    secondary = Color(0xff565b73), onSecondary = Color.White,
    secondaryContainer = Color(0xffe5e5ff), onSecondaryContainer = Color(0xff282a70),
    tertiary = Color(0xff5155ae), onTertiary = Color.White,
    tertiaryContainer = Color(0xffe5e5ff), onTertiaryContainer = Color(0xff282a70),
    background = Color(0xfff6f7fc), onBackground = Color(0xff171a30),
    surface = Color(0xffffffff), onSurface = Color(0xff171a30),
    surfaceVariant = Color(0xffeeeefa), onSurfaceVariant = Color(0xff565b73),
    surfaceContainer = Color(0xffeeeefa), surfaceContainerHigh = Color(0xffe7e8f3),
    surfaceContainerHighest = Color(0xffe7e8f3),
    outline = Color(0xffb8bbd0), outlineVariant = Color(0xffe1e3ef),
)

private val liteDark = darkColorScheme(
    primary = Color(0xffc4c6ff), onPrimary = Color(0xff222562),
    primaryContainer = Color(0xff35396a), onPrimaryContainer = Color(0xffe4e5ff),
    secondary = Color(0xffbbc0db), onSecondary = Color(0xff222562),
    secondaryContainer = Color(0xff35396a), onSecondaryContainer = Color(0xffe4e5ff),
    tertiary = Color(0xffa9b2ff), onTertiary = Color(0xff222562),
    tertiaryContainer = Color(0xff35396a), onTertiaryContainer = Color(0xffe4e5ff),
    background = Color(0xff111424), onBackground = Color(0xffeef0ff),
    surface = Color(0xff1a1e32), onSurface = Color(0xffeef0ff),
    surfaceVariant = Color(0xff21253e), onSurfaceVariant = Color(0xffbbc0db),
    surfaceContainer = Color(0xff21253e), surfaceContainerHigh = Color(0xff2a2e48),
    surfaceContainerHighest = Color(0xff2a2e48),
    outline = Color(0xff717895), outlineVariant = Color(0xff343954),
)

private val proLight = liteLight.copy(
    primary = Color(0xff373984), onPrimary = Color.White,
    primaryContainer = Color(0xffe5e5ff), onPrimaryContainer = Color(0xff282a68),
    secondary = Color(0xff565971), onSecondary = Color.White,
    secondaryContainer = Color(0xffe8e9f1), onSecondaryContainer = Color(0xff35374b),
)

private val proDark = liteDark.copy(
    primary = Color(0xffc4c3ff), onPrimary = Color(0xff282a68),
    primaryContainer = Color(0xff393a6f), onPrimaryContainer = Color(0xffe4e3ff),
    secondary = Color(0xffc2c4d8), onSecondary = Color(0xff33364c),
    secondaryContainer = Color(0xff37394e), onSecondaryContainer = Color(0xffe1e3f6),
)

internal val LocalClarityDark = staticCompositionLocalOf { false }

private val baseTypography = Typography()
private val clarityTypography = baseTypography.copy(
    displaySmall = baseTypography.displaySmall.copy(
        fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = (-.8).sp, fontWeight = FontWeight.SemiBold,
    ),
    headlineMedium = baseTypography.headlineMedium.copy(
        fontSize = 32.sp, lineHeight = 37.sp, letterSpacing = (-.35).sp, fontWeight = FontWeight.SemiBold,
    ),
    titleLarge = baseTypography.titleLarge.copy(
        fontSize = 21.sp, lineHeight = 27.sp, letterSpacing = (-.2).sp, fontWeight = FontWeight.SemiBold,
    ),
)

private val clarityShapes = Shapes(
    small = RoundedCornerShape(24.dp), medium = RoundedCornerShape(13.dp), large = RoundedCornerShape(22.dp),
)

@Composable
internal fun themeIsDark(theme: ThemePreference?): Boolean = when (theme) {
    ThemePreference.DARK -> true
    ThemePreference.LIGHT -> false
    else -> isSystemInDarkTheme()
}

@Composable
internal fun ClarityTheme(mode: ExperienceMode, dark: Boolean, content: @Composable () -> Unit) {
    val target = if (mode == ExperienceMode.PRO) {
        if (dark) proDark else proLight
    } else {
        if (dark) liteDark else liteLight
    }
    val colors = key(dark) {
        val primary by animateClarityColor(target.primary, "accent")
        val onPrimary by animateClarityColor(target.onPrimary, "accent text")
        val container by animateClarityColor(target.primaryContainer, "accent surface")
        val onContainer by animateClarityColor(target.onPrimaryContainer, "accent surface text")
        val secondary by animateClarityColor(target.secondary, "secondary")
        val onSecondary by animateClarityColor(target.onSecondary, "secondary text")
        val secondaryContainer by animateClarityColor(target.secondaryContainer, "secondary surface")
        val onSecondaryContainer by animateClarityColor(target.onSecondaryContainer, "secondary surface text")
        target.copy(
            primary = primary, onPrimary = onPrimary, primaryContainer = container, onPrimaryContainer = onContainer,
            secondary = secondary, onSecondary = onSecondary,
            secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
        )
    }
    CompositionLocalProvider(LocalClarityDark provides dark) {
        MaterialTheme(
            colorScheme = colors,
            shapes = clarityShapes,
            typography = clarityTypography,
            content = content,
        )
    }
}

@Composable
private fun animateClarityColor(color: Color, label: String) = animateColorAsState(
    color, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 380f), label = label,
)

@Composable
internal fun changeColor(amount: String): Color {
    val dark = LocalClarityDark.current
    return when (amount.toBigDecimalOrNull()?.signum()) {
        1 -> if (dark) Color(0xff8ad8a9) else Color(0xff17663b)
        -1 -> if (dark) Color(0xffffaca9) else Color(0xffa82832)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}
