package ru.investnavigator.app.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
    primary = Color(0xff255d67), onPrimary = Color.White,
    primaryContainer = Color(0xffc7e9ed), onPrimaryContainer = Color(0xff103d45),
    secondaryContainer = Color(0xffe6ecef), onSecondaryContainer = Color(0xff20363f),
    background = Color(0xfff3f6f7), surfaceVariant = Color(0xffe9eef0),
)

private val proDark = darkColorScheme(
    primary = Color(0xff88ded2), onPrimary = Color(0xff102f2e),
    primaryContainer = Color(0xff234744), onPrimaryContainer = Color(0xffb5f4e8),
    secondary = Color(0xffb6c8c8), secondaryContainer = Color(0xff2b373a),
    onSecondaryContainer = Color(0xffd8e6e5),
    background = Color(0xff101416), onBackground = Color(0xffeef3f3),
    surface = Color(0xff191e21), onSurface = Color(0xffeef3f3),
    surfaceVariant = Color(0xff222a2e), onSurfaceVariant = Color(0xffb7c3c6),
    surfaceContainer = Color(0xff1e2528), surfaceContainerHigh = Color(0xff283135),
    surfaceContainerHighest = Color(0xff303a3e),
    outline = Color(0xff748285), outlineVariant = Color(0xff354145),
)

internal object ClarityMotion {
    const val control = 200
    const val page = 240
}

internal val LocalClarityMode = staticCompositionLocalOf { ExperienceMode.BEGINNER }
internal val LocalClarityDark = staticCompositionLocalOf { false }

private val baseTypography = Typography()
private val clarityTypography = baseTypography.copy(
    labelLarge = baseTypography.labelLarge.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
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
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp),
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
    CompositionLocalProvider(LocalClarityDark provides dark, LocalClarityMode provides mode) {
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
    color, tween(ClarityMotion.control), label = label,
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
