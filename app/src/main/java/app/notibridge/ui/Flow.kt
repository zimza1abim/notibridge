package app.notibridge.ui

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
)

@Composable
fun AccessStep(onGrant: () -> Unit) {
    val colors = LocalNbColors.current
    Column(
        Modifier.fillMaxSize().background(colors.paper).padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        Spacer(Modifier.height(NbSpacing.xl))
        Text(stringResource(R.string.onboard_step, 1), style = MaterialTheme.typography.labelMedium, color = colors.ink3)
        Spacer(Modifier.height(NbSpacing.xl))
        Text(stringResource(R.string.onboard_access_title), style = MaterialTheme.typography.displayLarge, color = colors.ink)
        Spacer(Modifier.height(NbSpacing.md))
        Text(stringResource(R.string.onboard_access_body), style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        Spacer(Modifier.height(NbSpacing.xxl))
        LineFlower()
        Spacer(Modifier.weight(1f))
        Text(stringResource(R.string.onboard_access_hint), style = MaterialTheme.typography.labelSmall, color = colors.ink3)
        Spacer(Modifier.height(NbSpacing.lg))
        NbButton(stringResource(R.string.onboard_access_button), onClick = onGrant)
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
fun AppPickBody(
    step: String? = null,
    title: String,
    lead: String,
    query: String,
    onQuery: (String) -> Unit,
    rows: List<PickRow>,
    loading: Boolean = false,
    onToggle: (PickRow, Boolean) -> Unit,
    onPickRole: (PickRow) -> Unit,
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
        } else {
            Spacer(Modifier.height(NbSpacing.xl))
            if (step != null) {
                Text(step, style = MaterialTheme.typography.labelMedium, color = colors.ink3)
                Spacer(Modifier.height(NbSpacing.md))
            }
            Text(title, style = MaterialTheme.typography.titleLarge, color = colors.ink)
        }
        if (showBack && step != null) {
            Text(step, style = MaterialTheme.typography.labelMedium, color = colors.ink3)
            Spacer(Modifier.height(NbSpacing.xs))
        }
        Spacer(Modifier.height(NbSpacing.sm))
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
                            .toggleable(
                                value = item.enabled,
                                role = Role.Switch,
                                onValueChange = { next -> onToggle(item, next) },
                            )
                            .padding(vertical = NbSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.icon != null) {
                            Image(
                                bitmap = item.icon,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Surface(
                                color = colors.subtle,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.size(36.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        item.label.take(1).uppercase(),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.ink2,
                                    )
                                }
                            }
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
                                item.caption,
                                color = colors.ink3,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            color = colors.subtle,
                            shape = RoundedCornerShape(4.dp),
                            border = BorderStroke(1.dp, colors.hairline),
                            modifier = Modifier
                                .padding(end = NbSpacing.sm)
                                .clickable(role = Role.Button, onClickLabel = roleText) { onPickRole(item) },
                        ) {
                            Text(
                                roleText,
                                color = colors.ink,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = NbSpacing.sm, vertical = NbSpacing.xs),
                            )
                        }
                        NbSwitch(item.enabled, onCheckedChange = null)
                    }
                    if (index != rows.lastIndex) NbDivider()
                }
                item { Spacer(Modifier.height(NbSpacing.md)) }
            }
        }
        if (onDone != null && doneLabel != null) {
            Spacer(Modifier.height(NbSpacing.sm))
            NbButton(doneLabel, onClick = onDone)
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
    step: String?,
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
        } else {
            Spacer(Modifier.height(NbSpacing.xl))
            Text(title, style = MaterialTheme.typography.titleLarge, color = colors.ink)
        }
        if (step != null) {
            Text(step, style = MaterialTheme.typography.labelMedium, color = colors.ink3)
            Spacer(Modifier.height(NbSpacing.xs))
        }
        Spacer(Modifier.height(NbSpacing.sm))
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
                Text(
                    testResult.message,
                    color = if (colors.dark) colors.mint else colors.ink,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            is TestConnectionResult.Failure -> {
                Spacer(Modifier.height(NbSpacing.md))
                Text(testResult.message, color = colors.danger, style = MaterialTheme.typography.bodyLarge)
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
        NbButton(primary, onClick = onPrimary)
        Spacer(Modifier.height(NbSpacing.xl))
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
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        Spacer(Modifier.height(NbSpacing.xl))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_kicker),
                style = MaterialTheme.typography.labelMedium,
                color = colors.ink3,
                modifier = Modifier.weight(1f),
            )
            NbStatusPill(
                text = word,
                active = activeHealthy,
                danger = dangerStatus,
            )
        }
        Spacer(Modifier.height(NbSpacing.lg))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = NbSpacing.md)) {
                Text(
                    word,
                    style = MaterialTheme.typography.displayLarge,
                    color = if (activeHealthy && colors.dark) colors.yellow else colors.ink,
                )
                Spacer(Modifier.height(NbSpacing.sm))
                Text(sub, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
            }
            NbSwitch(checked = on, onCheckedChange = onToggle)
        }
        if (onAccess != null) {
            Spacer(Modifier.height(NbSpacing.sm))
            TextLink(stringResource(R.string.onboard_access_button), onClick = onAccess)
        }
        Spacer(Modifier.height(NbSpacing.xl))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NbSpacing.sm),
        ) {
            MetricTile(
                label = stringResource(R.string.home_today),
                value = todayCount.toString(),
                accent = activeHealthy && todayCount > 0,
                danger = false,
                onClick = onLog,
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = stringResource(R.string.home_pending),
                value = pendingCount.toString(),
                accent = false,
                danger = false,
                onClick = onLog,
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = stringResource(R.string.home_failed),
                value = failedCount.toString(),
                accent = false,
                danger = failedCount > 0,
                onClick = onDiagnostics ?: onLog,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(NbSpacing.lg))
        Text(lastSent, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        if (!hiddenHint.isNullOrBlank()) {
            Spacer(Modifier.height(NbSpacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(hiddenHint, style = MaterialTheme.typography.labelSmall, color = colors.ink3, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(NbSpacing.sm))
                TextLink(stringResource(R.string.home_hidden_dismiss), onClick = onDismissHidden)
            }
        }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(NbSpacing.sm))
            Text(error, style = MaterialTheme.typography.bodyLarge, color = colors.danger)
        }
        if (onDiagnostics != null) {
            Spacer(Modifier.height(NbSpacing.md))
            NbOutlinedButton(stringResource(R.string.home_diag), onClick = onDiagnostics)
        }
        Spacer(Modifier.height(NbSpacing.xl))
        NbDivider()
        HomeLink(stringResource(R.string.nav_dest), stringResource(R.string.nav_dest_sub), onWebhook)
        NbDivider()
        HomeLink(stringResource(R.string.nav_apps), stringResource(R.string.nav_apps_sub), onApps)
        NbDivider()
        HomeLink(stringResource(R.string.nav_rules), stringResource(R.string.nav_rules_sub), onRules)
        NbDivider()
        Spacer(Modifier.height(NbSpacing.md))
        Row {
            TextLink(stringResource(R.string.nav_log), onClick = onLog)
            Spacer(Modifier.width(NbSpacing.xl))
            TextLink(stringResource(R.string.nav_settings), onClick = onSettings)
        }
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    accent: Boolean,
    danger: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalNbColors.current
    val bg = if (accent) colors.yellow else colors.elevated
    val valColor = when {
        danger -> colors.danger
        accent -> colors.onAccent
        else -> colors.ink
    }
    val lblColor = if (accent) colors.onAccent else colors.ink3
    val border = when {
        accent && !colors.dark -> BorderStroke(1.5.dp, colors.accentBorder)
        danger -> BorderStroke(1.dp, colors.danger)
        else -> BorderStroke(1.dp, colors.hairline)
    }
    Surface(
        modifier = modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        color = bg,
        shape = RoundedCornerShape(4.dp),
        border = border,
    ) {
        Column(Modifier.padding(horizontal = NbSpacing.md, vertical = NbSpacing.md)) {
            Text(value, style = MetricStyle, color = valColor)
            Spacer(Modifier.height(NbSpacing.xs))
            Text(label, style = MaterialTheme.typography.labelSmall, color = lblColor)
        }
    }
}

@Composable
private fun HomeLink(title: String, detail: String, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClickLabel = title, onClick = onClick)
            .padding(vertical = NbSpacing.md),
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = colors.ink)
        Spacer(Modifier.height(2.dp))
        Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
    }
}
