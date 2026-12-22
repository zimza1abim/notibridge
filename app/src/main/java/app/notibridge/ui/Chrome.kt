package app.notibridge.ui

import android.app.Activity
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.notibridge.R
import app.notibridge.theme.LocalNbColors
import app.notibridge.theme.NbRadius
import app.notibridge.theme.NbSpacing
import kotlin.math.cos
import kotlin.math.sin

object MotionTokens {
    const val FADE = 120
    const val ENTER = 220
    const val EXIT = 160
    val enterEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val exitEasing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}

sealed interface Screen {
    data object Onboarding : Screen
    data object Home : Screen
    data object Activity : Screen
    data class ActivityDetail(val id: String) : Screen
    data object Apps : Screen
    data object Rules : Screen
    data class RuleEdit(val id: String?) : Screen
    data object Destinations : Screen
    data class DestinationEdit(val id: String?) : Screen
    data object Settings : Screen
    data object Diagnostics : Screen
    data object License : Screen

    /**
     * FLAG_SECURE policy: protect every screen that can display notification bodies
     * or webhook URLs / API keys / secret headers.
     */
    fun requiresSecureFlag(): Boolean = when (this) {
        Activity,
        is ActivityDetail,
        is RuleEdit,
        Destinations,
        is DestinationEdit,
        Onboarding,
        -> true
        Home,
        Apps,
        Rules,
        Settings,
        Diagnostics,
        License,
        -> false
    }

    fun encode(): String = when (this) {
        Onboarding -> "onboarding"
        Home -> "home"
        Activity -> "activity"
        is ActivityDetail -> "activity_detail:$id"
        Apps -> "apps"
        Rules -> "rules"
        is RuleEdit -> "rule_edit:${id.orEmpty()}"
        Destinations -> "destinations"
        is DestinationEdit -> "destination_edit:${id.orEmpty()}"
        Settings -> "settings"
        Diagnostics -> "diagnostics"
        License -> "license"
    }

    companion object {
        fun decode(raw: String): Screen = when {
            raw == "onboarding" -> Onboarding
            raw == "home" -> Home
            raw == "activity" -> Activity
            raw.startsWith("activity_detail:") -> ActivityDetail(raw.removePrefix("activity_detail:"))
            raw == "apps" -> Apps
            raw == "rules" -> Rules
            raw.startsWith("rule_edit:") -> RuleEdit(raw.removePrefix("rule_edit:").ifEmpty { null })
            raw == "destinations" -> Destinations
            raw.startsWith("destination_edit:") -> DestinationEdit(raw.removePrefix("destination_edit:").ifEmpty { null })
            raw == "settings" -> Settings
            raw == "diagnostics" -> Diagnostics
            raw == "license" -> License
            else -> Home
        }
    }
}

val ScreenStackSaver: Saver<SnapshotStateList<Screen>, Any> = listSaver(
    save = { stateList -> stateList.map { it.encode() } },
    restore = { saved ->
        val decoded = saved.map { Screen.decode(it) }
        mutableStateListOf<Screen>().apply {
            if (decoded.isEmpty()) add(Screen.Home) else addAll(decoded)
        }
    },
)

@Composable
fun SecureFlag(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose { }
    }
}


/** Horizontal inset applied by rows placed inside an [NbGroup]. Zero outside a group. */
val LocalGroupInset = staticCompositionLocalOf { 0.dp }

/** True while the current screen is a bottom-bar destination: the top bar drops its back button. */
val LocalTabRoot = staticCompositionLocalOf { false }

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

@Composable
fun LineFlower(modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val colors = LocalNbColors.current
    val strokeColor = if (colors.dark) colors.yellow else colors.ink
    Canvas(modifier.size(size)) {
        val stroke = Stroke(width = (size.value / 27.5f).dp.toPx(), cap = StrokeCap.Round)
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val orbit = this.size.minDimension * 0.22f
        if (!colors.dark) {
            drawCircle(colors.yellow, this.size.minDimension * 0.42f, center)
        }
        drawCircle(strokeColor, this.size.minDimension * 0.12f, center, style = stroke)
        val petals = floatArrayOf(0.155f, 0.14f, 0.17f, 0.135f, 0.16f)
        petals.forEachIndexed { index, radius ->
            val angle = Math.toRadians(-90.0 + index * 72.0)
            val at = Offset(
                center.x + (cos(angle) * orbit).toFloat(),
                center.y + (sin(angle) * orbit).toFloat(),
            )
            drawCircle(strokeColor, this.size.minDimension * radius, at, style = stroke)
        }
    }
}

