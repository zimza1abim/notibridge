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
    val paperDark = Color(0xFF0D0E11)
    val paperLight = Color(0xFFF3F2EE)
    val elevatedDark = Color(0xFF17191E)
    val elevatedLight = Color(0xFFFFFFFF)
    val subtleDark = Color(0xFF22252C)
    val subtleLight = Color(0xFFE9E7E1)
    val hairlineDark = Color(0xFF2B2E36)
    val hairlineLight = Color(0xFFE2DFD7)
    val controlDark = Color(0xFF6B6F79)
    val controlLight = Color(0xFF8C887E)
    val inkDark = Color(0xFFF3F2EE)
    val inkLight = Color(0xFF15161A)
    val ink2Dark = Color(0xFFB0B2B9)
    val ink2Light = Color(0xFF55565C)
    val ink3Dark = Color(0xFF8D909A)
    val ink3Light = Color(0xFF6B6C72)
    val disabledDark = Color(0xFF51545C)
    val disabledLight = Color(0xFF9C9A93)
    val yellow = Color(0xFFF3E27A)
    val mint = Color(0xFFA8E6CF)
    val onAccentDark = Color(0xFF15161A)
    val onAccentLight = Color(0xFF15161A)
    val dangerDark = Color(0xFFF2877D)
    val dangerLight = Color(0xFFB4403A)
    val dangerSoftDark = Color(0xFF3A1F1F)
    val dangerSoftLight = Color(0xFFFBE4E1)
    val mintSoftDark = Color(0xFF173029)
    val mintSoftLight = Color(0xFFDDF4EA)
    val yellowSoftDark = Color(0xFF34301A)
    val yellowSoftLight = Color(0xFFFBF3C8)
    val focusDark = Color(0xFFF3E27A)
    val focusLight = Color(0xFF15161A)
    val accentBorderLight = Color(0x00000000)
}

/** Corner radii. Large soft surfaces, pill controls. */
object NbRadius {
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 28.dp
}

object NbSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val screenHorizontal = 20.dp
    val cardPadding = 20.dp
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
    val dangerSoft: Color,
    val mintSoft: Color,
    val yellowSoft: Color,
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
    dangerSoft = NbTokens.dangerSoftDark,
    mintSoft = NbTokens.mintSoftDark,
    yellowSoft = NbTokens.yellowSoftDark,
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
    dangerSoft = NbTokens.dangerSoftLight,
    mintSoft = NbTokens.mintSoftLight,
    yellowSoft = NbTokens.yellowSoftLight,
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
        fontSize = 40.sp,
        lineHeight = 46.sp,
        letterSpacing = (-0.02).em,
    )
    val title = TextStyle(
        fontFamily = Pretendard,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.01).em,
    )
    val headline = TextStyle(
        fontFamily = Pretendard,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.02).em,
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
        headlineLarge = headline,
        headlineMedium = headline.copy(fontSize = 26.sp, lineHeight = 32.sp),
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
    fontWeight = FontWeight.ExtraBold,
    fontSize = 30.sp,
    lineHeight = 34.sp,
    letterSpacing = (-0.02).em,
)

private val NbShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(NbRadius.sm),
    medium = RoundedCornerShape(NbRadius.md),
    large = RoundedCornerShape(NbRadius.lg),
    extraLarge = RoundedCornerShape(NbRadius.xl),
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
