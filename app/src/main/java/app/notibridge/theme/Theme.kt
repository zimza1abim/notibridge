package app.notibridge.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.notibridge.R

/**
 * Visual tokens. Screens read [LocalNbColors] so a later spec can swap values here.
 * Accent yellow and mint are not Material primary. Primary stays an inverted ink surface.
 */
object NbTokens {
    val paperDark = Color(0xFF0B0B0B)
    val paperLight = Color(0xFFF6F3EC)
    val elevatedDark = Color(0xFF141414)
    val elevatedLight = Color(0xFFFFFFFF)
    val subtleDark = Color(0xFF1A1A1A)
    val subtleLight = Color(0xFFEDE9E0)
    val hairlineDark = Color(0xFF2A2A2A)
    val hairlineLight = Color(0xFFD8D3C8)
    val controlDark = Color(0xFF6A6A6A)
    val controlLight = Color(0xFF7A766C)
    val inkDark = Color(0xFFF4F1EA)
    val inkLight = Color(0xFF161616)
    val ink2Dark = Color(0xFFA8A59C)
    val ink2Light = Color(0xFF5C5A55)
    val ink3Dark = Color(0xFF8C8982)
    val ink3Light = Color(0xFF64625C)
    val disabledDark = Color(0xFF55534E)
    val disabledLight = Color(0xFF8A877F)
    val yellow = Color(0xFFF3E27A)
    val mint = Color(0xFFA8E6CF)
    val onAccentDark = Color(0xFF0B0B0B)
    val onAccentLight = Color(0xFF161616)
    val dangerDark = Color(0xFFE07A7A)
    val dangerLight = Color(0xFFA43F3F)
    val focusDark = Color(0xFFF3E27A)
    val focusLight = Color(0xFF161616)
    val accentBorderLight = Color(0xFF161616)
}

object NbSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val screenHorizontal = 24.dp
}

@Immutable
data class NbColors(
    val paper: Color,
    val elevated: Color,
    val subtle: Color,
    val hairline: Color,
    val control: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val disabled: Color,
    val yellow: Color,
    val mint: Color,
    val onAccent: Color,
    val accentBorder: Color,
    val danger: Color,
    val focus: Color,
    val dark: Boolean,
)

fun darkNbColors() = NbColors(
    paper = NbTokens.paperDark,
    elevated = NbTokens.elevatedDark,
    subtle = NbTokens.subtleDark,
    hairline = NbTokens.hairlineDark,
    control = NbTokens.controlDark,
    ink = NbTokens.inkDark,
    ink2 = NbTokens.ink2Dark,
    ink3 = NbTokens.ink3Dark,
    disabled = NbTokens.disabledDark,
    yellow = NbTokens.yellow,
    mint = NbTokens.mint,
    onAccent = NbTokens.onAccentDark,
    accentBorder = NbTokens.yellow,
    danger = NbTokens.dangerDark,
    focus = NbTokens.focusDark,
    dark = true,
)

fun lightNbColors() = NbColors(
    paper = NbTokens.paperLight,
    elevated = NbTokens.elevatedLight,
    subtle = NbTokens.subtleLight,
    hairline = NbTokens.hairlineLight,
    control = NbTokens.controlLight,
    ink = NbTokens.inkLight,
    ink2 = NbTokens.ink2Light,
    ink3 = NbTokens.ink3Light,
    disabled = NbTokens.disabledLight,
    yellow = NbTokens.yellow,
    mint = NbTokens.mint,
    onAccent = NbTokens.onAccentLight,
    accentBorder = NbTokens.accentBorderLight,
    danger = NbTokens.dangerLight,
    focus = NbTokens.focusLight,
    dark = false,
)

val LocalNbColors = staticCompositionLocalOf { darkNbColors() }

private val Pretendard = FontFamily(
    Font(R.font.pretendard_regular, FontWeight.Normal),
    Font(R.font.pretendard_medium, FontWeight.Medium),
    Font(R.font.pretendard_semibold, FontWeight.SemiBold),
    Font(R.font.pretendard_bold, FontWeight.Bold),
    Font(R.font.pretendard_extrabold, FontWeight.ExtraBold),
)

fun nbTypography(): Typography {
    val display = TextStyle(
        fontFamily = Pretendard,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 48.sp,
        lineHeight = 50.4.sp,
        letterSpacing = 0.em,
    )
    val title = TextStyle(
        fontFamily = Pretendard,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    )
    val body = TextStyle(
        fontFamily = Pretendard,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    )
    val label = TextStyle(
        fontFamily = Pretendard,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )
    val caption = TextStyle(
        fontFamily = Pretendard,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
    return Typography(
        displayLarge = display,
        displayMedium = display,
        headlineLarge = title,
        titleLarge = title,
        titleMedium = body.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = body,
        bodyMedium = body,
        labelLarge = TextStyle(
            fontFamily = Pretendard,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            lineHeight = 20.sp,
        ),
        labelMedium = label,
        labelSmall = caption,
        bodySmall = caption,
    )
}

/** Home figures. Larger than title, smaller than display, so the three counts match the mock. */
val MetricStyle = TextStyle(
    fontFamily = Pretendard,
    fontWeight = FontWeight.Bold,
    fontSize = 32.sp,
    lineHeight = 36.sp,
)

private val NbShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(4.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

private fun materialScheme(colors: NbColors): ColorScheme {
    val base = if (colors.dark) {
        darkColorScheme()
    } else {
        lightColorScheme()
    }
    return base.copy(
        primary = colors.ink,
        onPrimary = colors.paper,
        primaryContainer = colors.elevated,
        onPrimaryContainer = colors.ink,
        secondary = colors.ink2,
        onSecondary = colors.paper,
        background = colors.paper,
        onBackground = colors.ink,
        surface = colors.paper,
        onSurface = colors.ink,
        surfaceVariant = colors.subtle,
        onSurfaceVariant = colors.ink2,
        surfaceContainer = colors.elevated,
        surfaceContainerHigh = colors.subtle,
        outline = colors.control,
        outlineVariant = colors.hairline,
        error = colors.danger,
        onError = colors.paper,
    )
}

@Composable
fun NotiTheme(
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = if (dark) darkNbColors() else lightNbColors()
    androidx.compose.runtime.CompositionLocalProvider(LocalNbColors provides colors) {
        MaterialTheme(
            colorScheme = materialScheme(colors),
            typography = nbTypography(),
            shapes = NbShapes,
            content = content,
        )
    }
}