@Composable
fun NbTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = LocalNbColors.current
    if (LocalTabRoot.current) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = NbSpacing.xl, bottom = NbSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (trailing != null) trailing()
        }
        return
    }
    val backLabel = stringResource(R.string.back)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = NbSpacing.md, bottom = NbSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(44.dp),
            colors = IconButtonDefaults.iconButtonColors(containerColor = colors.elevated, contentColor = colors.ink),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = backLabel,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = NbSpacing.md)
                .semantics { heading() },
        )
        if (trailing != null) trailing()
    }
}

private val PillShape = RoundedCornerShape(percent = 50)

@Composable
fun NbButton(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val colors = LocalNbColors.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = PillShape,
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (accent) colors.yellow else colors.ink,
            contentColor = if (accent) colors.onAccent else colors.paper,
            disabledContainerColor = colors.subtle,
            disabledContentColor = colors.disabled,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(NbSpacing.sm))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Tonal secondary button. Kept under its old name so every call site picks up the new look. */
@Composable
fun NbOutlinedButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val colors = LocalNbColors.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = PillShape,
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) colors.dangerSoft else colors.subtle,
            contentColor = if (danger) colors.danger else colors.ink,
            disabledContainerColor = colors.subtle,
            disabledContentColor = colors.disabled,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(NbSpacing.sm))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BackLink(onClick: () -> Unit) {
    val colors = LocalNbColors.current
    val backLabel = stringResource(R.string.back)
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = backLabel, onClick = onClick)
            .padding(vertical = NbSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(NbSpacing.xs))
        Text(
            text = backLabel,
            style = MaterialTheme.typography.labelLarge,
            color = colors.ink,
        )
    }
}

@Composable
fun NbSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, onAccentSurface: Boolean = false) {
    val colors = LocalNbColors.current
    val view = LocalView.current
    Switch(
        checked = checked,
        onCheckedChange = if (onCheckedChange != null) {
            { next ->
                if (next) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onCheckedChange(next)
            }
        } else {
            null
        },
        colors = SwitchDefaults.colors(
            checkedTrackColor = if (onAccentSurface) colors.onAccent else colors.yellow,
            checkedThumbColor = if (onAccentSurface) colors.yellow else colors.onAccent,
            checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = colors.subtle,
            uncheckedThumbColor = colors.control,
            uncheckedBorderColor = Color.Transparent,
        ),
    )
}

@Composable
fun NbSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val colors = LocalNbColors.current
    val view = LocalView.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = { next ->
                    if (next) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onCheckedChange(next)
                },
            )
            .padding(horizontal = LocalGroupInset.current, vertical = NbSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = NbSpacing.md)) {
            Text(title, color = colors.ink, style = MaterialTheme.typography.bodyLarge)
            if (!detail.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(detail, color = colors.ink3, style = MaterialTheme.typography.labelSmall)
            }
        }
        NbSwitch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun nbFieldColors() = LocalNbColors.current.let { colors ->
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.focus,
        unfocusedBorderColor = colors.hairline,
        focusedTextColor = colors.ink,
        unfocusedTextColor = colors.ink,
        cursorColor = colors.ink,
        focusedLabelColor = colors.ink2,
        unfocusedLabelColor = colors.ink3,
        focusedContainerColor = colors.elevated,
        unfocusedContainerColor = colors.elevated,
    )
}

@Composable
fun NbField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    secret: Boolean = false,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
    supportingText: String? = null,
) {
    val colors = LocalNbColors.current
    var visible by remember(secret) { mutableStateOf(!secret) }
    val showLabel = stringResource(R.string.action_show)
    val hideLabel = stringResource(R.string.action_hide)
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = singleLine,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (secret) {
            {
                TextButton(
                    onClick = { visible = !visible },
                ) {
                    Text(
                        text = if (visible) hideLabel else showLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.ink2,
                    )
                }
            }
        } else {
            null
        },
        supportingText = if (!supportingText.isNullOrBlank()) {
            { Text(supportingText, style = MaterialTheme.typography.labelSmall, color = colors.ink3) }
        } else {
            null
        },
        textStyle = MaterialTheme.typography.bodyLarge,
        shape = RoundedCornerShape(NbRadius.md),
        colors = nbFieldColors(),
    )
}

