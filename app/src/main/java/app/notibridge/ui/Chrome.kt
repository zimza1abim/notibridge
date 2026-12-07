package app.notibridge.ui

import android.app.Activity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.notibridge.R
import app.notibridge.theme.LocalNbColors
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

@Composable
fun LineFlower(modifier: Modifier = Modifier) {
    val colors = LocalNbColors.current
    val strokeColor = if (colors.dark) colors.yellow else colors.ink
    Canvas(modifier.size(44.dp)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val center = Offset(size.width / 2f, size.height / 2f)
        val orbit = size.minDimension * 0.22f
        if (!colors.dark) {
            drawCircle(colors.yellow, size.minDimension * 0.42f, center)
        }
        drawCircle(strokeColor, size.minDimension * 0.12f, center, style = stroke)
        val petals = floatArrayOf(0.155f, 0.14f, 0.17f, 0.135f, 0.16f)
        petals.forEachIndexed { index, radius ->
            val angle = Math.toRadians(-90.0 + index * 72.0)
            val at = Offset(
                center.x + (cos(angle) * orbit).toFloat(),
                center.y + (sin(angle) * orbit).toFloat(),
            )
            drawCircle(strokeColor, size.minDimension * radius, at, style = stroke)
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
    val backLabel = stringResource(R.string.back)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = NbSpacing.sm, bottom = NbSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = backLabel,
                tint = colors.ink,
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
                .padding(start = NbSpacing.xs),
        )
        if (trailing != null) trailing()
    }
}

@Composable
fun NbButton(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalNbColors.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(4.dp),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        border = if (accent && !colors.dark) BorderStroke(1.5.dp, colors.accentBorder) else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (accent) colors.yellow else colors.ink,
            contentColor = if (accent) colors.onAccent else colors.paper,
            disabledContainerColor = colors.subtle,
            disabledContentColor = colors.disabled,
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun NbOutlinedButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalNbColors.current
    val tint = if (danger) colors.danger else colors.ink
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, if (enabled) tint else colors.disabled),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = tint,
            disabledContentColor = colors.disabled,
        ),
    ) {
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
fun NbSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?) {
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
            checkedTrackColor = colors.yellow,
            checkedThumbColor = colors.onAccent,
            checkedBorderColor = colors.accentBorder,
            uncheckedTrackColor = Color.Transparent,
            uncheckedThumbColor = colors.ink2,
            uncheckedBorderColor = colors.control,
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
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = { next ->
                    if (next) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onCheckedChange(next)
                },
            )
            .padding(vertical = NbSpacing.md),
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
fun NbField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    secret: Boolean = false,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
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
        shape = RoundedCornerShape(4.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.focus,
            unfocusedBorderColor = colors.control,
            focusedTextColor = colors.ink,
            unfocusedTextColor = colors.ink,
            cursorColor = colors.ink,
            focusedLabelColor = colors.ink2,
            unfocusedLabelColor = colors.ink3,
            focusedContainerColor = colors.elevated,
            unfocusedContainerColor = colors.elevated,
        ),
    )
}

@Composable
fun NbDivider(modifier: Modifier = Modifier) {
    val colors = LocalNbColors.current
    Box(modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
}

@Composable
fun NbStatusPill(
    text: String,
    active: Boolean,
    danger: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNbColors.current
    val bg = when {
        danger -> colors.danger
        active -> colors.yellow
        else -> colors.subtle
    }
    val fg = when {
        danger -> colors.paper
        active -> colors.onAccent
        else -> colors.ink2
    }
    val border = when {
        active && !colors.dark -> BorderStroke(1.5.dp, colors.accentBorder)
        !active && !danger -> BorderStroke(1.dp, colors.hairline)
        else -> null
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(6.dp),
        border = border,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = NbSpacing.md, vertical = NbSpacing.xs),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> NbSegmentedSelector(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNbColors.current
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            val isSelected = value == selected
            SegmentedButton(
                selected = isSelected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size, baseShape = RoundedCornerShape(4.dp)),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = colors.yellow,
                    activeContentColor = colors.onAccent,
                    activeBorderColor = colors.accentBorder,
                    inactiveContainerColor = colors.elevated,
                    inactiveContentColor = colors.ink2,
                    inactiveBorderColor = colors.control,
                ),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            shape = RoundedCornerShape(4.dp),
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.focus,
                unfocusedBorderColor = colors.control,
                focusedTextColor = colors.ink,
                unfocusedTextColor = colors.ink,
                focusedLabelColor = colors.ink2,
                unfocusedLabelColor = colors.ink3,
                focusedContainerColor = colors.elevated,
                unfocusedContainerColor = colors.elevated,
            ),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = colors.elevated,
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
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = NbSpacing.screenHorizontal, vertical = NbSpacing.sm)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = colors.ink)
            Spacer(Modifier.height(NbSpacing.md))
            options.forEachIndexed { index, option ->
                val isSelected = option.value == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = {
                                onSelect(option.value)
                                onDismiss()
                            },
                        )
                        .padding(vertical = NbSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = null,
                        colors = RadioButtonDefaults.colors(
                            selectedColor = if (colors.dark) colors.yellow else colors.ink,
                            unselectedColor = colors.control,
                        ),
                    )
                    Spacer(Modifier.width(NbSpacing.md))
                    Column(Modifier.weight(1f)) {
                        Text(option.title, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
                        if (!option.detail.isNullOrBlank()) {
                            Text(option.detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
                        }
                    }
                }
                if (index != options.lastIndex) NbDivider()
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
        modifier = Modifier.padding(top = NbSpacing.xl, bottom = NbSpacing.sm),
        style = MaterialTheme.typography.labelMedium,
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
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = NbSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = if (colors.dark) colors.yellow else colors.ink,
                unselectedColor = colors.control,
            ),
        )
        Spacer(Modifier.width(NbSpacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = if (selected) colors.ink else colors.ink2,
            )
            Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
        }
    }
}

@Composable
fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClickLabel = title, onClick = onClick)
            .padding(vertical = NbSpacing.md),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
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
            .clickable(role = Role.Button, onClickLabel = text, onClick = onClick)
            .padding(vertical = NbSpacing.md),
    )
}

@Composable
fun SearchLine(value: String, onValue: (String) -> Unit, hint: String) {
    val colors = LocalNbColors.current
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink),
        cursorBrush = SolidColor(colors.ink),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = NbSpacing.sm)
            .border(1.dp, colors.control, RoundedCornerShape(4.dp))
            .background(colors.elevated, RoundedCornerShape(4.dp))
            .padding(horizontal = NbSpacing.md, vertical = 14.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(hint, style = MaterialTheme.typography.bodyLarge, color = colors.ink3)
            }
            inner()
        },
    )
}
