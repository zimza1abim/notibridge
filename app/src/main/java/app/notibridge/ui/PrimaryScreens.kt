package app.notibridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import app.notibridge.theme.NbRadius
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.notibridge.NotiBridgeApp
import app.notibridge.R
import app.notibridge.core.SafeRegex
import app.notibridge.delivery.WebhookRequests
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.EventStatusRow
import app.notibridge.storage.FilteredLogEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.theme.LocalNbColors
import app.notibridge.theme.NbSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HomeScreen(onOpen: (Screen) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val dao = app.container.db.dao()
    val todayStart = remember { startOfToday() }
    val settings by app.container.settings.flow.collectAsState(app.container.settings.current())
    val todayCount by dao.observeSentSince(todayStart).collectAsState(0)
    val pending by dao.observePending().collectAsState(0)
    val deadCount by dao.observeDead().collectAsState(0)
    val last by dao.observeLastSuccess().collectAsState(null)
    val dead by dao.observeLatestDead().collectAsState(null)
    val events by dao.observeEvents().collectAsState(emptyList())
    val destinations by dao.observeDestinations().collectAsState(emptyList())
    val rules by dao.observeRules().collectAsState(emptyList())
    val apps by dao.observeApps().collectAsState(emptyList())
    val connected = settings.listenerConnected
    val on = settings.captureEnabled
    val missingWebhook = hasMissingWebhook(rules, destinations)
    val noActiveRules = hasEnabledAppsWithoutActiveRules(apps, rules)
    val incompatibleRules = remember(rules) { findIncompatibleRegexRules(rules) }
    var listenerOn by remember { mutableStateOf(listenerEnabled(context)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            now = System.currentTimeMillis()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerOn = listenerEnabled(context)
                now = System.currentTimeMillis()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val disconnected = on && (!connected || !listenerOn)
    val word = when {
        !on -> stringResource(R.string.home_off)
        disconnected -> stringResource(R.string.home_lost)
        else -> stringResource(R.string.home_on)
    }
    val sub = when {
        !on -> stringResource(R.string.home_paused)
        disconnected -> stringResource(R.string.home_lost_sub)
        missingWebhook -> stringResource(R.string.home_no_webhook_sub)
        noActiveRules -> stringResource(R.string.home_no_active_rules_sub)
        else -> stringResource(R.string.home_reading)
    }
    val lastText = last?.let { stringResource(R.string.home_last, relativeTime(it, now)) }
        ?: stringResource(R.string.home_last_none)
    val showError = dead != null && (last == null || dead!!.updatedAt > last!!)
    val errorText = when {
        missingWebhook -> stringResource(R.string.home_no_webhook_error)
        noActiveRules -> stringResource(R.string.home_no_active_rules_error)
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
    val needsDiagnostics = disconnected || deadCount > 0 || showError || missingWebhook || noActiveRules || incompatibleRules.isNotEmpty()
    HomePane(
        word = word,
        activeHealthy = on && connected && listenerOn && !missingWebhook && !noActiveRules,
        dangerStatus = disconnected || missingWebhook || noActiveRules,
        sub = sub,
        on = on,
        onToggle = { enabled -> scope.launch { app.container.settings.setCaptureEnabled(enabled) } },
        todayCount = todayCount,
        pendingCount = pending,
        failedCount = deadCount,
        lastSent = listOfNotNull(lastText, queue).joinToString("\n"),
        hiddenHint = hidden,
        onDismissHidden = { scope.launch { app.container.settings.setHiddenHintShown() } },
        error = errorText,
        onDiagnostics = if (needsDiagnostics) {
            { onOpen(Screen.Diagnostics) }
        } else {
            null
        },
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

internal fun openWebhook(destinations: List<DestinationEntity>, onOpen: (Screen) -> Unit) {
    if (destinations.isEmpty()) {
        onOpen(Screen.DestinationEdit(null))
    } else {
        onOpen(Screen.Destinations)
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
    return active.any { it.destinationId.isNotBlank() && it.destinationId !in destIds }
}

internal fun hasEnabledAppsWithoutActiveRules(
    apps: List<AppSelectionEntity>,
    rules: List<RuleEntity>,
): Boolean = apps.any { it.enabled } && rules.none { it.enabled }

@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val settings by app.container.settings.flow.collectAsState(app.container.settings.current())
    val destinations by app.container.db.dao().observeDestinations().collectAsState(emptyList())
    var listenerOn by remember { mutableStateOf(listenerEnabled(context)) }
    var step by rememberSaveable {
        mutableIntStateOf(
            when {
                !listenerEnabled(context) -> 1
                !settings.appsPicked -> 2
                else -> 3
            },
        )
    }
    BackHandler(enabled = step > 1) {
        step = (step - 1).coerceAtLeast(1)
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
            showBack = true,
            onBack = { step = 1 },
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
            stepLabel = 3,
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
fun ActivityScreen(onBack: () -> Unit = {}, onOpen: (String) -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val eventRows by app.container.db.dao().observeEventsWithStatus().collectAsState(emptyList())
    val filtered by app.container.db.dao().observeFiltered().collectAsState(emptyList())
    var rows by remember { mutableStateOf<List<TimelineRow>>(emptyList()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            now = System.currentTimeMillis()
        }
    }
    LaunchedEffect(eventRows, filtered) {
        rows = withContext(Dispatchers.Default) {
            buildRows(app, eventRows, filtered)
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        NbTopBar(title = stringResource(R.string.activity_title), onBack = onBack)
        if (rows.isEmpty()) {
            Spacer(Modifier.height(NbSpacing.md))
            EmptyCard(
                title = stringResource(R.string.activity_empty_title),
                body = stringResource(R.string.activity_empty_body),
            )
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NbSpacing.sm)) {
                items(rows, key = { row -> row.id }) { row ->
                    ActivityRow(row, now) { row.eventId?.let(onOpen) }
                }
                item { Spacer(Modifier.height(NbSpacing.lg)) }
            }
        }
    }
}

@Composable
fun EmptyCard(title: String?, body: String, modifier: Modifier = Modifier) {
    val colors = LocalNbColors.current
    NbCard(modifier = modifier, contentPadding = PaddingValues(NbSpacing.xl)) {
        LineFlower(size = 52.dp)
        Spacer(Modifier.height(NbSpacing.lg))
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
            Spacer(Modifier.height(NbSpacing.xs))
        }
        Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
    }
}

@Composable
private fun ActivityRow(row: TimelineRow, now: Long, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    val bodyText = when (row.kind) {
        "duplicate" -> stringResource(R.string.activity_dup_line)
        "otp_drop", "no_match", "no_destination", "destination_disabled", "not_allowed" -> stringResource(R.string.activity_filtered_line)
        else -> row.body
    }
    val muted = row.kind != "sent" && row.kind != "failed" && row.kind != "pending"
    NbCard(
        onClick = if (row.eventId != null) onClick else null,
        onClickLabel = row.sender.ifBlank { row.app },
        contentPadding = PaddingValues(NbSpacing.lg),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            NbAvatar(row.app, size = 40.dp)
            Spacer(Modifier.width(NbSpacing.md))
            Column(Modifier.weight(1f).padding(end = NbSpacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        row.app,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(" · " + relativeTime(row.at, now), style = MaterialTheme.typography.labelSmall, color = colors.ink3, maxLines = 1)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    row.sender.ifBlank { row.app },
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (muted) colors.ink2 else colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (bodyText.isNotBlank()) {
                    Text(
                        bodyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.ink2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            StatusChip(row.kind)
        }
    }
}

@Composable
private fun StatusChip(kind: String) {
    when (kind) {
        "sent" -> NbChip(stringResource(R.string.chip_sent), Tone.Success)
        "failed" -> NbChip(stringResource(R.string.status_failed), Tone.Danger)
        "pending" -> NbChip(stringResource(R.string.status_pending), Tone.Accent)
        "summary" -> NbChip(stringResource(R.string.status_summary), Tone.Neutral)
        "duplicate" -> NbChip(stringResource(R.string.status_dup), Tone.Neutral)
        else -> NbChip(stringResource(R.string.status_filtered), Tone.Neutral)
    }
}

internal enum class RetryBlockReason {
    BODY_EXPIRED,
    DESTINATION_MISSING,
    DESTINATION_PAUSED,
    DESTINATION_DISABLED,
}

internal fun checkRetryEligibility(
    delivery: DeliveryEntity,
    event: EventEntity,
    destination: DestinationEntity?,
): RetryBlockReason? = when {
    delivery.bodyCipher == null && event.bodyCipher == null && event.bodyLen > 0 -> RetryBlockReason.BODY_EXPIRED
    destination == null -> RetryBlockReason.DESTINATION_MISSING
    destination.pausedReason != null -> RetryBlockReason.DESTINATION_PAUSED
    !destination.enabled -> RetryBlockReason.DESTINATION_DISABLED
    else -> null
}

@Composable
fun ActivityDetailScreen(id: String, onBack: () -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    var event by remember(id) { mutableStateOf<EventEntity?>(null) }
    val deliveries by app.container.db.dao().observeDeliveriesFor(id).collectAsState(emptyList())
    val destinations by app.container.db.dao().observeDestinations().collectAsState(emptyList())
    var revealed by rememberSaveable(id) { mutableStateOf(false) }
    var body by remember(id) { mutableStateOf("") }
    LaunchedEffect(id) {
        event = app.container.db.dao().event(id)
    }
    LaunchedEffect(event?.bodyCipher, revealed) {
        val cipher = event?.bodyCipher
        body = if (!revealed || cipher == null) {
            ""
        } else {
            withContext(Dispatchers.Default) {
                runCatching { app.container.secrets.decryptText(cipher) }.getOrDefault("")
            }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        NbTopBar(title = stringResource(R.string.activity_detail), onBack = onBack)
        val current = event ?: return@Column
        Spacer(Modifier.height(NbSpacing.xs))
        NbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NbAvatar(current.appLabel, size = 44.dp)
                Spacer(Modifier.width(NbSpacing.md))
                Column(Modifier.weight(1f)) {
                    Text(current.appLabel, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
                    Text(current.sender.ifBlank { current.title }, style = MaterialTheme.typography.titleLarge, color = colors.ink)
                }
            }
            Spacer(Modifier.height(NbSpacing.lg))
            if (revealed) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.subtle, RoundedCornerShape(NbRadius.md))
                        .padding(NbSpacing.lg),
                ) {
                    if (current.bodyCipher == null && current.bodyLen > 0) {
                        Text(stringResource(R.string.activity_body_expired), style = MaterialTheme.typography.bodyLarge, color = colors.ink3)
                    } else {
                        Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
                    }
                }
                Spacer(Modifier.height(NbSpacing.md))
                NbOutlinedButton(stringResource(R.string.activity_hide)) { revealed = false }
            } else {
                NbOutlinedButton(stringResource(R.string.activity_reveal)) { revealed = true }
            }
        }
        if (deliveries.isNotEmpty()) {
            SectionLabel(stringResource(R.string.activity_attempts))
            NbGroup {
                deliveries.forEachIndexed { index, delivery ->
                    AttemptBlock(delivery)
                    if (index != deliveries.lastIndex) NbDivider()
                }
            }
        }
        val destById = remember(destinations) { destinations.associateBy { it.id } }
        val deadDeliveries = deliveries.filter { it.status == "DEAD" }
        val eligible = deadDeliveries.filter { delivery ->
            checkRetryEligibility(delivery, current, destById[delivery.destinationId]) == null
        }
        val blockReasons = deadDeliveries
            .mapNotNull { delivery -> checkRetryEligibility(delivery, current, destById[delivery.destinationId]) }
            .distinct()
        if (blockReasons.isNotEmpty()) {
            Spacer(Modifier.height(NbSpacing.md))
            blockReasons.forEach { reason ->
                val messageRes = when (reason) {
                    RetryBlockReason.BODY_EXPIRED -> R.string.activity_retry_expired
                    RetryBlockReason.DESTINATION_PAUSED -> R.string.activity_retry_paused
                    RetryBlockReason.DESTINATION_DISABLED -> R.string.activity_retry_disabled
                    RetryBlockReason.DESTINATION_MISSING -> R.string.activity_retry_missing_dest
                }
                StatusBanner(stringResource(messageRes), Tone.Danger)
                Spacer(Modifier.height(NbSpacing.sm))
            }
        }
        if (eligible.isNotEmpty()) {
            Spacer(Modifier.height(NbSpacing.lg))
            NbButton(stringResource(R.string.activity_retry), onClick = {
                scope.launch {
                    val now = System.currentTimeMillis()
                    eligible.forEach { delivery ->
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
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
private fun AttemptBlock(delivery: DeliveryEntity) {
    val colors = LocalNbColors.current
    val attempts by (LocalContext.current.applicationContext as NotiBridgeApp)
        .container.db.dao().observeAttempts(delivery.id).collectAsState(emptyList())
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }
    val zone = remember { ZoneId.systemDefault() }
    Column(Modifier.padding(horizontal = LocalGroupInset.current, vertical = NbSpacing.md)) {
        val summary = WebhookRequests.reason(delivery.lastHttpCode, delivery.lastErrorClass)
        val statusLine = when (delivery.status) {
            "SENT" -> stringResource(R.string.chip_sent)
            "DEAD" -> "${stringResource(R.string.status_failed)} · $summary"
            else -> stringResource(R.string.status_pending)
        }
        NbChip(
            statusLine + (delivery.lastHttpCode?.let { " ($it)" }.orEmpty()),
            when (delivery.status) {
                "SENT" -> Tone.Success
                "DEAD" -> Tone.Danger
                else -> Tone.Accent
            },
        )
        Spacer(Modifier.height(NbSpacing.sm))
        attempts.forEach { attempt ->
            val atStr = Instant.ofEpochMilli(attempt.at).atZone(zone).format(timeFormatter)
            val detail = listOfNotNull(
                atStr,
                attempt.httpCode?.toString() ?: attempt.errorClass,
                "${attempt.durationMs}ms",
            ).joinToString(" · ")
            Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.ink3)
            if (!attempt.respSnippet.isNullOrBlank()) {
                Text(
                    attempt.respSnippet,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.ink2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private const val ACTIVITY_PREVIEW_MAX_CHARS = 240

private fun buildRows(
    app: NotiBridgeApp,
    eventRows: List<EventStatusRow>,
    filtered: List<FilteredLogEntity>,
): List<TimelineRow> {
    val fromEvents = eventRows.map { row ->
        val event = row.event
        val body = if (event.filterReason != null) {
            ""
        } else {
            event.bodyCipher
                ?.let { runCatching { app.container.secrets.decryptText(it) }.getOrNull() }
                ?.let { SafeRegex.clipSafely(it, ACTIVITY_PREVIEW_MAX_CHARS) }
                .orEmpty()
        }
        TimelineRow(
            id = event.id,
            app = event.appLabel,
            sender = event.sender,
            body = body,
            at = event.postedAt,
            kind = row.resolvedKind(),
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
        else -> then.format(DateTimeFormatter.ofPattern("yyyy.M.d HH:mm"))
    }
}

internal fun listenerEnabled(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

internal fun batteryFree(context: Context): Boolean {
    val manager = context.getSystemService(PowerManager::class.java) ?: return false
    return manager.isIgnoringBatteryOptimizations(context.packageName)
}

internal fun openListenerSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@SuppressLint("BatteryLife") // Sideloaded personal utility; users explicitly opt in from Diagnostics to avoid Doze stalls.
internal fun openBattery(context: Context) {
    val intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun startOfToday(): Long {
    val zone = ZoneId.systemDefault()
    return LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
}