@Composable
fun NbDivider(modifier: Modifier = Modifier) {
    val colors = LocalNbColors.current
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = LocalGroupInset.current)
            .height(1.dp)
            .background(colors.hairline),
    )
}

enum class Tone { Neutral, Success, Accent, Danger }

@Composable
private fun toneColors(tone: Tone): Triple<Color, Color, Color> {
    val colors = LocalNbColors.current
    return when (tone) {
        Tone.Neutral -> Triple(colors.subtle, colors.ink2, colors.control)
        Tone.Success -> Triple(colors.mintSoft, if (colors.dark) colors.mint else Color(0xFF1E6B50), if (colors.dark) colors.mint else Color(0xFF2E8B67))
        Tone.Accent -> Triple(colors.yellow, colors.onAccent, colors.onAccent)
        Tone.Danger -> Triple(colors.dangerSoft, colors.danger, colors.danger)
    }
}

/** Small pill with a status dot. */
@Composable
fun NbChip(text: String, tone: Tone, modifier: Modifier = Modifier, dot: Boolean = true) {
    val (bg, fg, dotColor) = toneColors(tone)
    Row(
        modifier = modifier
            .clip(PillShape)
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
fun NbStatusPill(
    text: String,
    active: Boolean,
    danger: Boolean = false,
    modifier: Modifier = Modifier,
) {
    NbChip(
        text = text,
        tone = when {
            danger -> Tone.Danger
            active -> Tone.Success
            else -> Tone.Neutral
        },
        modifier = modifier,
    )
}

/** Rounded surface for grouped content. */
@Composable
fun NbCard(
    modifier: Modifier = Modifier,
    color: Color = LocalNbColors.current.elevated,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    contentPadding: PaddingValues = PaddingValues(NbSpacing.cardPadding),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(NbRadius.lg)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(color, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(contentPadding),
        content = content,
    )
}

/** Card that hosts list rows. Rows read [LocalGroupInset] so their ripple spans the card edge to edge. */
@Composable
fun NbGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    NbCard(modifier = modifier, contentPadding = PaddingValues(vertical = NbSpacing.xs)) {
        CompositionLocalProvider(LocalGroupInset provides NbSpacing.cardPadding) {
            content()
        }
    }
}

@Composable
fun NbIconBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = LocalNbColors.current.ink,
    background: Color = LocalNbColors.current.subtle,
    size: Dp = 40.dp,
) {
    Box(
        modifier.size(size).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

/** Letter avatar with a stable soft color per label. */
@Composable
fun NbAvatar(label: String, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val colors = LocalNbColors.current
    val palette = listOf(colors.yellowSoft, colors.mintSoft, colors.subtle, colors.dangerSoft)
    val bg = palette[(label.hashCode() and Int.MAX_VALUE) % palette.size]
    Box(
        modifier.size(size).clip(CircleShape).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label.trim().take(1).uppercase().ifEmpty { "·" },
            style = MaterialTheme.typography.labelLarge,
            color = colors.ink,
        )
    }
}

/** Three-segment onboarding progress. */
@Composable
fun OnboardingProgress(step: Int, modifier: Modifier = Modifier, total: Int = 3) {
    val colors = LocalNbColors.current
    val label = stringResource(R.string.onboard_step, step)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(total) { index ->
                val fill by animateColorAsState(
                    if (index < step) (if (colors.dark) colors.yellow else colors.ink) else colors.subtle,
                    label = "progress",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(PillShape)
                        .background(fill),
                )
            }
        }
        Spacer(Modifier.height(NbSpacing.sm))
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.ink3)
    }
}

/**
 * Notification → webhook illustration. When [flowing] the dots travel along the bridge;
 * when [broken] the bridge turns red and stops.
 */
