package app.notibridge.ui

import android.app.Activity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.notibridge.R
import app.notibridge.theme.LocalNbColors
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
}

@Composable
fun SecureFlag(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        val window = (view.context as Activity).window
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { }
    }
}

@Composable
fun LineFlower(modifier: Modifier = Modifier) {
    val color = LocalNbColors.current.yellow
    Canvas(modifier.size(44.dp)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val center = Offset(size.width / 2f, size.height / 2f)
        val orbit = size.minDimension * 0.22f
        drawCircle(color, size.minDimension * 0.12f, center, style = stroke)
        val petals = floatArrayOf(0.155f, 0.14f, 0.17f, 0.135f, 0.16f)
        petals.forEachIndexed { index, radius ->
            val angle = Math.toRadians(-90.0 + index * 72.0)
            val at = Offset(
                center.x + (cos(angle) * orbit).toFloat(),
                center.y + (sin(angle) * orbit).toFloat(),
            )
            drawCircle(color, size.minDimension * radius, at, style = stroke)
        }
    }
}

@Composable
fun NbButton(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalNbColors.current
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(4.dp),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (accent) colors.yellow else colors.ink,
            contentColor = if (accent) colors.onAccent else colors.paper,
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BackLink(onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Text(
        text = stringResource(R.string.back),
        style = MaterialTheme.typography.labelLarge,
        color = colors.ink,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp)
            .heightIn(min = 48.dp),
    )
}

@Composable
fun NbSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = LocalNbColors.current
    val view = LocalView.current
    Switch(
        checked = checked,
        onCheckedChange = { next ->
            if (next) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onCheckedChange(next)
        },
        colors = SwitchDefaults.colors(
            checkedTrackColor = colors.yellow,
            checkedThumbColor = colors.onAccent,
            checkedBorderColor = colors.yellow,
            uncheckedTrackColor = Color.Transparent,
            uncheckedThumbColor = colors.ink2,
            uncheckedBorderColor = colors.control,
        ),
    )
}

@Composable
fun NbField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    secret: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNbColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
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
fun Hairline() {
    val color = LocalNbColors.current.hairline
    androidx.compose.foundation.layout.Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .heightIn(min = 1.dp)
            .drawBehind {
                drawLine(color, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
            },
    )
}

@Composable
fun SectionLabel(text: String) {
    val colors = LocalNbColors.current
    Text(
        text,
        modifier = Modifier.padding(top = 22.dp, bottom = 6.dp),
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
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) colors.ink else colors.ink2,
        )
        Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
    }
}

@Composable
fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        Text(value, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
    }
}

@Composable
fun TextLink(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = colors.ink,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    )
}

@Composable
fun ColumnScope.ScreenPad(content: @Composable ColumnScope.() -> Unit) {
    content()
}

@Composable
fun SearchLine(value: String, onValue: (String) -> Unit, hint: String) {
    val colors = LocalNbColors.current
    BasicTextField(
        value = value,
        onValueChange = onValue,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink),
        cursorBrush = SolidColor(colors.ink),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .border(1.dp, colors.control, RoundedCornerShape(4.dp))
            .padding(horizontal = 12.dp, vertical = 14.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(hint, style = MaterialTheme.typography.bodyLarge, color = colors.ink3)
            }
            inner()
        },
    )
}

@Composable
fun StatusWord(text: String, accent: Boolean) {
    val colors = LocalNbColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.displayLarge,
        color = if (accent && colors.dark) colors.yellow else colors.ink,
    )
}

@Composable
fun MintLabel(text: String) {
    val colors = LocalNbColors.current
    if (colors.dark) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = colors.mint)
    } else {
        androidx.compose.material3.Surface(
            color = colors.mint,
            shape = RoundedCornerShape(8.dp),
            border = if (colors.dark) null else BorderStroke(1.5.dp, colors.ink),
        ) {
            Text(
                text,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onAccent,
            )
        }
    }
}
