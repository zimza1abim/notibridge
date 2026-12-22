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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.drawable.toBitmap
import app.notibridge.capture.NotifListener
import app.notibridge.core.OtpMasker
import app.notibridge.delivery.hidesCodes
import java.time.format.FormatStyle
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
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
    val packageName: String,
    val app: String,
    val sender: String,
    val title: String,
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
    val dao = app.container.db.dao()
    val rows by remember(dao) {
        latestRows(dao.observeEventsWithStatus(), dao.observeDuplicates()) { events, duplicates ->
            buildRows(app, events, duplicates)
        }.flowOn(Dispatchers.Default)
    }.collectAsState(null)
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        NbTopBar(title = stringResource(R.string.activity_title), onBack = onBack)
        val shown = rows
        if (shown == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.ink)
            }
        } else if (shown.isEmpty()) {
            Spacer(Modifier.height(NbSpacing.md))
            EmptyCard(
                title = stringResource(R.string.activity_empty_title),
                body = stringResource(R.string.activity_empty_body),
            )
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NbSpacing.sm)) {
                itemsIndexed(shown, key = { _, row -> row.id }) { index, row ->
                    val day = dayOf(row.at)
                    if (index == 0 || dayOf(shown[index - 1].at) != day) SectionLabel(dayLabel(day))
                    ActivityRow(row) { row.eventId?.let(onOpen) }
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
internal fun ActivityRow(row: TimelineRow, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    NbCard(
        onClick = if (row.eventId != null) onClick else null,
        onClickLabel = stringResource(R.string.activity_detail),
        contentPadding = PaddingValues(NbSpacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(row.packageName, row.app, size = 36.dp)
            Spacer(Modifier.width(NbSpacing.md))
            Column(Modifier.weight(1f).padding(end = NbSpacing.sm)) {
                Text(
                    row.app,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(clockTime(row.at), style = MaterialTheme.typography.labelSmall, color = colors.ink3)
            }
            StatusChip(row.kind)
        }
        Spacer(Modifier.height(NbSpacing.md))
        MessageLines(row.sender, row.title, row.body, maxBodyLines = 3)
        notSentReason(row.kind)?.let {
            if (row.title.isNotBlank()) Spacer(Modifier.height(NbSpacing.xs))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.ink3)
        }
    }
}

/** Labelled sender, title and message. The sender is left out when it only repeats the title. */
@Composable
private fun MessageLines(sender: String, title: String, body: String, maxBodyLines: Int = Int.MAX_VALUE) {
    if (sender.isNotBlank() && sender != title) LabelledLine(stringResource(R.string.activity_label_sender), sender, 1)
    if (title.isNotBlank()) LabelledLine(stringResource(R.string.activity_label_title), title, if (maxBodyLines == Int.MAX_VALUE) maxBodyLines else 1)
    if (body.isNotBlank()) LabelledLine(stringResource(R.string.activity_label_body), body, maxBodyLines)
}

@Composable
private fun LabelledLine(label: String, text: String, maxLines: Int) {
    val colors = LocalNbColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink3,
            modifier = Modifier.width(76.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AppIcon(packageName: String, label: String, size: Dp) {
    val context = LocalContext.current
    var icon by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageName) {
        icon = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(packageName).toBitmap(width = 96, height = 96).asImageBitmap()
            }.getOrNull()
        }
    }
    val image = icon
    if (image == null) {
        NbAvatar(label, size = size)
    } else {
        Image(image, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(NbRadius.sm)))
    }
}

/** Why a notification was not forwarded as it is, or null when it was (or still will be). */
@Composable
private fun notSentReason(kind: String): String? = when (kind) {
    "sent", "pending", "failed" -> null
    "summary" -> stringResource(R.string.activity_summary_line)
    "duplicate" -> stringResource(R.string.activity_dup_line)
    "otp_drop" -> stringResource(R.string.activity_otp_line)
    "no_destination" -> stringResource(R.string.activity_no_dest_line)
    "destination_disabled" -> stringResource(R.string.activity_dest_off_line)
    else -> stringResource(R.string.activity_filtered_line)
}

private fun dayOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
private fun dayLabel(day: LocalDate): String = when (day) {
    LocalDate.now() -> stringResource(R.string.home_today)
    LocalDate.now().minusDays(1) -> stringResource(R.string.time_yesterday)
    else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
}

