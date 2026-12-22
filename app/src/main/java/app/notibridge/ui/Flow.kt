package app.notibridge.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import app.notibridge.theme.NbRadius
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.notibridge.R
import app.notibridge.delivery.WebhookRequests
import app.notibridge.theme.LocalNbColors
import app.notibridge.theme.MetricStyle
import app.notibridge.theme.NbSpacing

data class PickRow(
    val packageName: String,
    val label: String,
    val role: String,
    val enabled: Boolean,
    val caption: String,
    val icon: ImageBitmap? = null,
    /** What this app forwards. When set, tapping the row opens its settings and only the switch toggles it. */
    val summary: String? = null,
)

@Composable
fun AccessStep(onGrant: () -> Unit) {
    val colors = LocalNbColors.current
    Column(
        Modifier.fillMaxSize().background(colors.paper).padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        Spacer(Modifier.height(NbSpacing.lg))
        OnboardingProgress(step = 1)
        Spacer(Modifier.height(NbSpacing.xl))
        NbCard(color = if (colors.dark) colors.elevated else colors.yellowSoft) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LineFlower(size = 72.dp)
            }
            Spacer(Modifier.height(NbSpacing.xl))
            BridgeGraphic(flowing = true, broken = false, nodeBackground = if (colors.dark) colors.subtle else colors.elevated)
        }
        Spacer(Modifier.height(NbSpacing.xxl))
        Text(
            stringResource(R.string.onboard_access_title),
            style = MaterialTheme.typography.headlineLarge,
            color = colors.ink,
        )
        Spacer(Modifier.height(NbSpacing.md))
        Text(stringResource(R.string.onboard_access_body), style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        Spacer(Modifier.weight(1f))
        NbCard(color = colors.subtle, contentPadding = PaddingValues(NbSpacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = colors.ink2, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(NbSpacing.md))
                Text(stringResource(R.string.onboard_access_hint), style = MaterialTheme.typography.labelSmall, color = colors.ink2)
            }
        }
        Spacer(Modifier.height(NbSpacing.lg))
        NbButton(stringResource(R.string.onboard_access_button), accent = true, onClick = onGrant)
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
fun AppPickBody(
    step: Int? = null,
    title: String,
    lead: String,
    query: String,
    onQuery: (String) -> Unit,
    rows: List<PickRow>,
    loading: Boolean = false,
    onToggle: (PickRow, Boolean) -> Unit,
    onPickRole: (PickRow) -> Unit,
    onConfigure: (PickRow) -> Unit = {},
    showBack: Boolean,
    onBack: () -> Unit,
    doneLabel: String?,
    onDone: (() -> Unit)?,
) {
    val colors = LocalNbColors.current
    Column(
        Modifier.fillMaxSize().background(colors.paper).padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        if (showBack) {
            NbTopBar(title = title, onBack = onBack)
            if (step != null) {
                OnboardingProgress(step = step)
                Spacer(Modifier.height(NbSpacing.lg))
            }
        } else {
            Spacer(Modifier.height(NbSpacing.lg))
            if (step != null) {
                OnboardingProgress(step = step)
                Spacer(Modifier.height(NbSpacing.xl))
            }
            Text(title, style = MaterialTheme.typography.headlineLarge, color = colors.ink)
            Spacer(Modifier.height(NbSpacing.sm))
        }
        Text(lead, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        Spacer(Modifier.height(NbSpacing.md))
        SearchLine(query, onQuery, stringResource(R.string.apps_search))
        Spacer(Modifier.height(NbSpacing.xs))
        if (loading) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.ink)
            }
        } else if (rows.isEmpty()) {
            Column(Modifier.weight(1f)) {
                Spacer(Modifier.height(NbSpacing.xxl))
                LineFlower()
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(rows, key = { _, item -> item.packageName }) { index, item ->
                    val roleText = roleWord(item.role, item.packageName)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .then(
                                if (item.summary != null) {
                                    Modifier.clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(R.string.apps_configure),
                                    ) { onConfigure(item) }
                                } else {
                                    Modifier.toggleable(
                                        value = item.enabled,
                                        role = Role.Switch,
                                        onValueChange = { next -> onToggle(item, next) },
                                    )
                                },
                            )
                            .padding(vertical = NbSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.icon != null) {
                            Image(
                                bitmap = item.icon,
                                contentDescription = null,
                                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(NbRadius.sm)),
                            )
                        } else {
                            NbAvatar(item.label, size = 42.dp)
                        }
                        Spacer(Modifier.width(NbSpacing.md))
                        Column(Modifier.weight(1f).padding(end = NbSpacing.sm)) {
                            Text(
                                item.label,
                                color = colors.ink,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (item.summary != null) "${item.summary} ›" else item.caption,
                                color = if (item.summary != null) colors.ink2 else colors.ink3,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        NbChip(
                            text = roleText,
                            tone = if (item.role == "APP") Tone.Neutral else Tone.Accent,
                            dot = false,
                            modifier = Modifier
                                .padding(end = NbSpacing.sm)
                                .clip(RoundedCornerShape(percent = 50))
                                .clickable(role = Role.Button, onClickLabel = roleText) { onPickRole(item) },
                        )
                        NbSwitch(
                            item.enabled,
                            onCheckedChange = if (item.summary != null) {
                                { next -> onToggle(item, next) }
                            } else {
                                null
                            },
                        )
                    }
                    if (index != rows.lastIndex) NbDivider()
                }
                item { Spacer(Modifier.height(NbSpacing.md)) }
            }
        }
        if (onDone != null && doneLabel != null) {
            Spacer(Modifier.height(NbSpacing.sm))
            NbButton(doneLabel, accent = true, onClick = onDone)
            Spacer(Modifier.height(NbSpacing.lg))
        }
    }
}

