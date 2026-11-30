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
    primary = Color(0xff006958), onPrimary = Color.White,
    primaryContainer = Color(0xffd5efe8), onPrimaryContainer = Color(0xff0a4137),
    secondary = Color(0xff465b54), onSecondary = Color.White,
    secondaryContainer = Color(0xffe2ebe7), onSecondaryContainer = Color(0xff243e36),
    tertiary = Color(0xff454b91), onTertiary = Color.White,
    tertiaryContainer = Color(0xffe5e6ff), onTertiaryContainer = Color(0xff282964),
    background = Color(0xfff6f8f7), onBackground = Color(0xff141c19),
    surface = Color(0xfffcfdfc), onSurface = Color(0xff141c19),
    surfaceVariant = Color(0xffe8eeeb), onSurfaceVariant = Color(0xff44544e),
    surfaceContainer = Color(0xfff0f2f1), surfaceContainerHigh = Color(0xffe9edea),
    surfaceContainerHighest = Color(0xffe3e7e4),
    outline = Color(0xff727c76), outlineVariant = Color(0xffcbd1cd),
)

private val liteDark = darkColorScheme(
    primary = Color(0xff83d7c4), onPrimary = Color(0xff07392f),
    primaryContainer = Color(0xff21483e), onPrimaryContainer = Color(0xffc3f4e7),
    secondary = Color(0xffbecbc4), onSecondary = Color(0xff283a33),
    secondaryContainer = Color(0xff2e423a), onSecondaryContainer = Color(0xffdbeae3),
    tertiary = Color(0xffc7c8ff), onTertiary = Color(0xff292b64),
    tertiaryContainer = Color(0xff393d71), onTertiaryContainer = Color(0xffe5e5ff),
    background = Color(0xff101614), onBackground = Color(0xffecf1ee),
    surface = Color(0xff171f1b), onSurface = Color(0xffecf1ee),
    surfaceVariant = Color(0xff2b312e), onSurfaceVariant = Color(0xffbec7c2),
    surfaceContainer = Color(0xff222624), surfaceContainerHigh = Color(0xff2b302d),
    surfaceContainerHighest = Color(0xff343a36),
    outline = Color(0xff929c96), outlineVariant = Color(0xff484f4b),
)

private val proLight = liteLight.copy(
    primary = Color(0xff4749a0), onPrimary = Color.White,
    primaryContainer = Color(0xffe6e6fb), onPrimaryContainer = Color(0xff282a68),
    secondary = Color(0xff565971), onSecondary = Color.White,
    secondaryContainer = Color(0xffe8e9f1), onSecondaryContainer = Color(0xff35374b),
)

private val proDark = liteDark.copy(
    primary = Color(0xffc4c3ff), onPrimary = Color(0xff282a68),
    primaryContainer = Color(0xff393a6f), onPrimaryContainer = Color(0xffe4e3ff),
    secondary = Color(0xffc2c4d8), onSecondary = Color(0xff33364c),
    secondaryContainer = Color(0xff37394e), onSecondaryContainer = Color(0xffe1e3f6),
)

private val LocalClarityDark = staticCompositionLocalOf { false }

private val baseTypography = Typography()
private val clarityTypography = baseTypography.copy(
    displaySmall = baseTypography.displaySmall.copy(
        fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = (-.8).sp, fontWeight = FontWeight.SemiBold,
    ),
    headlineMedium = baseTypography.headlineMedium.copy(
        fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-.35).sp, fontWeight = FontWeight.SemiBold,
    ),
    titleLarge = baseTypography.titleLarge.copy(
        fontSize = 21.sp, lineHeight = 27.sp, letterSpacing = (-.2).sp, fontWeight = FontWeight.SemiBold,
    ),
)

private val clarityShapes = Shapes(
    small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp),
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
