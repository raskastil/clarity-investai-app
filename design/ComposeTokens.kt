package investnavigator.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object InvestTokens {
    val Gutter = 16.dp
    val TouchTarget = 48.dp
    val HeroShape = RoundedCornerShape(27.dp)
    val ActionShape = RoundedCornerShape(24.dp)
    val CardShape = RoundedCornerShape(22.dp)
    val FieldShape = RoundedCornerShape(13.dp)
    val Shapes = Shapes(small = FieldShape, medium = CardShape, large = HeroShape)
    const val ShortMotionMs = 150

    val Light = lightColorScheme(
        primary = Color(0xFF353880),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE5E5FF),
        onPrimaryContainer = Color(0xFF282A70),
        secondaryContainer = Color(0xFFE5E5FF),
        onSecondaryContainer = Color(0xFF282A70),
        background = Color(0xFFF6F7FC),
        onBackground = Color(0xFF171A30),
        surface = Color.White,
        onSurface = Color(0xFF171A30),
        surfaceVariant = Color(0xFFEEEEFA),
        onSurfaceVariant = Color(0xFF565B73),
        outline = Color(0xFFB8BBD0),
        outlineVariant = Color(0xFFE1E3EF),
        error = Color(0xFFA3344E),
    )

    val Dark = darkColorScheme(
        primary = Color(0xFFC4C6FF),
        onPrimary = Color(0xFF222562),
        primaryContainer = Color(0xFF35396A),
        onPrimaryContainer = Color(0xFFE4E5FF),
        secondaryContainer = Color(0xFF35396A),
        onSecondaryContainer = Color(0xFFE4E5FF),
        background = Color(0xFF111424),
        onBackground = Color(0xFFEEF0FF),
        surface = Color(0xFF1A1E32),
        onSurface = Color(0xFFEEF0FF),
        surfaceVariant = Color(0xFF21253E),
        onSurfaceVariant = Color(0xFFBBC0DB),
        outline = Color(0xFF717895),
        outlineVariant = Color(0xFF343954),
        error = Color(0xFFF5A6B4),
    )

    val LightData = DataColors(
        gain = Color(0xFF216652), gainContainer = Color(0xFFE0F1E9), loss = Color(0xFFA3344E),
        warning = Color(0xFF765017), warningContainer = Color(0xFFFFF0D9),
        chartLine = Color(0xFF5155AE), chartGrid = Color(0xFFE7E9F3),
        candleUp = Color(0xFF287561), candleDown = Color(0xFFA34058),
        stocks = Color(0xFF484AA5), funds = Color(0xFF8792E6), crypto = Color(0xFFC2CAF0),
    )
    val DarkData = DataColors(
        gain = Color(0xFF9CD7BA), gainContainer = Color(0xFF203B34), loss = Color(0xFFF5A6B4),
        warning = Color(0xFFF4D695), warningContainer = Color(0xFF3B3023),
        chartLine = Color(0xFFA9B2FF), chartGrid = Color(0xFF343956),
        candleUp = Color(0xFF71BC9D), candleDown = Color(0xFFE48A9D),
        stocks = Color(0xFF858AF0), funds = Color(0xFFA7B2FC), crypto = Color(0xFFD5D9FF),
    )
    val Hero = Color(0xFF292C67)
    val PortfolioValue = TextStyle(fontSize = 40.sp, fontFeatureSettings = "tnum")
    val QuoteValue = TextStyle(fontSize = 36.sp, fontFeatureSettings = "tnum")
}

data class DataColors(
    val gain: Color,
    val gainContainer: Color,
    val loss: Color,
    val warning: Color,
    val warningContainer: Color,
    val chartLine: Color,
    val chartGrid: Color,
    val candleUp: Color,
    val candleDown: Color,
    val stocks: Color,
    val funds: Color,
    val crypto: Color,
)
