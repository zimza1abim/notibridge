package app.notibridge.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.notibridge.NotiBridgeApp
import app.notibridge.delivery.WebhookRequests
import app.notibridge.R
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.theme.LocalNbColors
import app.notibridge.theme.MetricStyle
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HomeScreen(onOpen: (Screen) -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val settings by app.container.settings.flow.collectAsState(app.container.settings.current())
    val pending by app.container.db.dao().observePending().collectAsState(0)
    val last by app.container.db.dao().observeLastSuccess().collectAsState(null)
    val dead by app.container.db.dao().observeLatestDead().collectAsState(null)
    val events by app.container.db.dao().observeEvents().collectAsState(emptyList())
    val destinations by app.container.db.dao().observeDestinations().collectAsState(emptyList())
    val rules by app.container.db.dao().observeRules().collectAsState(emptyList())
    val connected = settings.listenerConnected
    val on = settings.captureEnabled
    val missingWebhook = hasMissingWebhook(rules, destinations)
    var listenerOn by remember { mutableStateOf(listenerEnabled(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) listenerOn = listenerEnabled(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val word = when {
        !on -> stringResource(R.string.home_off)
        !connected || !listenerOn -> stringResource(R.string.home_lost)
        else -> stringResource(R.string.home_on)
    }
    val sub = when {
        !on -> stringResource(R.string.home_paused)
        !connected || !listenerOn -> stringResource(R.string.home_lost_sub)
        missingWebhook -> stringResource(R.string.home_no_webhook_sub)
        else -> stringResource(R.string.home_reading)
    }
    val lastText = last?.let { stringResource(R.string.home_last, relativeTime(it)) }
        ?: stringResource(R.string.home_last_none)
    val showError = dead != null && (last == null || dead!!.updatedAt > last!!)
    val errorText = when {
        missingWebhook -> stringResource(R.string.home_no_webhook_error)
        showError -> {
            val reason = WebhookRequests.reason(dead!!.lastHttpCode, dead!!.lastErrorClass)
            val code = dead!!.lastHttpCode?.let { " ($it)" }.orEmpty()
            stringResource(R.string.home_error, reason + code)
        }
        else -> null
    }
    val queue = if (pending > 100) stringResource(R.string.home_queue_warn) else null
    val hidden = if (!settings.hiddenHintShown && events.any { it.hiddenByOs }) {
        stringResource(R.string.home_hidden)
    } else {
        null
    }
    HomePane(
        word = word,
        wordYellow = on && connected && listenerOn && !missingWebhook && colors.dark,
        sub = sub,
        on = on,
        onToggle = { enabled -> scope.launch { app.container.settings.setCaptureEnabled(enabled) } },
        lastSent = listOfNotNull(lastText, queue, hidden).joinToString("\n"),
        error = errorText,
        onWebhook = { openWebhook(destinations, onOpen) },
        onApps = { onOpen(Screen.Apps) },
        onRules = { onOpen(Screen.Rules) },
        onLog = { onOpen(Screen.Activity) },
        onSettings = { onOpen(Screen.Settings) },
        onAccess = if (!listenerOn) {
            { openListenerSettings(context) }
        } else {
            null
        },
    )
}

private fun openWebhook(destinations: List<DestinationEntity>, onOpen: (Screen) -> Unit) {
    when (destinations.size) {
        0 -> onOpen(Screen.DestinationEdit(null))
        1 -> onOpen(Screen.DestinationEdit(destinations.first().id))
        else -> onOpen(Screen.Destinations)
    }
}

internal fun hasMissingWebhook(
    rules: List<RuleEntity>,
    destinations: List<DestinationEntity>,
): Boolean {
    val active = rules.filter { it.enabled }
    if (active.isEmpty()) return false
    val destIds = destinations.mapTo(HashSet()) { it.id }
    if (destIds.isEmpty()) return true
    return active.all { it.destinationId.isNotBlank() && it.destinationId !in destIds }
}

@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val settings by app.container.settings.flow.collectAsState(app.container.settings.current())
    val destinations by app.container.db.dao().observeDestinations().collectAsState(emptyList())
    var listenerOn by remember { mutableStateOf(listenerEnabled(context)) }
    var step by remember {
        mutableIntStateOf(
            when {
                !listenerEnabled(context) -> 1
                !settings.appsPicked -> 2
                else -> 3
            },
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerOn = listenerEnabled(context)
                if (listenerOn && step == 1) step = 2
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    when (step) {
        1 -> AccessStep(onGrant = { openListenerSettings(context) })
        2 -> AppsScreen(
            showBack = false,
            onDone = {
                scope.launch {
                    app.container.settings.setAppsPicked(true)
                    step = 3
                }
            },
        )
        else -> WebhookEditor(
            id = destinations.firstOrNull()?.id,
            primaryLabel = stringResource(R.string.onboard_start),
            onPrimaryDone = {
                scope.launch {
                    app.container.settings.setOnboardingDone(true)
                    app.container.settings.setCaptureEnabled(true)
                    onFinished()
                }
            },
            showBack = true,
            onBack = { step = 2 },
            stepLabel = stringResource(R.string.onboard_step, 3),
            intro = stringResource(R.string.onboard_hook_body),
        )
    }
}

data class TimelineRow(
    val id: String,
    val app: String,
    val sender: String,
    val body: String,
    val at: Long,
    val kind: String,
    val eventId: String?,
)

@Composable
fun ActivityScreen(onOpen: (String) -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val events by app.container.db.dao().observeEvents().collectAsState(emptyList())
    val filtered by app.container.db.dao().observeFiltered().collectAsState(emptyList())
    val rows = remember(events, filtered) {
        buildRows(app, events, filtered)
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.activity_kicker), style = MaterialTheme.typography.labelMedium, color = colors.ink2)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.activity_title), style = MaterialTheme.typography.titleLarge, color = colors.ink)
        if (rows.isEmpty()) {
            Spacer(Modifier.height(72.dp))
            Text(stringResource(R.string.activity_empty_title), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.activity_empty_body), style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
            Spacer(Modifier.height(28.dp))
            LineFlower()
        } else {
            Spacer(Modifier.height(28.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                rows.forEachIndexed { index, row ->
                    ActivityRow(row) { row.eventId?.let(onOpen) }
                    if (index != rows.lastIndex) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ActivityRow(row: TimelineRow, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    val kind = if (row.eventId != null) activityKind(row.eventId, row.kind) else row.kind
    val bodyText = when (kind) {
        "duplicate" -> stringResource(R.string.activity_dup_line)
        "otp_drop", "no_match", "no_destination", "not_allowed" -> stringResource(R.string.activity_filtered_line)
        else -> row.body
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = row.eventId != null, onClick = onClick)
            .padding(vertical = 18.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(row.app, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
            Spacer(Modifier.height(2.dp))
            Text(
                row.sender.ifBlank { row.app },
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (bodyText.isNotBlank()) {
                Text(
                    bodyText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(relativeTime(row.at), style = MaterialTheme.typography.labelSmall, color = colors.ink3)
            Spacer(Modifier.height(6.dp))
            when (kind) {
                "sent" -> SentChip()
                "failed" -> Text(stringResource(R.string.status_failed), color = colors.danger, style = MaterialTheme.typography.labelMedium)
                "pending" -> Text(stringResource(R.string.status_pending), color = colors.ink2, style = MaterialTheme.typography.labelMedium)
                "summary" -> Text(stringResource(R.string.status_summary), color = colors.ink2, style = MaterialTheme.typography.labelMedium)
                "duplicate" -> Text(stringResource(R.string.status_dup), color = colors.ink2, style = MaterialTheme.typography.labelMedium)
                else -> Text(stringResource(R.string.status_filtered), color = colors.ink2, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun SentChip() {
    val colors = LocalNbColors.current
    Surface(
        color = colors.mint,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        border = if (colors.dark) null else BorderStroke(1.5.dp, colors.ink),
    ) {
        Text(
            stringResource(R.string.chip_sent),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onAccent,
        )
    }
}

@Composable
fun ActivityDetailScreen(id: String, onBack: () -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val events by app.container.db.dao().observeEvents().collectAsState(emptyList())
    val event = events.firstOrNull { it.id == id }
    val deliveries by app.container.db.dao().observeDeliveriesFor(id).collectAsState(emptyList())
    var revealed by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        BackLink(onBack)
        if (event == null) return@Column
        Spacer(Modifier.height(16.dp))
        Text(event.appLabel, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
        Text(event.sender, style = MaterialTheme.typography.titleLarge, color = colors.ink)
        Spacer(Modifier.height(12.dp))
        val body = remember(event.bodyCipher, revealed) {
            if (!revealed || event.bodyCipher == null) "" else {
                runCatching { app.container.secrets.decryptText(event.bodyCipher) }.getOrDefault("")
            }
        }
        if (revealed) {
            Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            TextLink(stringResource(R.string.activity_hide)) { revealed = false }
        } else {
            TextLink(stringResource(R.string.activity_reveal)) { revealed = true }
        }
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.activity_attempts), style = MaterialTheme.typography.labelMedium, color = colors.ink2)
        deliveries.forEach { delivery ->
            AttemptBlock(delivery)
        }
        val retryable = deliveries.any { it.status == "DEAD" }
        if (retryable) {
            Spacer(Modifier.height(16.dp))
            NbButton(stringResource(R.string.activity_retry), onClick = {
                scope.launch {
                    val now = System.currentTimeMillis()
                    deliveries.filter { it.status == "DEAD" }.forEach { delivery ->
                        app.container.db.dao().updateDelivery(
                            id = delivery.id,
                            status = "PENDING",
                            attemptCount = 0,
                            nextAttemptAt = now,
                            httpCode = null,
                            errorClass = null,
                            now = now,
                            ignoreAge = true,
                        )
                    }
                    app.container.scheduler.enqueue(0)
                }
            })
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun AttemptBlock(delivery: DeliveryEntity) {
    val colors = LocalNbColors.current
    val attempts by (LocalContext.current.applicationContext as NotiBridgeApp)
        .container.db.dao().observeAttempts(delivery.id).collectAsState(emptyList())
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(
            "${delivery.status}  ${delivery.lastHttpCode ?: ""}",
            style = MaterialTheme.typography.bodyLarge,
            color = if (delivery.status == "DEAD") colors.danger else colors.ink,
        )
        attempts.forEach { attempt ->
            Text(
                "${attempt.httpCode ?: attempt.errorClass}  ${attempt.durationMs}ms",
                style = MaterialTheme.typography.labelSmall,
                color = colors.ink3,
            )
        }
    }
}

private fun buildRows(
    app: NotiBridgeApp,
    events: List<EventEntity>,
    filtered: List<app.notibridge.storage.FilteredLogEntity>,
): List<TimelineRow> {
    val fromEvents = events.map { event ->
        val body = if (event.filterReason != null) {
            ""
        } else {
            event.bodyCipher?.let { runCatching { app.container.secrets.decryptText(it) }.getOrNull() }.orEmpty()
        }
        TimelineRow(
            id = event.id,
            app = event.appLabel,
            sender = event.sender,
            body = if (event.filterReason != null) "" else body,
            at = event.postedAt,
            kind = event.filterReason ?: "pending",
            eventId = event.id,
        )
    }
    val dups = filtered.filter { it.reason == "duplicate" }.map {
        TimelineRow(
            id = it.id,
            app = it.packageName,
            sender = "",
            body = "",
            at = it.at,
            kind = "duplicate",
            eventId = null,
        )
    }
    return (fromEvents + dups).sortedByDescending { it.at }
}

@Composable
internal fun relativeTime(at: Long, now: Long = System.currentTimeMillis()): String {
    val delta = (now - at).coerceAtLeast(0)
    if (delta < 60_000) return stringResource(R.string.time_just)
    val minutes = delta / 60_000
    if (minutes < 60) return stringResource(R.string.time_minutes, minutes.toInt())
    val hours = delta / 3_600_000
    if (hours < 6) return stringResource(R.string.time_hours, hours.toInt())
    val zone = ZoneId.systemDefault()
    val then = Instant.ofEpochMilli(at).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (then.toLocalDate()) {
        today -> stringResource(R.string.time_today, then.format(DateTimeFormatter.ofPattern("HH:mm")))
        today.minusDays(1) -> stringResource(R.string.time_yesterday)
        else -> then.format(DateTimeFormatter.ofPattern("M.d"))
    }
}

internal fun listenerEnabled(context: Context): Boolean {
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
    return flat.contains(context.packageName)
}

internal fun batteryFree(context: Context): Boolean {
    val manager = context.getSystemService(PowerManager::class.java) ?: return false
    return manager.isIgnoringBatteryOptimizations(context.packageName)
}

internal fun openAppDetails(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

internal fun openListenerSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

internal fun openBattery(context: Context) {
    val intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun startOfToday(): Long {
    val zone = ZoneId.systemDefault()
    return java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
}

@Composable
internal fun activityKind(eventId: String, fallback: String): String {
    val app = LocalContext.current.applicationContext as NotiBridgeApp
    val deliveries by app.container.db.dao().observeDeliveriesFor(eventId).collectAsState(emptyList())
    if (deliveries.isEmpty()) return fallback
    return when {
        deliveries.any { it.status == "PENDING" || it.status == "RETRY_WAIT" || it.status == "SENDING" || it.status == "PAUSED" } -> "pending"
        deliveries.any { it.status == "DEAD" } -> "failed"
        deliveries.any { it.lastErrorClass == "summary" } -> "summary"
        deliveries.any { it.status == "SENT" } -> "sent"
        else -> fallback
    }
}