@Composable
fun BridgeGraphic(
    flowing: Boolean,
    broken: Boolean,
    modifier: Modifier = Modifier,
    onSurface: Color = LocalNbColors.current.ink,
    nodeBackground: Color = LocalNbColors.current.subtle,
) {
    val colors = LocalNbColors.current
    val reduceMotion = rememberReduceMotion()
    val animate = flowing && !broken && !reduceMotion
    val phase = if (animate) {
        val transition = rememberInfiniteTransition(label = "bridge")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
            label = "phase",
        ).value
    } else {
        0.5f
    }
    val lineColor = when {
        broken -> colors.danger
        flowing -> onSurface
        else -> onSurface.copy(alpha = 0.35f)
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        NbIconBadge(Icons.Filled.Notifications, tint = onSurface, background = nodeBackground, size = 44.dp)
        Canvas(
            Modifier
                .weight(1f)
                .height(20.dp)
                .padding(horizontal = NbSpacing.sm),
        ) {
            val y = size.height / 2f
            drawLine(
                color = lineColor.copy(alpha = if (broken) 0.8f else 0.35f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())),
            )
            if (broken) {
                val cx = size.width / 2f
                val r = 5.dp.toPx()
                drawLine(colors.danger, Offset(cx - r, y - r), Offset(cx + r, y + r), 2.5.dp.toPx(), StrokeCap.Round)
                drawLine(colors.danger, Offset(cx - r, y + r), Offset(cx + r, y - r), 2.5.dp.toPx(), StrokeCap.Round)
            } else if (flowing) {
                for (i in 0 until 3) {
                    val t = (phase + i / 3f) % 1f
                    val alpha = (1f - kotlin.math.abs(t - 0.5f) * 2f).coerceIn(0.15f, 1f)
                    drawCircle(lineColor.copy(alpha = alpha), 4.dp.toPx(), Offset(size.width * t, y))
                }
            }
        }
        NbIconBadge(Icons.AutoMirrored.Filled.Send, tint = onSurface, background = nodeBackground, size = 44.dp)
    }
}

enum class Tab { Home, Activity, Apps, Settings }

fun Screen.tab(): Tab? = when (this) {
    Screen.Home -> Tab.Home
    Screen.Activity -> Tab.Activity
    Screen.Apps -> Tab.Apps
    Screen.Settings -> Tab.Settings
    else -> null
}

@Composable
fun NbBottomBar(selected: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalNbColors.current
    val items = listOf(
        Triple(Tab.Home, Icons.Filled.Home, stringResource(R.string.nav_home)),
        Triple(Tab.Activity, Icons.AutoMirrored.Filled.List, stringResource(R.string.nav_log)),
        Triple(Tab.Apps, Icons.Filled.Notifications, stringResource(R.string.nav_apps)),
        Triple(Tab.Settings, Icons.Filled.Settings, stringResource(R.string.nav_settings)),
    )
    Column(modifier.fillMaxWidth().background(colors.paper)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(horizontal = NbSpacing.sm, vertical = NbSpacing.sm),
        ) {
            items.forEach { (tab, icon, label) ->
                val isSelected = tab == selected
                val pill by animateColorAsState(
                    if (isSelected) colors.yellow else Color.Transparent,
                    label = "tab",
                )
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(NbRadius.md))
                        .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(tab) })
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .clip(PillShape)
                            .background(pill)
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            icon,
                            contentDescription = null,
                            tint = if (isSelected) colors.onAccent else colors.ink3,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (isSelected) colors.ink else colors.ink3,
                    )
                }
            }
        }
    }
}

@Composable
fun <T> NbSegmentedSelector(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNbColors.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(PillShape)
            .background(colors.subtle)
            .selectableGroup()
            .padding(4.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            val bg by animateColorAsState(if (isSelected) colors.yellow else Color.Transparent, label = "segment")
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(PillShape)
                    .background(bg)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(value) })
                    .padding(horizontal = NbSpacing.sm),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isSelected) colors.onAccent else colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> NbDropdownField(
    label: String,
    options: List<Pair<T, String>>,
    selectedLabel: String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNbColors.current
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            textStyle = MaterialTheme.typography.bodyLarge,
            shape = RoundedCornerShape(NbRadius.md),
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
            colors = nbFieldColors(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = colors.elevated,
            shape = RoundedCornerShape(NbRadius.md),
        ) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text, color = colors.ink, style = MaterialTheme.typography.bodyLarge) },
                    onClick = {
                        onSelect(value)
                        expanded = false
                    },
                )
            }
        }
    }
}

