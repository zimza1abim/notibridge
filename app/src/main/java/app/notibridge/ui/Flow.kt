package app.notibridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.notibridge.R
import app.notibridge.theme.LocalNbColors

data class PickRow(
    val packageName: String,
    val label: String,
    val role: String,
    val enabled: Boolean,
    val caption: String,
)

@Composable
fun AccessStep(onGrant: () -> Unit) {
    val colors = LocalNbColors.current
    Column(
        Modifier.fillMaxSize().background(colors.paper).padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.onboard_step, 1), style = MaterialTheme.typography.labelMedium, color = colors.ink3)
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.onboard_access_title), style = MaterialTheme.typography.displayLarge, color = colors.ink)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.onboard_access_body), style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        Spacer(Modifier.height(36.dp))
        LineFlower()
        Spacer(Modifier.weight(1f))
        Text(stringResource(R.string.onboard_access_hint), style = MaterialTheme.typography.labelSmall, color = colors.ink3)
        Spacer(Modifier.height(16.dp))
        NbButton(stringResource(R.string.onboard_access_button), onClick = onGrant)
        Spacer(Modifier.height(24.dp))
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
    onToggle: (PickRow, Boolean) -> Unit,
    onRole: (PickRow) -> Unit,
    showBack: Boolean,
    onBack: () -> Unit,
    doneLabel: String?,
    onDone: (() -> Unit)?,
) {
    val colors = LocalNbColors.current
    Column(
        Modifier.fillMaxSize().background(colors.paper).padding(horizontal = 24.dp),
    ) {
        if (showBack) BackLink(onBack) else Spacer(Modifier.height(28.dp))
        if (step != null) {
            Text(step, style = MaterialTheme.typography.labelMedium, color = colors.ink3)
            Spacer(Modifier.height(12.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, color = colors.ink)
        Spacer(Modifier.height(8.dp))
        Text(lead, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        Spacer(Modifier.height(16.dp))
        SearchLine(query, onQuery, stringResource(R.string.apps_search))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (rows.isEmpty()) {
                Spacer(Modifier.height(32.dp))
                LineFlower()
            }
            rows.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).clickable { onToggle(item, !item.enabled) },
                    ) {
                        Text(item.label, color = colors.ink, style = MaterialTheme.typography.bodyLarge)
                        Text(item.caption, color = colors.ink3, style = MaterialTheme.typography.labelSmall)
                    }
                    Text(
                        roleWord(item.role, item.packageName),
                        color = colors.ink,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .clickable { onRole(item) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                    NbSwitch(item.enabled) { next -> onToggle(item, next) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        if (onDone != null && doneLabel != null) {
            Spacer(Modifier.height(8.dp))
            NbButton(doneLabel, onClick = onDone)
            Spacer(Modifier.height(16.dp))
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

@Composable
fun WebhookForm(
    title: String,
    body: String,
    step: String?,
    url: String,
    onUrl: (String) -> Unit,
    key: String,
    onKey: (String) -> Unit,
    keyStored: Boolean,
    mode: String,
    onMode: (String) -> Unit,
    headerName: String,
    onHeaderName: (String) -> Unit,
    note: String,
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
    val ok = note.startsWith("Success")
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
    ) {
        if (showBack) BackLink(onBack) else Spacer(Modifier.height(28.dp))
        if (step != null) {
            Text(step, style = MaterialTheme.typography.labelMedium, color = colors.ink3)
            Spacer(Modifier.height(12.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, color = colors.ink)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        SectionLabel(stringResource(R.string.dest_url))
        NbField(url, onUrl, stringResource(R.string.dest_url))
        if (mode != "manual") {
            SectionLabel(stringResource(R.string.dest_key))
            NbField(key, onKey, stringResource(R.string.dest_key), secret = true)
            if (keyStored && key.isBlank()) {
                Text(stringResource(R.string.dest_key_set), color = colors.ink3, style = MaterialTheme.typography.labelSmall)
            }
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
            Spacer(Modifier.height(8.dp))
            NbField(headerName, onHeaderName, stringResource(R.string.dest_header_name))
        }
        ChoiceRow(
            title = stringResource(R.string.dest_mode_manual),
            detail = stringResource(R.string.dest_mode_manual_help),
            selected = mode == "manual",
        ) { onMode("manual") }
        Spacer(Modifier.height(20.dp))
        NbButton(stringResource(R.string.dest_test), onClick = onTest)
        if (note.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                note,
                color = when {
                    ok && colors.dark -> colors.mint
                    ok -> colors.ink
                    else -> colors.danger
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Spacer(Modifier.height(8.dp))
        TextLink(stringResource(if (advancedOpen) R.string.dest_advanced_open else R.string.dest_advanced), onClick = onToggleAdvanced)
        if (advancedOpen || mode == "manual") {
            Spacer(Modifier.height(8.dp))
            advanced()
        }
        Spacer(Modifier.height(20.dp))
        NbButton(primary, onClick = onPrimary)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun HomePane(
    word: String,
    wordYellow: Boolean,
    sub: String,
    on: Boolean,
    onToggle: (Boolean) -> Unit,
    lastSent: String,
    error: String?,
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
            .padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.home_kicker), style = MaterialTheme.typography.labelMedium, color = colors.ink3)
        Spacer(Modifier.height(28.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    word,
                    style = MaterialTheme.typography.displayLarge,
                    color = if (wordYellow) colors.yellow else colors.ink,
                )
                Spacer(Modifier.height(8.dp))
                Text(sub, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
            }
            NbSwitch(checked = on, onCheckedChange = onToggle)
        }
        if (onAccess != null) {
            Spacer(Modifier.height(8.dp))
            TextLink(stringResource(R.string.onboard_access_button), onClick = onAccess)
        }
        Spacer(Modifier.height(28.dp))
        Text(lastSent, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(error, style = MaterialTheme.typography.bodyLarge, color = colors.danger)
        }
        Spacer(Modifier.height(28.dp))
        BoxHairline()
        HomeLink(stringResource(R.string.nav_dest), stringResource(R.string.nav_dest_sub), onWebhook)
        HomeLink(stringResource(R.string.nav_apps), stringResource(R.string.nav_apps_sub), onApps)
        HomeLink(stringResource(R.string.nav_rules), stringResource(R.string.nav_rules_sub), onRules)
        Spacer(Modifier.height(20.dp))
        Row {
            TextLink(stringResource(R.string.nav_log), onClick = onLog)
            Spacer(Modifier.padding(horizontal = 12.dp))
            TextLink(stringResource(R.string.nav_settings), onClick = onSettings)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BoxHairline() {
    val colors = LocalNbColors.current
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxWidth().height(1.dp).background(colors.hairline),
    )
}

@Composable
private fun HomeLink(title: String, detail: String, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = 14.dp),
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = colors.ink)
        Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
    }
}