private fun clockTime(at: Long): String =
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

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
    val loadedDeliveries by remember(id) { app.container.db.dao().observeDeliveriesFor(id) }
        .collectAsState<List<DeliveryEntity>?, List<DeliveryEntity>?>(null)
    val deliveries = loadedDeliveries.orEmpty()
    val destinations by app.container.db.dao().observeDestinations().collectAsState(emptyList())
    var body by remember(id) { mutableStateOf("") }
    var hideCodes by remember(id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(id) {
        event = app.container.db.dao().event(id)
    }
    val first = deliveries.firstOrNull()
    LaunchedEffect(event, first?.id) {
        val current = event ?: return@LaunchedEffect
        hideCodes = first != null && hidesCodes(app.container.db.dao().rule(first.ruleId), first.masked)
        body = withContext(Dispatchers.Default) {
            current.bodyCipher?.let { runCatching { app.container.secrets.decryptText(it) }.getOrNull() }.orEmpty()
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
        if (loadedDeliveries == null) return@Column
        Spacer(Modifier.height(NbSpacing.xs))
        val kind = EventStatusRow.kindOf(deliveries, current.filterReason)
        ActivityMessageCard(
            packageName = current.packageName,
            app = current.appLabel,
            at = current.postedAt,
            kind = kind,
            sender = shownText(current.sender, current, body, hideCodes ?: current.masked),
            title = shownText(current.title, current, body, hideCodes ?: current.masked),
            body = body,
            bodyNote = when {
                current.bodyLen == 0 -> stringResource(R.string.activity_body_none)
                current.bodyCipher != null -> null
                current.filterReason != null -> stringResource(R.string.activity_body_not_kept)
                else -> stringResource(R.string.activity_body_expired)
            },
        )
        if (deliveries.isNotEmpty()) {
            SectionLabel(stringResource(R.string.activity_attempts))
            NbGroup {
                deliveries.forEachIndexed { index, delivery ->
                    AttemptBlock(delivery, destinations.firstOrNull { it.id == delivery.destinationId }?.name.orEmpty())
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
internal fun ActivityMessageCard(
    packageName: String,
    app: String,
    at: Long,
    kind: String,
    sender: String,
    title: String,
    body: String,
    bodyNote: String?,
) {
    val colors = LocalNbColors.current
    NbCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(packageName, app, size = 44.dp)
            Spacer(Modifier.width(NbSpacing.md))
            Column(Modifier.weight(1f).padding(end = NbSpacing.sm)) {
                Text(app, style = MaterialTheme.typography.titleLarge, color = colors.ink)
                Text("${dayLabel(dayOf(at))} ${clockTime(at)}", style = MaterialTheme.typography.labelSmall, color = colors.ink3)
            }
            StatusChip(kind)
        }
        notSentReason(kind)?.let {
            Spacer(Modifier.height(NbSpacing.md))
            Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        }
        Spacer(Modifier.height(NbSpacing.lg))
        NbDivider()
        Spacer(Modifier.height(NbSpacing.md))
        SelectionContainer {
            Column { MessageLines(sender, title, body) }
        }
        if (bodyNote != null) {
            Spacer(Modifier.height(NbSpacing.sm))
            Text(bodyNote, style = MaterialTheme.typography.bodyMedium, color = colors.ink3)
        }
    }
}

@Composable
private fun AttemptBlock(delivery: DeliveryEntity, destination: String) {
    val colors = LocalNbColors.current
    var open by rememberSaveable(delivery.id) { mutableStateOf(false) }
    val attempts by (LocalContext.current.applicationContext as NotiBridgeApp)
        .container.db.dao().observeAttempts(delivery.id).collectAsState(emptyList())
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }
    val zone = remember { ZoneId.systemDefault() }
    Column(Modifier.padding(horizontal = LocalGroupInset.current, vertical = NbSpacing.md)) {
        val summary = WebhookRequests.reason(delivery.lastHttpCode, delivery.lastErrorClass)
        if (destination.isNotBlank()) {
            Text(destination, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            Spacer(Modifier.height(NbSpacing.sm))
        }
        val statusLine = when (delivery.status) {
            "SENT" -> stringResource(R.string.chip_sent)
            "DEAD" -> "${stringResource(R.string.status_failed)} · $summary"
            else -> stringResource(R.string.status_pending)
        }
        NbChip(
            statusLine,
            when (delivery.status) {
                "SENT" -> Tone.Success
                "DEAD" -> Tone.Danger
                else -> Tone.Accent
            },
        )
        Spacer(Modifier.height(NbSpacing.sm))
        TextLink(stringResource(if (open) R.string.activity_attempts_hide else R.string.activity_attempts_show)) { open = !open }
        if (open) attempts.forEach { attempt ->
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

/**
 * Always finishes the list it is building before starting on newer data. Restarting on every change
 * left the screen empty for good when changes came faster than a list could be decrypted.
 */
internal fun <A, B, R> latestRows(first: Flow<A>, second: Flow<B>, build: suspend (A, B) -> R): Flow<R> =
    combine(first, second) { a, b -> a to b }.conflate().map { (a, b) -> build(a, b) }

/** Title or sender as it was forwarded: codes stay hidden here when they were hidden in the message sent. */
internal fun shownText(text: String, event: EventEntity, body: String, hideCodes: Boolean): String =
    if (hideCodes) OtpMasker.mask(text, "${event.title}\n${event.sender}\n$body") else text

private fun buildRows(
    app: NotiBridgeApp,
    eventRows: List<EventStatusRow>,
    duplicates: List<FilteredLogEntity>,
): List<TimelineRow> {
    val fromEvents = eventRows.map { row ->
        val event = row.event
        val body = event.bodyCipher
            ?.let { runCatching { app.container.secrets.decryptText(it) }.getOrNull() }
            .orEmpty()
        TimelineRow(
            id = event.id,
            packageName = event.packageName,
            app = event.appLabel,
            sender = shownText(event.sender, event, body, event.masked),
            title = shownText(event.title, event, body, event.masked),
            body = SafeRegex.clipSafely(body, ACTIVITY_PREVIEW_MAX_CHARS),
            at = event.postedAt,
            kind = row.resolvedKind(),
            eventId = event.id,
        )
    }
    val dups = duplicates.map {
        TimelineRow(
            id = it.id,
            packageName = it.packageName,
            app = NotifListener.resolveAppLabel(app.packageManager, it.packageName),
            sender = "",
            title = "",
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