@Composable
fun roleWord(role: String, packageName: String): String = when {
    packageName == "com.google.android.apps.messaging" -> stringResource(R.string.apps_caption_both)
    role == "MESSAGING" -> stringResource(R.string.apps_caption_sms)
    role == "RCS" -> stringResource(R.string.apps_caption_rcs)
    else -> stringResource(R.string.apps_caption_app)
}

sealed interface TestConnectionResult {
    data object Idle : TestConnectionResult
    data object Running : TestConnectionResult
    data class Success(val message: String) : TestConnectionResult
    data class Failure(val message: String) : TestConnectionResult

    companion object {
        fun fromResponse(httpCode: Int?, errorClass: String?, snippet: String?): TestConnectionResult {
            val message = WebhookRequests.describe(httpCode, errorClass, snippet)
            return if (httpCode != null && httpCode in 200..299 && errorClass == null) {
                Success(message)
            } else {
                Failure(message)
            }
        }
    }
}

@Composable
fun WebhookForm(
    title: String,
    body: String,
    step: Int?,
    preset: String,
    onPreset: (String) -> Unit,
    url: String,
    onUrl: (String) -> Unit,
    key: String,
    onKey: (String) -> Unit,
    keyStored: Boolean,
    mode: String,
    onMode: (String) -> Unit,
    headerName: String,
    onHeaderName: (String) -> Unit,
    testResult: TestConnectionResult,
    statusMessage: String,
    statusIsError: Boolean,
    advancedOpen: Boolean,
    onToggleAdvanced: () -> Unit,
    onTest: () -> Unit,
    primary: String,
    onPrimary: () -> Unit,
    showBack: Boolean,
    onBack: () -> Unit,
    advanced: @Composable () -> Unit,
) {
    val colors = LocalNbColors.current
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        if (showBack) {
            NbTopBar(title = title, onBack = onBack)
            if (step != null) {
                OnboardingProgress(step = step)
                Spacer(Modifier.height(NbSpacing.lg))
            }
        } else {
            Spacer(Modifier.height(NbSpacing.lg))
            if (step != null) {
                OnboardingProgress(step = step)
                Spacer(Modifier.height(NbSpacing.xl))
            }
            Text(title, style = MaterialTheme.typography.headlineLarge, color = colors.ink)
            Spacer(Modifier.height(NbSpacing.sm))
        }
        Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        SectionLabel(stringResource(R.string.dest_preset_label))
        NbSegmentedSelector(
            options = listOf(
                "custom" to stringResource(R.string.dest_preset_custom),
                "grok" to stringResource(R.string.dest_preset_grok_label),
            ),
            selected = preset,
            onSelect = onPreset,
        )
        SectionLabel(stringResource(R.string.dest_url))
        NbField(
            value = url,
            onValue = onUrl,
            label = stringResource(R.string.dest_url),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                capitalization = KeyboardCapitalization.None,
            ),
        )
        if (mode != "manual") {
            SectionLabel(stringResource(R.string.dest_key))
            NbField(
                value = key,
                onValue = onKey,
                label = stringResource(R.string.dest_key),
                secret = true,
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None,
                ),
                supportingText = if (keyStored && key.isBlank()) stringResource(R.string.dest_key_set) else null,
            )
        }
        SectionLabel(stringResource(R.string.dest_mode))
        ChoiceRow(
            title = stringResource(R.string.dest_mode_bearer),
            detail = stringResource(R.string.dest_mode_bearer_help),
            selected = mode == "bearer",
        ) { onMode("bearer") }
        ChoiceRow(
            title = stringResource(R.string.dest_mode_header),
            detail = stringResource(R.string.dest_mode_header_help),
            selected = mode == "header",
        ) { onMode("header") }
        if (mode == "header") {
            Spacer(Modifier.height(NbSpacing.sm))
            NbField(
                value = headerName,
                onValue = onHeaderName,
                label = stringResource(R.string.dest_header_name),
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None,
                ),
            )
        }
        ChoiceRow(
            title = stringResource(R.string.dest_mode_manual),
            detail = stringResource(R.string.dest_mode_manual_help),
            selected = mode == "manual",
        ) { onMode("manual") }
        Spacer(Modifier.height(NbSpacing.lg))
        NbOutlinedButton(
            text = if (testResult is TestConnectionResult.Running) {
                stringResource(R.string.dest_testing)
            } else {
                stringResource(R.string.dest_test)
            },
            enabled = testResult !is TestConnectionResult.Running,
            onClick = onTest,
        )
        when (testResult) {
            is TestConnectionResult.Success -> {
                Spacer(Modifier.height(NbSpacing.md))
                StatusBanner(testResult.message, Tone.Success)
            }
            is TestConnectionResult.Failure -> {
                Spacer(Modifier.height(NbSpacing.md))
                StatusBanner(testResult.message, Tone.Danger)
            }
            TestConnectionResult.Idle, TestConnectionResult.Running -> Unit
        }
        if (statusMessage.isNotBlank()) {
            Spacer(Modifier.height(NbSpacing.sm))
            Text(
                statusMessage,
                color = if (statusIsError) colors.danger else colors.ink2,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Spacer(Modifier.height(NbSpacing.sm))
        TextLink(
            stringResource(if (advancedOpen) R.string.dest_advanced_open else R.string.dest_advanced),
            onClick = onToggleAdvanced,
        )
        if (advancedOpen || mode == "manual") {
            Spacer(Modifier.height(NbSpacing.sm))
            advanced()
        }
        Spacer(Modifier.height(NbSpacing.lg))
        NbButton(primary, accent = step != null, onClick = onPrimary)
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
fun StatusBanner(message: String, tone: Tone, modifier: Modifier = Modifier) {
    val colors = LocalNbColors.current
    val (bg, fg, icon) = when (tone) {
        Tone.Success -> Triple(colors.mintSoft, colors.ink, Icons.Filled.CheckCircle)
        Tone.Danger -> Triple(colors.dangerSoft, colors.ink, Icons.Filled.Warning)
        else -> Triple(colors.subtle, colors.ink2, Icons.Filled.Info)
    }
    val iconTint = when (tone) {
        Tone.Success -> if (colors.dark) colors.mint else androidx.compose.ui.graphics.Color(0xFF2E8B67)
        Tone.Danger -> colors.danger
        else -> colors.ink3
    }
    NbCard(modifier = modifier, color = bg, contentPadding = PaddingValues(NbSpacing.lg)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(NbSpacing.md))
            Text(message, style = MaterialTheme.typography.bodyLarge, color = fg, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun HomePane(
    word: String,
    activeHealthy: Boolean,
    dangerStatus: Boolean,
    sub: String,
    on: Boolean,
    onToggle: (Boolean) -> Unit,
    todayCount: Int,
    pendingCount: Int,
    failedCount: Int,
    lastSent: String,
    hiddenHint: String?,
    onDismissHidden: () -> Unit,
    error: String?,
    onDiagnostics: (() -> Unit)?,
    onWebhook: () -> Unit,
    onApps: () -> Unit,
    onRules: () -> Unit,
    onLog: () -> Unit,
    onSettings: () -> Unit,
    onAccess: (() -> Unit)?,
) {
    val colors = LocalNbColors.current
    val heroBg by animateColorAsState(
        when {
            dangerStatus -> colors.dangerSoft
            activeHealthy -> colors.yellow
            else -> colors.elevated
        },
        label = "hero",
    )
    val heroInk = if (activeHealthy && !dangerStatus) colors.onAccent else colors.ink
    val heroInk2 = if (activeHealthy && !dangerStatus) colors.onAccent.copy(alpha = 0.72f) else colors.ink2
    val heroNode = if (activeHealthy && !dangerStatus) colors.onAccent.copy(alpha = 0.08f) else colors.subtle
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        Spacer(Modifier.height(NbSpacing.lg))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LineFlower(size = 30.dp)
            Spacer(Modifier.width(NbSpacing.sm))
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            NbStatusPill(text = word, active = activeHealthy, danger = dangerStatus)
        }
        Spacer(Modifier.height(NbSpacing.lg))
        NbCard(color = heroBg) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = NbSpacing.md)) {
                    Text(stringResource(R.string.home_kicker), style = MaterialTheme.typography.labelMedium, color = heroInk2)
                    Spacer(Modifier.height(NbSpacing.xs))
                    Text(word, style = MaterialTheme.typography.displayLarge, color = heroInk)
                }
                NbSwitch(checked = on, onCheckedChange = onToggle, onAccentSurface = activeHealthy && !dangerStatus)
            }
            Spacer(Modifier.height(NbSpacing.sm))
            Text(sub, style = MaterialTheme.typography.bodyLarge, color = heroInk2)
            Spacer(Modifier.height(NbSpacing.xl))
            BridgeGraphic(
                flowing = on && activeHealthy,
                broken = dangerStatus,
                onSurface = heroInk,
                nodeBackground = heroNode,
            )
            if (onAccess != null) {
                Spacer(Modifier.height(NbSpacing.lg))
                NbButton(stringResource(R.string.onboard_access_button), onClick = onAccess)
            }
        }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(NbSpacing.md))
            NbCard(color = colors.dangerSoft, contentPadding = PaddingValues(NbSpacing.lg)) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.danger, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(NbSpacing.md))
                    Text(error, style = MaterialTheme.typography.bodyLarge, color = colors.ink, modifier = Modifier.weight(1f))
                }
                if (onDiagnostics != null) {
                    Spacer(Modifier.height(NbSpacing.md))
                    NbOutlinedButton(stringResource(R.string.home_diag), danger = true, onClick = onDiagnostics)
                }
            }
        } else if (onDiagnostics != null) {
            Spacer(Modifier.height(NbSpacing.md))
            NbOutlinedButton(stringResource(R.string.home_diag), icon = Icons.Filled.Build, onClick = onDiagnostics)
        }
        if (!hiddenHint.isNullOrBlank()) {
            Spacer(Modifier.height(NbSpacing.md))
            NbCard(color = colors.subtle, contentPadding = PaddingValues(start = NbSpacing.lg, end = NbSpacing.sm, top = NbSpacing.sm, bottom = NbSpacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = colors.ink3, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(NbSpacing.md))
                    Text(hiddenHint, style = MaterialTheme.typography.labelSmall, color = colors.ink2, modifier = Modifier.weight(1f))
                    TextLink(stringResource(R.string.home_hidden_dismiss), onClick = onDismissHidden)
                }
            }
        }
        Spacer(Modifier.height(NbSpacing.md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NbSpacing.sm),
        ) {
            MetricTile(
                label = stringResource(R.string.home_today),
                value = todayCount.toString(),
                tone = if (todayCount > 0) Tone.Success else Tone.Neutral,
                onClick = onLog,
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = stringResource(R.string.home_pending),
                value = pendingCount.toString(),
                tone = if (pendingCount > 0) Tone.Accent else Tone.Neutral,
                onClick = onLog,
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = stringResource(R.string.home_failed),
                value = failedCount.toString(),
                tone = if (failedCount > 0) Tone.Danger else Tone.Neutral,
                onClick = onDiagnostics ?: onLog,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(NbSpacing.sm))
        Text(
            lastSent,
            style = MaterialTheme.typography.labelMedium,
            color = colors.ink3,
            modifier = Modifier.padding(horizontal = NbSpacing.xs),
        )
        SectionLabel(stringResource(R.string.home_manage))
        NbGroup {
            SettingRow(stringResource(R.string.nav_dest), stringResource(R.string.nav_dest_sub), icon = Icons.AutoMirrored.Filled.Send, onClick = onWebhook)
            NbDivider()
            SettingRow(stringResource(R.string.nav_apps), stringResource(R.string.nav_apps_sub), icon = Icons.Filled.Notifications, onClick = onApps)
            NbDivider()
            SettingRow(stringResource(R.string.nav_rules), stringResource(R.string.nav_rules_sub), icon = Icons.Filled.Build, onClick = onRules)
        }
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    tone: Tone,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNbColors.current
    val dot = when (tone) {
        Tone.Success -> if (colors.dark) colors.mint else androidx.compose.ui.graphics.Color(0xFF2E8B67)
        Tone.Accent -> if (colors.dark) colors.yellow else androidx.compose.ui.graphics.Color(0xFFB59A12)
        Tone.Danger -> colors.danger
        Tone.Neutral -> colors.control
    }
    NbCard(
        modifier = modifier,
        color = if (tone == Tone.Danger) colors.dangerSoft else colors.elevated,
        onClick = onClick,
        onClickLabel = label,
        contentPadding = PaddingValues(horizontal = NbSpacing.lg, vertical = NbSpacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.ink2, maxLines = 1)
        }
        Spacer(Modifier.height(NbSpacing.sm))
        Text(value, style = MetricStyle, color = if (tone == Tone.Danger) colors.danger else colors.ink, maxLines = 1)
    }
}