data class RadioOption<T>(
    val value: T,
    val title: String,
    val detail: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> NbRadioSheetPicker(
    title: String,
    options: List<RadioOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalNbColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.elevated,
        contentColor = colors.ink,
        shape = RoundedCornerShape(topStart = NbRadius.xl, topEnd = NbRadius.xl),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = NbSpacing.screenHorizontal, vertical = NbSpacing.sm)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = colors.ink)
            Spacer(Modifier.height(NbSpacing.lg))
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { option ->
                    val isSelected = option.value == selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(NbRadius.md))
                            .background(if (isSelected) colors.yellowSoft else colors.subtle)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = {
                                    onSelect(option.value)
                                    onDismiss()
                                },
                            )
                            .padding(horizontal = NbSpacing.lg, vertical = NbSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                option.title,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = colors.ink,
                            )
                            if (!option.detail.isNullOrBlank()) {
                                Text(option.detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
                            }
                        }
                        RadioButton(
                            selected = isSelected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = colors.ink,
                                unselectedColor = colors.control,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(NbSpacing.xl))
        }
    }
}

@Composable
fun NbConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = true,
) {
    val colors = LocalNbColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.elevated,
        titleContentColor = colors.ink,
        textContentColor = colors.ink2,
        shape = RoundedCornerShape(NbRadius.xl),
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(body, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirmLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (destructive) colors.danger else colors.ink,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.action_cancel),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.ink2,
                )
            }
        },
    )
}

@Composable
fun SectionLabel(text: String) {
    val colors = LocalNbColors.current
    Text(
        text,
        modifier = Modifier.padding(start = NbSpacing.xs, top = NbSpacing.xl, bottom = NbSpacing.sm),
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = colors.ink3,
    )
}

@Composable
fun HelpLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = LocalNbColors.current.ink2)
}

@Composable
fun ChoiceRow(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Row(
        Modifier
            .padding(vertical = 3.dp)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(NbRadius.md))
            .background(if (selected) colors.yellowSoft else colors.elevated)
            .border(
                BorderStroke(1.dp, if (selected) (if (colors.dark) colors.yellow.copy(alpha = 0.5f) else colors.ink) else colors.hairline),
                RoundedCornerShape(NbRadius.md),
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = NbSpacing.lg, vertical = NbSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = NbSpacing.sm)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = colors.ink,
            )
            Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
        }
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = colors.ink,
                unselectedColor = colors.control,
            ),
        )
    }
}

@Composable
fun SettingRow(
    title: String,
    value: String,
    icon: ImageVector? = null,
    valueColor: Color? = null,
    onClick: () -> Unit,
) {
    val colors = LocalNbColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(role = Role.Button, onClickLabel = title, onClick = onClick)
            .padding(horizontal = LocalGroupInset.current, vertical = NbSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            NbIconBadge(icon, size = 36.dp)
            Spacer(Modifier.width(NbSpacing.md))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            if (value.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(value, style = MaterialTheme.typography.labelSmall, color = valueColor ?: colors.ink3)
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.ink3,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun TextLink(text: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = if (danger) colors.danger else colors.ink,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(NbRadius.sm))
            .clickable(role = Role.Button, onClickLabel = text, onClick = onClick)
            .padding(vertical = NbSpacing.md, horizontal = NbSpacing.xs),
    )
}

@Composable
fun SearchLine(value: String, onValue: (String) -> Unit, hint: String) {
    val colors = LocalNbColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = NbSpacing.sm)
            .clip(PillShape)
            .background(colors.elevated)
            .border(1.dp, colors.hairline, PillShape)
            .padding(horizontal = NbSpacing.lg, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = colors.ink3, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(NbSpacing.md))
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink),
            cursorBrush = SolidColor(colors.ink),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(hint, style = MaterialTheme.typography.bodyLarge, color = colors.ink3)
                }
                inner()
            },
        )
    }
}
