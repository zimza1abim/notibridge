package app.notibridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.provider.Telephony
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.notibridge.BuildConfig
import app.notibridge.NotiBridgeApp
import app.notibridge.R
import app.notibridge.core.Condition
import app.notibridge.core.CoreJson
import app.notibridge.core.EventKind
import app.notibridge.core.Field
import app.notibridge.core.Incoming
import app.notibridge.core.MaskRule
import app.notibridge.core.MatchExpr
import app.notibridge.core.MatchGroup
import app.notibridge.core.Op
import app.notibridge.core.OtpPolicy
import app.notibridge.core.PayloadBuilder
import app.notibridge.core.PayloadInput
import app.notibridge.core.Rule
import app.notibridge.core.RuleEngine
import app.notibridge.core.SafeRegex
import app.notibridge.core.ScopeKind
import app.notibridge.core.Signer
import app.notibridge.core.SimpleFilter
import app.notibridge.core.TemplateRenderer
import app.notibridge.core.Ulid
import app.notibridge.delivery.WebhookRequests
import app.notibridge.theme.LocalNbColors
import app.notibridge.theme.NbSpacing
import app.notibridge.pipeline.RecentRing
import app.notibridge.pipeline.toCoreOrNull
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.BridgeSettings
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.HeaderEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.storage.SecretBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap? = null,
)

@Composable
fun AppsScreen(
    showBack: Boolean = true,
    onDone: (() -> Unit)? = null,
    onBack: () -> Unit = {},
    /** Opens one rule, or the rule list when an app has several. Null hides per-app settings (onboarding). */
    onOpenRule: ((String?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val ruleRows by app.container.db.dao().observeRules().collectAsState(emptyList())
    val rulesByPackage = remember(ruleRows) {
        ruleRows.mapNotNull { it.toCoreOrNull(CoreJson) }
            .flatMap { rule -> rule.scopePackages.distinct().map { it to rule } }
            .groupBy({ it.first }, { it.second })
    }
    val selected by app.container.db.dao().observeApps().collectAsState(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var installed by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(true) }
    var rolePickerFor by remember { mutableStateOf<PickRow?>(null) }
    LaunchedEffect(Unit) {
        launch { seedMessaging(app, context) }
        installed = withContext(Dispatchers.IO) { loadInstalled(context) }
        loadingApps = false
    }
    val byPackage = selected.associateBy { it.packageName }
    val shown = installed.filter {
        query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
    }.sortedWith(
        compareByDescending<InstalledApp> { messagingRank(byPackage[it.packageName]?.role, it.packageName) }
            .thenByDescending { byPackage[it.packageName]?.enabled == true }
            .thenBy { it.label.lowercase() },
    )
    val both = stringResource(R.string.apps_caption_both)
    val sms = stringResource(R.string.apps_caption_sms)
    val rcs = stringResource(R.string.apps_caption_rcs)
    val rows = shown.map { item ->
        val row = byPackage[item.packageName]
        val role = row?.role ?: "APP"
        PickRow(
            packageName = item.packageName,
            label = item.label,
            role = role,
            enabled = row?.enabled == true,
            caption = when {
                item.packageName == "com.google.android.apps.messaging" -> both
                role == "MESSAGING" -> sms
                role == "RCS" -> rcs
                else -> item.packageName
            },
            icon = item.icon,
            summary = if (onOpenRule == null || row?.enabled != true) {
                null
            } else {
                val mine = rulesByPackage[item.packageName].orEmpty()
                when (mine.size) {
                    0 -> stringResource(R.string.easy_sum_off)
                    1 -> ruleSummary(mine.single())
                    else -> stringResource(R.string.easy_sum_many, mine.size)
                }
            },
        )
    }
    AppPickBody(
        step = if (onDone != null) 2 else null,
        title = stringResource(if (onDone != null) R.string.onboard_apps_title else R.string.apps_title),
        lead = stringResource(if (onDone != null) R.string.apps_onboard_lead else R.string.apps_lead),
        query = query,
        onQuery = { query = it },
        rows = rows,
        loading = loadingApps,
        onToggle = { row, next ->
            scope.launch { toggleApp(app, InstalledApp(row.packageName, row.label), next, row.role) }
        },
        onPickRole = { row -> rolePickerFor = row },
        onConfigure = { row ->
            scope.launch {
                val dao = app.container.db.dao()
                // An app that is on can have lost its rule; turning it on again recreates the default one.
                if (dao.rules().none { row.packageName in packagesOf(it) }) {
                    toggleApp(app, InstalledApp(row.packageName, row.label), enabled = true, role = row.role)
                }
                val mine = dao.rules().filter { row.packageName in packagesOf(it) }
                onOpenRule?.invoke(mine.singleOrNull()?.id)
            }
        },
        showBack = showBack,
        onBack = onBack,
        doneLabel = if (onDone != null) stringResource(R.string.onboard_apps_next) else null,
        onDone = onDone,
    )
    val target = rolePickerFor
    if (target != null) {
        NbRadioSheetPicker(
            title = target.label,
            options = listOf(
                RadioOption("APP", stringResource(R.string.apps_role_app)),
                RadioOption("MESSAGING", stringResource(R.string.apps_role_sms)),
                RadioOption("RCS", stringResource(R.string.apps_role_rcs)),
            ),
            selected = target.role,
            onSelect = { nextRole ->
                scope.launch { setAppRole(app, InstalledApp(target.packageName, target.label), nextRole, target.enabled) }
            },
            onDismiss = { rolePickerFor = null },
        )
    }
}

private fun messagingRank(role: String?, packageName: String): Int = when {
    packageName == "com.google.android.apps.messaging" -> 2
    role == "MESSAGING" || role == "RCS" -> 1
    else -> 0
}

private suspend fun seedMessaging(app: NotiBridgeApp, context: Context) {
    val settings = app.container.settings
    if (settings.current().messagingSeeded) return
    val pm = context.packageManager
    val sms = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
    val candidates = listOfNotNull(sms, "com.google.android.apps.messaging", "com.samsung.android.messaging").distinct()
    for (pkg in candidates) {
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
        if (app.container.db.dao().app(pkg) != null) continue
        val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(pkg)
        val role = if (pkg == "com.google.android.apps.messaging" && pkg != sms) "RCS" else "MESSAGING"
        toggleApp(app, InstalledApp(pkg, label), enabled = true, role = role)
    }
    settings.setMessagingSeeded()
}

private fun loadInstalled(context: Context): List<InstalledApp> = try {
    val pm = context.packageManager
    pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        .mapNotNull { info ->
            if (pm.getLaunchIntentForPackage(info.packageName) == null) return@mapNotNull null
            val icon = runCatching {
                pm.getApplicationIcon(info).toBitmap(width = 96, height = 96).asImageBitmap()
            }.getOrNull()
            InstalledApp(info.packageName, pm.getApplicationLabel(info).toString(), icon)
        }
} catch (_: Exception) {
    emptyList()
}

internal suspend fun toggleApp(app: NotiBridgeApp, item: InstalledApp, enabled: Boolean, role: String) {
    val dao = app.container.db.dao()
    val existing = dao.app(item.packageName)
    dao.upsertApp(
        AppSelectionEntity(
            packageName = item.packageName,
            label = item.label,
            enabled = enabled,
            role = existing?.role ?: role,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
        ),
    )
    val rules = dao.rules()
    val mine = rules.filter { packagesOf(it).contains(item.packageName) }
    if (enabled && mine.isEmpty()) {
        val dest = dao.destinations().firstOrNull()?.id.orEmpty()
        val id = Ulid.generate()
        val rule = Rule(
            id = id,
            name = app.getString(R.string.rules_whole_app, item.label),
            scopeKind = ScopeKind.APP,
            scopePackages = listOf(item.packageName),
            destinationId = dest,
            otpPolicy = OtpPolicy.MASK,
            stopOnMatch = true,
        )
        dao.upsertRule(rule.toEntity())
    } else {
        mine.filter { packagesOf(it).all { pkg -> pkg == item.packageName } }.forEach { rule ->
            dao.upsertRule(rule.copy(enabled = enabled))
        }
    }
}

private suspend fun setAppRole(app: NotiBridgeApp, item: InstalledApp, nextRole: String, enabled: Boolean) {
    val dao = app.container.db.dao()
    val existing = dao.app(item.packageName)
    dao.upsertApp(
        AppSelectionEntity(
            packageName = item.packageName,
            label = item.label,
            enabled = existing?.enabled ?: enabled,
            role = nextRole,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
        ),
    )
}

@Composable
fun RulesScreen(onBack: () -> Unit, onEdit: (String?) -> Unit) {
    val colors = LocalNbColors.current
    val app = LocalContext.current.applicationContext as NotiBridgeApp
    val rules by app.container.db.dao().observeRules().collectAsState(emptyList())
    val sorted = remember(rules) { rules.sortedByDescending { it.priority } }
    val incompatibleById = remember(rules) { findIncompatibleRegexRules(rules) }
    val apps by app.container.db.dao().observeApps().collectAsState(emptyList())
    Column(Modifier.fillMaxSize().background(colors.paper).padding(horizontal = NbSpacing.screenHorizontal)) {
        NbTopBar(title = stringResource(R.string.rules_title), onBack = onBack)
        Spacer(Modifier.height(NbSpacing.xs))
        Text(stringResource(R.string.rules_lead), style = MaterialTheme.typography.bodyLarge, color = colors.ink2)
        Spacer(Modifier.height(NbSpacing.lg))
        if (sorted.isEmpty()) {
            Column(Modifier.weight(1f)) {
                EmptyCard(title = null, body = stringResource(R.string.rules_empty))
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NbSpacing.sm)) {
                items(sorted, key = { rule -> rule.id }) { rule ->
                    val hasIncompatibleRegex = incompatibleById.containsKey(rule.id)
                    NbCard(
                        onClick = { onEdit(rule.id) },
                        onClickLabel = rule.name,
                        contentPadding = PaddingValues(NbSpacing.lg),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NbIconBadge(
                                Icons.Filled.Build,
                                tint = if (rule.enabled) colors.onAccent else colors.ink3,
                                background = if (rule.enabled) colors.yellow else colors.subtle,
                                size = 36.dp,
                            )
                            Spacer(Modifier.width(NbSpacing.md))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    ruleTitle(rule, apps),
                                    color = if (rule.enabled) colors.ink else colors.ink3,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val core = remember(rule) { rule.toCoreOrNull(CoreJson) }
                                if (core != null) {
                                    Text(
                                        ruleSummary(core),
                                        color = colors.ink3,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                                if (hasIncompatibleRegex) {
                                    Spacer(Modifier.height(NbSpacing.xs))
                                    NbChip(stringResource(R.string.rules_incompatible_badge), Tone.Danger)
                                }
                            }
                            Spacer(Modifier.width(NbSpacing.sm))
                            NbChip(
                                stringResource(if (rule.enabled) R.string.home_on else R.string.home_off),
                                if (rule.enabled) Tone.Success else Tone.Neutral,
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(NbSpacing.sm)) }
            }
        }
        Spacer(Modifier.height(NbSpacing.sm))
        TextLink(stringResource(R.string.rules_add)) { onEdit(null) }
        Spacer(Modifier.height(NbSpacing.lg))
    }
}

/** The automatic "all of {app}" name stops being true once words are set, so show the app's name instead. */
@Composable
private fun ruleTitle(rule: RuleEntity, apps: List<AppSelectionEntity>): String {
    val label = packagesOf(rule).singleOrNull()?.let { pkg -> apps.firstOrNull { it.packageName == pkg }?.label }
    return if (label != null && rule.name == stringResource(R.string.rules_whole_app, label)) label else rule.name
}

/** Shows the easy settings when they can represent the rule, and the expert editor otherwise. */
@Composable
fun RuleEditScreen(id: String?, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val dao = app.container.db.dao()
    val destinations by dao.observeDestinations().collectAsState(emptyList())
    val apps by dao.observeApps().collectAsState(emptyList())
    var expert by rememberSaveable(id) { mutableStateOf(id == null) }
    var ruleJson by rememberSaveable(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        if (id == null || ruleJson != null) return@LaunchedEffect
        val rule = dao.rule(id)?.toCoreOrNull(CoreJson)
        if (rule == null || SimpleFilter.fromMatch(rule.match) == null || validateRuleRegexes(rule) != null) expert = true
        ruleJson = rule?.let { CoreJson.encodeToString(Rule.serializer(), it) }
    }
    val rule = remember(ruleJson) { ruleJson?.let { CoreJson.decodeFromString(Rule.serializer(), it) } }
    val filter = remember(rule) { rule?.let { SimpleFilter.fromMatch(it.match) } }
    when {
        expert -> ExpertRuleScreen(id, rule, onBack)
        rule != null && filter != null -> EasyRuleScreen(
            rule = rule,
            filter = filter,
            title = ruleTitle(rule.toEntity(), apps),
            destinations = destinations,
            recent = app.container.recent,
            onSave = { saved ->
                scope.launch {
                    saveEasyRule(app, saved)
                    onBack()
                }
            },
            onExpert = { draft ->
                ruleJson = CoreJson.encodeToString(Rule.serializer(), draft)
                expert = true
            },
            onBack = onBack,
        )
        else -> Box(Modifier.fillMaxSize().background(LocalNbColors.current.paper))
    }
}

/** Every rule option. [draft] carries unsaved changes over from the easy settings. */
@Composable
private fun ExpertRuleScreen(id: String?, draft: Rule?, onBack: () -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val destinations by app.container.db.dao().observeDestinations().collectAsState(emptyList())
    var loaded by rememberSaveable(id) { mutableStateOf(false) }
    var name by rememberSaveable(id) { mutableStateOf("") }
    var enabled by rememberSaveable(id) { mutableStateOf(true) }
    var priority by rememberSaveable(id) { mutableStateOf("0") }
    var messaging by rememberSaveable(id) { mutableStateOf(false) }
    var packages by rememberSaveable(id) { mutableStateOf("") }
    var otpName by rememberSaveable(id) { mutableStateOf(OtpPolicy.MASK.name) }
    val otp = runCatching { OtpPolicy.valueOf(otpName) }.getOrDefault(OtpPolicy.MASK)
    var includeBody by rememberSaveable(id) { mutableStateOf(true) }
    var stop by rememberSaveable(id) { mutableStateOf(false) }
    var cooldown by rememberSaveable(id) { mutableStateOf("0") }
    var batch by rememberSaveable(id) { mutableStateOf("0") }
    var destinationId by rememberSaveable(id) { mutableStateOf("") }
    var masks by rememberSaveable(id, stateSaver = RuleMasksSaver) { mutableStateOf<List<MaskRule>>(emptyList()) }
    var groups by rememberSaveable(id, stateSaver = RuleGroupsSaver) {
        mutableStateOf(listOf(listOf(Condition(Field.BODY, Op.CONTAINS, ""))))
    }
    var testNote by remember(id) { mutableStateOf("") }
    var testing by remember(id) { mutableStateOf(false) }
    var testJob by remember(id) { mutableStateOf<Job?>(null) }
    var askDelete by remember { mutableStateOf(false) }
    LaunchedEffect(id, draft) {
        if (id != null && !loaded) {
            val rule = draft ?: return@LaunchedEffect
            name = rule.name
            enabled = rule.enabled
            priority = rule.priority.toString()
            messaging = rule.scopeKind == ScopeKind.MESSAGING
            packages = rule.scopePackages.joinToString(" ")
            otpName = rule.otpPolicy.name
            includeBody = rule.includeBody
            stop = rule.stopOnMatch
            cooldown = rule.cooldownSec.toString()
            batch = rule.batchWindowSec.toString()
            destinationId = rule.destinationId
            masks = rule.masks
            groups = rule.match.any.map { it.all }.ifEmpty { listOf(emptyList()) }
            loaded = true
        }
    }
    val fieldOptions = Field.entries.map { it to fieldLabel(it) }
    val opOptions = Op.entries.map { it to opLabel(it) }
    val noDestLabel = stringResource(R.string.rules_no_dest)
    val destOptions = listOf("" to noDestLabel) + destinations.map { it.id to it.name }
    val selectedDestLabel = destinations.firstOrNull { it.id == destinationId }?.name ?: noDestLabel

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        NbTopBar(title = stringResource(R.string.rules_expert_title), onBack = onBack)
        Spacer(Modifier.height(NbSpacing.xs))
        HelpLine(stringResource(R.string.rules_expert_lead))
        Spacer(Modifier.height(NbSpacing.lg))
        NbField(name, { name = it }, stringResource(R.string.rules_name))
        NbSwitchRow(stringResource(R.string.rules_enabled), checked = enabled, onCheckedChange = { enabled = it })
        NbField(
            value = priority,
            onValue = { priority = it },
            label = stringResource(R.string.rules_priority),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        SectionLabel(stringResource(R.string.rules_scope_label))
        NbSegmentedSelector(
            options = listOf(
                false to stringResource(R.string.rules_scope_app),
                true to stringResource(R.string.rules_scope_msg),
            ),
            selected = messaging,
            onSelect = { messaging = it },
        )
        Spacer(Modifier.height(NbSpacing.md))
        NbField(
            value = packages,
            onValue = { packages = it },
            label = stringResource(R.string.rules_packages),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
        )
        SectionLabel(stringResource(R.string.rules_otp_label))
        NbSegmentedSelector(
            options = listOf(
                OtpPolicy.MASK to stringResource(R.string.rules_otp_mask),
                OtpPolicy.PASS to stringResource(R.string.rules_otp_pass),
                OtpPolicy.DROP to stringResource(R.string.rules_otp_drop),
            ),
            selected = otp,
            onSelect = { otpName = it.name },
        )
        Spacer(Modifier.height(NbSpacing.sm))
        NbSwitchRow(stringResource(R.string.rules_include), checked = includeBody, onCheckedChange = { includeBody = it })
        NbSwitchRow(stringResource(R.string.rules_stop), checked = stop, onCheckedChange = { stop = it })
        NbField(
            value = cooldown,
            onValue = { cooldown = it },
            label = stringResource(R.string.rules_cooldown),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Spacer(Modifier.height(NbSpacing.sm))
        NbField(
            value = batch,
            onValue = { batch = it },
            label = stringResource(R.string.rules_batch),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Spacer(Modifier.height(NbSpacing.md))
        NbDropdownField(
            label = stringResource(R.string.rules_dest),
            options = destOptions,
            selectedLabel = selectedDestLabel,
            onSelect = { destinationId = it },
        )
        Spacer(Modifier.height(NbSpacing.lg))
        groups.forEachIndexed { groupIndex, conditions ->
            if (groupIndex > 0) {
                NbDivider()
                Spacer(Modifier.height(NbSpacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.rules_or),
                        color = colors.ink3,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextLink(stringResource(R.string.rules_remove_group), danger = true) {
                        groups = groups.filterIndexed { gi, _ -> gi != groupIndex }
                    }
                }
            }
            conditions.forEachIndexed { index, condition ->
                if (index > 0) {
                    Text(stringResource(R.string.rules_and), color = colors.ink3, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(NbSpacing.xs))
                }
                NbDropdownField(
                    label = stringResource(R.string.rules_field),
                    options = fieldOptions,
                    selectedLabel = fieldLabel(condition.field),
                    onSelect = { nextField ->
                        groups = groups.mapIndexed { gi, list ->
                            if (gi != groupIndex) list else list.mapIndexed { ci, item ->
                                if (ci != index) item else item.copy(field = nextField)
                            }
                        }
                    },
                )
                Spacer(Modifier.height(NbSpacing.xs))
                NbDropdownField(
                    label = stringResource(R.string.rules_operator),
                    options = opOptions,
                    selectedLabel = opLabel(condition.op),
                    onSelect = { nextOp ->
                        groups = groups.mapIndexed { gi, list ->
                            if (gi != groupIndex) list else list.mapIndexed { ci, item ->
                                if (ci != index) item else item.copy(op = nextOp)
                            }
                        }
                    },
                )
                Spacer(Modifier.height(NbSpacing.xs))
                NbField(condition.value, { value ->
                    groups = groups.mapIndexed { gi, list ->
                        if (gi != groupIndex) list else list.mapIndexed { ci, item ->
                            if (ci != index) item else item.copy(value = value)
                        }
                    }
                }, stringResource(R.string.rules_value))
                TextLink(stringResource(R.string.rules_remove_condition), danger = true) {
                    val updated = groups.mapIndexed { gi, list ->
                        if (gi != groupIndex) list else list.filterIndexed { ci, _ -> ci != index }
                    }.filter { it.isNotEmpty() }
                    groups = updated.ifEmpty { listOf(emptyList()) }
                }
            }
            TextLink(stringResource(R.string.rules_add_and)) {
                groups = groups.mapIndexed { gi, list ->
                    if (gi != groupIndex) list else list + Condition(Field.BODY, Op.CONTAINS, "")
                }
            }
        }
        TextLink(stringResource(R.string.rules_add_or)) {
            groups = groups + listOf(listOf(Condition(Field.BODY, Op.CONTAINS, "")))
        }
        Spacer(Modifier.height(NbSpacing.sm))
        if (testing) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = NbSpacing.sm)) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = colors.ink,
                )
                Spacer(Modifier.width(NbSpacing.sm))
                Text(stringResource(R.string.rules_testing), color = colors.ink2, style = MaterialTheme.typography.bodyLarge)
            }
        } else if (testNote.isNotBlank()) {
            Text(testNote, color = colors.ink, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(NbSpacing.sm))
        }
        val failText = stringResource(R.string.rules_test_fail)
        val okText = stringResource(R.string.rules_test_ok)
        val badRegexText = stringResource(R.string.rules_bad_regex)
        val unsupportedRegexText = stringResource(R.string.rules_unsupported_regex)
        NbOutlinedButton(stringResource(R.string.rules_test)) {
            val draft = draftRule(id, name, enabled, priority, messaging, packages, otp, includeBody, stop, cooldown, batch, destinationId, groups, masks)
            testJob?.cancel()
            testing = true
            var launched: Job? = null
            launched = scope.launch {
                try {
                    val hits = evaluateRuleAgainstRecent(draft, app.container.recent)
                    testNote = if (hits == 0) failText else okText.format(hits)
                } finally {
                    if (testJob == launched) testing = false
                }
            }
            testJob = launched
        }
        Spacer(Modifier.height(NbSpacing.md))
        NbButton(stringResource(R.string.rules_save)) {
            val regexError = validateRuleRegexes(groups, masks)
            if (regexError != null) {
                testNote = if (regexError == "unsupported_syntax") unsupportedRegexText else badRegexText
                return@NbButton
            }
            scope.launch {
                val draft = draftRule(id, name, enabled, priority, messaging, packages, otp, includeBody, stop, cooldown, batch, destinationId, groups, masks)
                app.container.db.dao().upsertRule(draft.toEntity())
                onBack()
            }
        }
        if (id != null) {
            Spacer(Modifier.height(NbSpacing.md))
            NbOutlinedButton(stringResource(R.string.rules_delete), danger = true) {
                askDelete = true
            }
        }
        Spacer(Modifier.height(NbSpacing.xl))
    }
    if (askDelete && id != null) {
        NbConfirmDialog(
            title = stringResource(R.string.rules_delete_confirm_title),
            body = stringResource(R.string.rules_delete_confirm_body),
            confirmLabel = stringResource(R.string.rules_delete),
            onConfirm = {
                askDelete = false
                scope.launch {
                    app.container.db.dao().deleteRule(id)
                    onBack()
                }
            },
            onDismiss = { askDelete = false },
        )
    }
}

@Composable
private fun fieldLabel(field: Field): String = when (field) {
    Field.BODY -> stringResource(R.string.field_body)
    Field.TITLE -> stringResource(R.string.field_title)
    Field.SENDER -> stringResource(R.string.field_sender)
    Field.PACKAGE -> stringResource(R.string.field_package)
    Field.CATEGORY -> stringResource(R.string.field_category)
    Field.CHANNEL_ID -> stringResource(R.string.field_channel)
    Field.IS_CONVERSATION -> stringResource(R.string.field_conversation)
}

@Composable
private fun opLabel(op: Op): String = when (op) {
    Op.CONTAINS -> stringResource(R.string.op_contains)
    Op.NOT_CONTAINS -> stringResource(R.string.op_not_contains)
    Op.EQ -> stringResource(R.string.op_eq)
    Op.NEQ -> stringResource(R.string.op_neq)
    Op.STARTS -> stringResource(R.string.op_starts)
    Op.ENDS -> stringResource(R.string.op_ends)
    Op.REGEX -> stringResource(R.string.op_regex)
    Op.NOT_REGEX -> stringResource(R.string.op_not_regex)
}

internal suspend fun evaluateRuleAgainstRecent(
    draft: Rule,
    recent: RecentRing,
    nowMs: Long = System.currentTimeMillis(),
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    onEvaluateSample: () -> Unit = {},
): Int = withContext(dispatcher) {
    var hits = 0
    for (sample in recent.snapshot()) {
        ensureActive()
        onEvaluateSample()
        val incoming = Incoming(
            packageName = sample.packageName,
            title = sample.title,
            sender = sample.sender,
            body = sample.body,
            category = sample.category,
            channelId = sample.channelId,
            isConversation = sample.isConversation,
            kind = sample.kind,
        )
        if (RuleEngine.evaluate(listOf(draft), incoming, nowMs).isNotEmpty()) {
            hits++
        }
    }
    hits
}

private fun draftRule(
    id: String?,
    name: String,
    enabled: Boolean,
    priority: String,
    messaging: Boolean,
    packages: String,
    otp: OtpPolicy,
    includeBody: Boolean,
    stop: Boolean,
    cooldown: String,
    batch: String,
    destinationId: String,
    groups: List<List<Condition>>,
    masks: List<MaskRule> = emptyList(),
): Rule {
    val cleaned = groups.map { group ->
        MatchGroup(group.filter { it.value.isNotBlank() })
    }.filter { it.all.isNotEmpty() }
    return Rule(
        id = id ?: Ulid.generate(),
        name = name.ifBlank { "Rule" },
        enabled = enabled,
        priority = priority.toIntOrNull() ?: 0,
        scopeKind = if (messaging) ScopeKind.MESSAGING else ScopeKind.APP,
        scopePackages = packages.split(" ", ",", "\n").map { it.trim() }.filter { it.isNotEmpty() },
        match = MatchExpr(cleaned),
        otpPolicy = otp,
        masks = masks,
        includeBody = includeBody,
        stopOnMatch = stop,
        cooldownSec = cooldown.toIntOrNull() ?: 0,
        batchWindowSec = batch.toIntOrNull() ?: 0,
        destinationId = destinationId,
    )
}

internal fun Rule.toEntity(): RuleEntity = RuleEntity(
    id = id,
    name = name,
    enabled = enabled,
    priority = priority,
    scopeKind = if (scopeKind == ScopeKind.MESSAGING) "messaging" else "app",
    scopePackages = CoreJson.encodeToString(ListSerializer(String.serializer()), scopePackages),
    matchJson = CoreJson.encodeToString(MatchExpr.serializer(), match),
    otpPolicy = when (otpPolicy) {
        OtpPolicy.PASS -> "pass"
        OtpPolicy.DROP -> "drop"
        OtpPolicy.MASK -> "mask"
    },
    maskJson = CoreJson.encodeToString(ListSerializer(MaskRule.serializer()), masks),
    includeBody = includeBody,
    cooldownSec = cooldownSec,
    batchWindowSec = batchWindowSec,
    destinationId = destinationId,
    stopOnMatch = stopOnMatch,
)

internal fun packagesOf(rule: RuleEntity): List<String> = try {
    CoreJson.decodeFromString(ListSerializer(String.serializer()), rule.scopePackages)
} catch (_: Exception) {
    emptyList()
}

internal data class HeaderDraft(
    val id: String,
    val name: String,
    val value: String,
    val secret: Boolean,
    val keepCipher: ByteArray?,
)

@Serializable
private data class SavedHeaderDraft(
    val id: String,
    val name: String,
    val value: String,
    val secret: Boolean,
    val keepCipherBase64: String? = null,
)

internal fun encodeRuleMasks(masks: List<MaskRule>): String =
    CoreJson.encodeToString(ListSerializer(MaskRule.serializer()), masks)

internal fun decodeRuleMasks(encoded: String): List<MaskRule> =
    runCatching { CoreJson.decodeFromString(ListSerializer(MaskRule.serializer()), encoded) }.getOrDefault(emptyList())

internal fun encodeRuleGroups(groups: List<List<Condition>>): String =
    CoreJson.encodeToString(MatchExpr.serializer(), MatchExpr(groups.map { MatchGroup(it) }))

internal fun decodeRuleGroups(encoded: String): List<List<Condition>> =
    runCatching {
        CoreJson.decodeFromString(MatchExpr.serializer(), encoded).any.map { it.all }
    }.getOrDefault(listOf(listOf(Condition(Field.BODY, Op.CONTAINS, ""))))

/**
 * Secret values never go into saved state as plain text. A typed secret is sealed with [seal]
 * (the Keystore box) and restored as a kept cipher, so rotation keeps it without exposing it.
 */
internal fun encodeHeaderDrafts(
    headers: List<HeaderDraft>,
    seal: ((String) -> ByteArray)? = null,
): String {
    val encoder = java.util.Base64.getEncoder()
    val saved = headers.map { draft ->
        val sealed = if (draft.secret && draft.value.isNotBlank() && seal != null) {
            runCatching { seal(draft.value) }.getOrNull()
        } else {
            null
        }
        SavedHeaderDraft(
            id = draft.id,
            name = draft.name,
            value = if (draft.secret) "" else draft.value,
            secret = draft.secret,
            keepCipherBase64 = (sealed ?: draft.keepCipher)?.let { encoder.encodeToString(it) },
        )
    }
    return CoreJson.encodeToString(ListSerializer(SavedHeaderDraft.serializer()), saved)
}

internal fun decodeHeaderDrafts(encoded: String): List<HeaderDraft> {
    val decoder = java.util.Base64.getDecoder()
    return runCatching {
        CoreJson.decodeFromString(ListSerializer(SavedHeaderDraft.serializer()), encoded).map { saved ->
            HeaderDraft(
                id = saved.id,
                name = saved.name,
                value = saved.value,
                secret = saved.secret,
                keepCipher = saved.keepCipherBase64?.let { decoder.decode(it) },
            )
        }
    }.getOrDefault(emptyList())
}

internal val RuleMasksSaver: Saver<List<MaskRule>, String> = Saver(
    save = { encodeRuleMasks(it) },
    restore = { decodeRuleMasks(it) },
)

internal val RuleGroupsSaver: Saver<List<List<Condition>>, String> = Saver(
    save = { encodeRuleGroups(it) },
    restore = { decodeRuleGroups(it) },
)

internal fun headerDraftsSaver(secrets: SecretBox): Saver<List<HeaderDraft>, String> = Saver(
    save = { encodeHeaderDrafts(it) { value -> secrets.encryptText(value) } },
    restore = { decodeHeaderDrafts(it) },
)

/** Keeps a secret text field across rotation as a Keystore cipher, never as plain text. */
internal fun sealedTextSaver(secrets: SecretBox): Saver<String, String> = Saver(
    save = { value ->
        if (value.isEmpty()) {
            ""
        } else {
            runCatching { java.util.Base64.getEncoder().encodeToString(secrets.encryptText(value)) }.getOrDefault("")
        }
    },
    restore = { saved ->
        if (saved.isEmpty()) {
            ""
        } else {
            runCatching { secrets.decryptText(java.util.Base64.getDecoder().decode(saved)) }.getOrDefault("")
        }
    },
)

internal fun validateRuleRegexes(groups: List<List<Condition>>, masks: List<MaskRule>): String? {
    for (cond in groups.flatten()) {
        if ((cond.op == Op.REGEX || cond.op == Op.NOT_REGEX) && cond.value.isNotBlank()) {
            SafeRegex.validate(cond.value)?.let { return it }
        }
    }
    for (mask in masks) {
        if (mask.regex.isNotBlank()) {
            SafeRegex.validate(mask.regex)?.let { return it }
        }
    }
    return null
}

internal fun validateRuleRegexes(rule: Rule): String? =
    validateRuleRegexes(rule.match.any.map { it.all }, rule.masks)

internal fun findIncompatibleRegexRules(rules: List<RuleEntity>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (entity in rules) {
        val core = entity.toCoreOrNull(CoreJson) ?: continue
        val err = validateRuleRegexes(core)
        if (err != null) out[entity.id] = err
    }
    return out
}

@Composable
fun DestinationsScreen(onBack: () -> Unit, onEdit: (String?) -> Unit) {
    val colors = LocalNbColors.current
    val app = LocalContext.current.applicationContext as NotiBridgeApp
    val rows by app.container.db.dao().observeDestinations().collectAsState(emptyList())
    Column(Modifier.fillMaxSize().background(colors.paper).padding(horizontal = NbSpacing.screenHorizontal)) {
        NbTopBar(title = stringResource(R.string.dest_title), onBack = onBack)
        Spacer(Modifier.height(NbSpacing.xs))
        Text(stringResource(R.string.dest_lead), color = colors.ink2, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(NbSpacing.lg))
        if (rows.isEmpty()) {
            Column(Modifier.weight(1f)) {
                EmptyCard(title = null, body = stringResource(R.string.dest_empty))
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NbSpacing.sm)) {
                items(rows, key = { row -> row.id }) { row ->
                    val host = runCatching { Uri.parse(row.url).host }.getOrNull().orEmpty()
                    val paused = row.pausedReason != null
                    NbCard(
                        onClick = { onEdit(row.id) },
                        onClickLabel = row.name,
                        contentPadding = PaddingValues(NbSpacing.lg),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NbIconBadge(
                                Icons.AutoMirrored.Filled.Send,
                                tint = if (row.enabled && !paused) colors.onAccent else colors.ink3,
                                background = if (row.enabled && !paused) colors.yellow else colors.subtle,
                                size = 36.dp,
                            )
                            Spacer(Modifier.width(NbSpacing.md))
                            Column(Modifier.weight(1f)) {
                                Text(row.name, color = colors.ink, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(host, color = colors.ink3, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(NbSpacing.sm))
                            when {
                                paused -> NbChip(stringResource(R.string.dest_paused), Tone.Danger)
                                !row.enabled -> NbChip(stringResource(R.string.home_off), Tone.Neutral)
                                else -> NbChip(stringResource(R.string.home_on), Tone.Success)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(NbSpacing.sm)) }
            }
        }
        Spacer(Modifier.height(NbSpacing.sm))
        NbButton(stringResource(R.string.dest_add), icon = Icons.Filled.Add) { onEdit(null) }
        Spacer(Modifier.height(NbSpacing.lg))
    }
}

@Composable
fun DestinationEditScreen(id: String?, onBack: () -> Unit) {
    WebhookEditor(
        id = id,
        primaryLabel = stringResource(R.string.dest_save),
        onPrimaryDone = {},
        showBack = true,
        onBack = onBack,
        stepLabel = null,
        intro = stringResource(R.string.dest_lead),
    )
}

@Composable
fun WebhookEditor(
    id: String?,
    primaryLabel: String,
    onPrimaryDone: () -> Unit,
    showBack: Boolean,
    onBack: () -> Unit,
    stepLabel: Int?,
    intro: String,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    var loaded by rememberSaveable(id) { mutableStateOf(false) }
    var name by rememberSaveable(id) { mutableStateOf("") }
    var url by rememberSaveable(id) { mutableStateOf("") }
    var method by rememberSaveable(id) { mutableStateOf("POST") }
    var enabled by rememberSaveable(id) { mutableStateOf(true) }
    var presetChoice by rememberSaveable(id) { mutableStateOf("custom") }
    var mode by rememberSaveable(id) { mutableStateOf("bearer") }
    var headerName by rememberSaveable(id) { mutableStateOf("X-Api-Key") }
    val sealedText = remember(app) { sealedTextSaver(app.container.secrets) }
    var keyInput by rememberSaveable(id, stateSaver = sealedText) { mutableStateOf("") }
    var hmacOn by rememberSaveable(id) { mutableStateOf(false) }
    var hmacSecret by rememberSaveable(id, stateSaver = sealedText) { mutableStateOf("") }
    var hmacStored by rememberSaveable(id) { mutableStateOf(false) }
    var cooldown by rememberSaveable(id) { mutableStateOf("0") }
    var cap by rememberSaveable(id) { mutableStateOf("60") }
    var timeout by rememberSaveable(id) { mutableStateOf("15000") }
    var template by rememberSaveable(id) { mutableStateOf("") }
    var headers by rememberSaveable(id, stateSaver = remember(app) { headerDraftsSaver(app.container.secrets) }) { mutableStateOf(listOf<HeaderDraft>()) }
    var testResult by remember(id) { mutableStateOf<TestConnectionResult>(TestConnectionResult.Idle) }
    var statusMessage by remember(id) { mutableStateOf("") }
    var statusIsError by remember(id) { mutableStateOf(false) }
    var paused by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var showMore by rememberSaveable(id) { mutableStateOf(false) }
    var savedId by rememberSaveable(id) { mutableStateOf(id) }
    var askDelete by remember { mutableStateOf(false) }
    var affectedRuleCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(id) {
        if (id != null && !loaded) {
            val row = app.container.db.dao().destination(id) ?: return@LaunchedEffect
            name = row.name
            url = row.url
            method = row.method
            enabled = row.enabled
            mode = modeOf(row.preset)
            presetChoice = if (mode == "bearer" && row.preset == "grok") "grok" else "custom"
            headerName = headerNameOf(row.preset)
            hmacOn = row.hmacEnabled
            hmacStored = row.hmacSecretCipher != null
            cooldown = row.cooldownSec.toString()
            cap = row.hourlyCap.toString()
            timeout = row.timeoutMs.toString()
            template = row.template.orEmpty()
            paused = row.pausedReason
            showMore = row.hmacEnabled || !row.template.isNullOrBlank() || row.method != "POST"
            headers = app.container.db.dao().headers(id).map { header ->
                HeaderDraft(
                    id = header.id,
                    name = header.name,
                    value = if (header.isSecret) "" else runCatching { app.container.secrets.decryptText(header.valueCipher) }.getOrDefault(""),
                    secret = header.isSecret,
                    keepCipher = if (header.isSecret) header.valueCipher else null,
                )
            }
            loaded = true
        }
    }
    val badJson = stringResource(R.string.dest_bad_json)
    val needUrl = stringResource(R.string.dest_need_url)
    val badHeader = stringResource(R.string.dest_bad_header)
    val savedText = stringResource(R.string.dest_saved)
    val testBody = stringResource(R.string.test_body)
    val testTitle = stringResource(R.string.test_title)
    val colors = LocalNbColors.current
    suspend fun persist(): String = saveDestination(
        app, savedId, name, url, method, enabled, mode, headerName, keyInput,
        hmacOn, hmacSecret, hmacStored, cooldown, cap, timeout, template, headers, paused,
    )
    WebhookForm(
        title = stringResource(R.string.dest_title),
        body = intro,
        step = stepLabel,
        preset = presetChoice,
        onPreset = { next ->
            presetChoice = next
            if (next == "grok") {
                mode = "bearer"
                method = "POST"
            }
        },
        url = url,
        onUrl = { url = it },
        key = keyInput,
        onKey = { keyInput = it },
        keyStored = headers.any { draft ->
            draft.keepCipher != null && when (mode) {
                "header" -> draft.name.equals(headerName, true)
                else -> draft.name.equals("Authorization", true)
            }
        },
        mode = mode,
        onMode = {
            mode = it
            if (it != "bearer") presetChoice = "custom"
            if (it == "manual") showMore = true
        },
        headerName = headerName,
        onHeaderName = { headerName = it },
        testResult = testResult,
        statusMessage = statusMessage,
        statusIsError = statusIsError,
        advancedOpen = showMore,
        onToggleAdvanced = { showMore = !showMore },
        onTest = {
            val validation = validateDestinationInput(url, mode, headerName, keyInput, headers)
            if (validation != null) {
                testResult = TestConnectionResult.Idle
                statusMessage = when (validation) {
                    DestinationValidationError.INVALID_URL -> needUrl
                    DestinationValidationError.INVALID_HEADER -> badHeader
                }
                statusIsError = true
                view.performHapticFeedback(HapticFeedbackConstants.REJECT)
                return@WebhookForm
            }
            val clean = WebhookRequests.normalizeUrl(url)
            url = clean
            statusMessage = ""
            statusIsError = false
            testResult = TestConnectionResult.Running
            scope.launch {
                val result = try {
                    savedId = persist()
                    val current = savedId
                    if (current == null) {
                        TestConnectionResult.Failure(WebhookRequests.describe(400, "config", null))
                    } else {
                        testDestinationResult(app, current, testTitle, testBody)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    TestConnectionResult.Failure(WebhookRequests.describe(400, "config", error.message))
                }
                testResult = result
                if (result is TestConnectionResult.Success) {
                    app.container.settings.setConnectionTested(true)
                } else {
                    view.performHapticFeedback(HapticFeedbackConstants.REJECT)
                }
            }
        },
        primary = primaryLabel,
        onPrimary = {
            if (template.isNotBlank() && TemplateRenderer.looksLikeJson(template) && !TemplateRenderer.jsonWellFormed(stripTokens(template))) {
                statusMessage = badJson
                statusIsError = true
                return@WebhookForm
            }
            val validation = validateDestinationInput(url, mode, headerName, keyInput, headers)
            if (validation != null) {
                statusMessage = when (validation) {
                    DestinationValidationError.INVALID_URL -> needUrl
                    DestinationValidationError.INVALID_HEADER -> badHeader
                }
                statusIsError = true
                view.performHapticFeedback(HapticFeedbackConstants.REJECT)
                return@WebhookForm
            }
            val clean = WebhookRequests.normalizeUrl(url)
            url = clean
            scope.launch {
                savedId = persist()
                if (enabled && paused == null) {
                    app.container.scheduler.enqueue(0L)
                }
                statusMessage = savedText
                statusIsError = false
                onPrimaryDone()
            }
        },
        showBack = showBack,
        onBack = onBack,
        advanced = {
            if (paused != null) {
                Text(stringResource(R.string.dest_paused), color = colors.danger, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(NbSpacing.xs))
                NbOutlinedButton(stringResource(R.string.dest_resume)) {
                    scope.launch {
                        val target = savedId ?: return@launch
                        app.container.db.dao().setPaused(target, null)
                        app.container.db.dao().resumeQueue(target, System.currentTimeMillis())
                        app.container.scheduler.enqueue(0L)
                        paused = null
                    }
                }
                Spacer(Modifier.height(NbSpacing.md))
            }
            NbField(name, { name = it }, stringResource(R.string.dest_name), supportingText = stringResource(R.string.dest_name_help))
            Spacer(Modifier.height(NbSpacing.md))
            SectionLabel(stringResource(R.string.dest_method))
            NbSegmentedSelector(
                options = listOf("POST" to "POST", "PUT" to "PUT", "PATCH" to "PATCH"),
                selected = method,
                onSelect = { method = it },
            )
            Spacer(Modifier.height(NbSpacing.md))
            NbField(
                value = cap,
                onValue = { cap = it },
                label = stringResource(R.string.dest_cap),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(NbSpacing.sm))
            NbField(
                value = cooldown,
                onValue = { cooldown = it },
                label = stringResource(R.string.dest_cooldown),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(NbSpacing.sm))
            NbField(
                value = timeout,
                onValue = { timeout = it },
                label = stringResource(R.string.dest_timeout),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(NbSpacing.md))
            headers.forEachIndexed { index, header ->
                val hidden = when (mode) {
                    "bearer" -> header.name.equals("Authorization", true)
                    "header" -> header.name.equals(headerName, true)
                    else -> false
                }
                if (hidden) return@forEachIndexed
                Spacer(Modifier.height(NbSpacing.sm))
                NbField(
                    header.name,
                    { value -> headers = headers.replace(index) { it.copy(name = value) } },
                    stringResource(R.string.dest_header_name),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                )
                Spacer(Modifier.height(NbSpacing.xs))
                NbField(
                    header.value,
                    { value -> headers = headers.replace(index) { it.copy(value = value, keepCipher = null) } },
                    if (header.secret && header.keepCipher != null && header.value.isBlank()) {
                        stringResource(R.string.dest_key_set)
                    } else {
                        stringResource(R.string.dest_header_value)
                    },
                    secret = header.secret,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                )
                TextLink(stringResource(R.string.dest_remove_header), danger = true) {
                    headers = headers.filterIndexed { i, _ -> i != index }
                }
            }
            TextLink(stringResource(R.string.dest_add_header)) {
                headers = headers + HeaderDraft(Ulid.generate(), "", "", secret = true, keepCipher = null)
            }
            NbDivider()
            NbSwitchRow(
                title = stringResource(R.string.dest_hmac),
                detail = stringResource(R.string.dest_hmac_help),
                checked = hmacOn,
                onCheckedChange = { hmacOn = it },
            )
            if (hmacOn) {
                NbField(hmacSecret, { hmacSecret = it }, stringResource(R.string.dest_hmac_secret), secret = true)
                Spacer(Modifier.height(NbSpacing.sm))
            }
            NbField(template, { template = it }, stringResource(R.string.dest_template))
            NbSwitchRow(
                title = stringResource(R.string.dest_enabled),
                checked = enabled,
                onCheckedChange = { enabled = it },
            )
            if (savedId != null && stepLabel == null) {
                Spacer(Modifier.height(NbSpacing.md))
                NbOutlinedButton(stringResource(R.string.dest_delete), danger = true) {
                    val target = savedId ?: return@NbOutlinedButton
                    scope.launch {
                        affectedRuleCount = app.container.db.dao().countRulesForDestination(target)
                        askDelete = true
                    }
                }
            }
        },
    )
    if (askDelete) {
        val deleteBody = if (affectedRuleCount > 0) {
            stringResource(R.string.dest_delete_confirm_body_count, affectedRuleCount)
        } else {
            stringResource(R.string.dest_delete_confirm_body_none)
        }
        NbConfirmDialog(
            title = stringResource(R.string.dest_delete_confirm_title),
            body = deleteBody,
            confirmLabel = stringResource(R.string.dest_delete),
            onConfirm = {
                askDelete = false
                val target = savedId ?: return@NbConfirmDialog
                scope.launch {
                    app.container.db.dao().deleteDestinationAndDetachRules(target)
                    onBack()
                }
            },
            onDismiss = { askDelete = false },
        )
    }
}

private fun modeOf(preset: String): String = when {
    preset == "manual" || preset == "none" -> "manual"
    preset == "header" || preset.startsWith("header:") -> "header"
    else -> "bearer"
}

private fun headerNameOf(preset: String): String =
    if (preset.startsWith("header:")) preset.removePrefix("header:").ifBlank { "X-Api-Key" } else "X-Api-Key"

private fun stripTokens(template: String): String =
    template.replace(Regex("\\{\\{\\s*[a-zA-Z0-9_.]+\\s*}}"), "0")

private fun <T> List<T>.replace(index: Int, block: (T) -> T): List<T> =
    mapIndexed { i, item -> if (i == index) block(item) else item }

internal suspend fun saveDestination(
    app: NotiBridgeApp,
    id: String?,
    name: String,
    url: String,
    method: String,
    enabled: Boolean,
    mode: String,
    headerName: String,
    grokKey: String,
    hmacOn: Boolean,
    hmacSecret: String,
    hmacStored: Boolean,
    cooldown: String,
    cap: String,
    timeout: String,
    template: String,
    headers: List<HeaderDraft>,
    paused: String?,
): String {
    val dao = app.container.db.dao()
    val destId = id ?: Ulid.generate()
    val existing = if (id != null) dao.destination(id) else null
    val cleanUrl = WebhookRequests.normalizeUrl(url)
    val key = WebhookRequests.normalizeKey(grokKey)
    val secretCipher = when {
        hmacSecret.isNotBlank() -> app.container.secrets.encryptText(hmacSecret)
        hmacOn && hmacStored -> existing?.hmacSecretCipher
        else -> null
    }
    val preset = when (mode) {
        "manual" -> "manual"
        "header" -> "header:${headerName.trim().ifBlank { "X-Api-Key" }}"
        else -> "bearer"
    }
    val destination = DestinationEntity(
        id = destId,
        name = name.ifBlank { cleanUrl },
        url = cleanUrl,
        method = method,
        enabled = enabled,
        preset = preset,
        timeoutMs = timeout.toIntOrNull()?.coerceIn(1000, 60_000) ?: 15_000,
        hmacEnabled = hmacOn && secretCipher != null,
        hmacSecretCipher = secretCipher,
        pausedReason = paused,
        cooldownSec = cooldown.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        hourlyCap = cap.toIntOrNull()?.coerceAtLeast(1) ?: 60,
        template = template.ifBlank { null },
    )
    val autoName = when (mode) {
        "bearer" -> "Authorization"
        "header" -> headerName.trim().ifBlank { "X-Api-Key" }
        else -> ""
    }
    val rest = headers.filter { draft ->
        draft.name.isNotBlank() && !draft.name.equals(autoName, true)
    }
    val auto = when (mode) {
        "manual" -> null
        else -> {
            val previous = headers.firstOrNull { it.name.equals(autoName, true) }
            when {
                key.isNotBlank() && mode == "bearer" ->
                    HeaderDraft(Ulid.generate(), "Authorization", "Bearer $key", true, null)
                key.isNotBlank() ->
                    HeaderDraft(Ulid.generate(), autoName, key, true, null)
                previous != null && (previous.value.isNotBlank() || previous.keepCipher != null) -> previous
                else -> null
            }
        }
    }
    val headerEntities = (listOfNotNull(auto) + rest).map { header ->
        val cipher = when {
            header.value.isNotBlank() -> app.container.secrets.encryptText(header.value)
            header.keepCipher != null -> header.keepCipher
            else -> app.container.secrets.encryptText("")
        }
        HeaderEntity(
            id = header.id.ifBlank { Ulid.generate() },
            destinationId = destId,
            name = header.name.trim(),
            valueCipher = cipher,
            isSecret = header.secret,
        )
    }
    dao.saveDestinationAtomically(destination, headerEntities)
    return destId
}

internal enum class DestinationValidationError {
    INVALID_URL,
    INVALID_HEADER,
}

internal fun validateDestinationInput(
    url: String,
    mode: String,
    headerName: String,
    grokKey: String,
    headers: List<HeaderDraft>,
): DestinationValidationError? {
    if (WebhookRequests.parseHttpsUrl(url) == null) return DestinationValidationError.INVALID_URL
    val key = WebhookRequests.normalizeKey(grokKey)
    val autoName = when (mode) {
        "bearer" -> "Authorization"
        "header" -> headerName.trim().ifBlank { "X-Api-Key" }
        else -> ""
    }
    if (mode == "header" && !WebhookRequests.isValidHeaderName(autoName)) {
        return DestinationValidationError.INVALID_HEADER
    }
    if (key.isNotBlank()) {
        val valid = when (mode) {
            "bearer" -> WebhookRequests.isValidHeader("Authorization", "Bearer $key")
            "header" -> WebhookRequests.isValidHeader(autoName, key)
            else -> true
        }
        if (!valid) return DestinationValidationError.INVALID_HEADER
    }
    for (draft in headers) {
        if (draft.name.isBlank() && draft.value.isBlank()) continue
        if (autoName.isNotEmpty() && draft.name.equals(autoName, ignoreCase = true)) continue
        if (!WebhookRequests.isValidHeaderName(draft.name)) return DestinationValidationError.INVALID_HEADER
        if (draft.value.isNotBlank() && !WebhookRequests.isValidHeader(draft.name, draft.value)) {
            return DestinationValidationError.INVALID_HEADER
        }
    }
    return null
}

internal suspend fun testDestination(app: NotiBridgeApp, id: String, title: String, bodyText: String): String =
    when (val result = testDestinationResult(app, id, title, bodyText)) {
        is TestConnectionResult.Success -> result.message
        is TestConnectionResult.Failure -> result.message
        TestConnectionResult.Idle, TestConnectionResult.Running -> WebhookRequests.describe(400, "config", null)
    }

internal suspend fun testDestinationResult(
    app: NotiBridgeApp,
    id: String,
    title: String,
    bodyText: String,
): TestConnectionResult {
    return try {
        val dao = app.container.db.dao()
        val destination = dao.destination(id)
            ?: return TestConnectionResult.Failure(WebhookRequests.describe(null, "config", null))
        val parsedUrl = WebhookRequests.parseHttpsUrl(destination.url)
            ?: return TestConnectionResult.Failure(WebhookRequests.describe(400, "config", null))
        val clean = parsedUrl.toString()
        val now = System.currentTimeMillis()
        val bytes = PayloadBuilder.build(
            PayloadInput(
                eventId = Ulid.generate(now),
                kind = EventKind.APP,
                packageName = app.packageName,
                appLabel = app.getString(R.string.app_name),
                category = "",
                conversationKey = "test",
                sender = title,
                title = title,
                body = bodyText,
                bodyTruncated = false,
                postedAtMs = now,
                capturedAtMs = now,
                sentAtMs = now,
                attempt = 1,
                otpDetected = false,
                masked = false,
                contentHiddenByOs = false,
                ruleId = "test",
                ruleName = title,
                deviceName = app.container.settings.current().deviceName,
                appVersion = BuildConfig.VERSION_NAME,
                androidSdk = Build.VERSION.SDK_INT,
            ),
        )
        val stored = LinkedHashMap<String, String>()
        dao.headers(id).forEach { header ->
            val value = runCatching { app.container.secrets.decryptText(header.valueCipher) }.getOrNull() ?: return@forEach
            if (value.isNotBlank()) stored[header.name] = value
        }
        val timestamp = now / 1000
        var signature: String? = null
        if (destination.hmacEnabled) {
            val secret = destination.hmacSecretCipher?.let { runCatching { app.container.secrets.decryptText(it) }.getOrNull() }.orEmpty()
            if (secret.isNotBlank()) signature = Signer.sign(secret, timestamp, bytes)
        }
        val headers = WebhookRequests.jsonHeaders(
            key = null,
            stored = stored,
            timestampSec = timestamp,
            signature = signature,
            userAgent = "NotiBridge/${BuildConfig.VERSION_NAME}",
        )
        val wire = withContext(Dispatchers.IO) {
            app.container.webhook.sendSuspend(clean, destination.method, bytes, headers, destination.timeoutMs)
        }
        TestConnectionResult.fromResponse(wire.attempt.httpCode, wire.errorClass, wire.snippet)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        TestConnectionResult.Failure(WebhookRequests.describe(400, "config", error.message))
    }
}

private enum class SettingsPicker {
    THEME,
    RETENTION,
    RETRIES,
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (Screen) -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val scope = rememberCoroutineScope()
    val settings by app.container.settings.flow.collectAsState(app.container.settings.current())
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }
    var openPicker by remember { mutableStateOf<SettingsPicker?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = exportConfig(context, app, uri)
                if (ok) {
                    note = context.getString(R.string.settings_export_done)
                    noteIsError = false
                } else {
                    note = context.getString(R.string.settings_export_failed)
                    noteIsError = true
                }
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val outcome = importConfig(context, app, uri)
                val formatted = formatImportOutcome(context, outcome)
                note = formatted.first
                noteIsError = formatted.second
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
        NbTopBar(title = stringResource(R.string.settings_title), onBack = onBack)
        SectionLabel(stringResource(R.string.settings_section_general))
        NbGroup {
            SettingRow(stringResource(R.string.settings_theme_row), themeLabel(settings.theme)) {
                openPicker = SettingsPicker.THEME
            }
            NbDivider()
            SettingRow(stringResource(R.string.settings_retention_row), stringResource(R.string.settings_days, settings.bodyRetentionDays)) {
                openPicker = SettingsPicker.RETENTION
            }
            NbDivider()
            SettingRow(stringResource(R.string.settings_retry_row), stringResource(R.string.settings_retry_value, settings.maxAttempts)) {
                openPicker = SettingsPicker.RETRIES
            }
        }
        SectionLabel(stringResource(R.string.settings_section_privacy))
        NbGroup {
            NbSwitchRow(
                title = stringResource(R.string.settings_exclude),
                checked = settings.excludeBody,
                onCheckedChange = { scope.launch { app.container.settings.setExcludeBody(it) } },
            )
            NbDivider()
            NbSwitchRow(
                title = stringResource(R.string.settings_quiet),
                detail = stringResource(R.string.settings_quiet_help),
                checked = settings.quietEnabled,
                onCheckedChange = {
                    scope.launch {
                        app.container.settings.setQuiet(it, settings.quietStartMinute, settings.quietEndMinute)
                    }
                },
            )
        }
        SectionLabel(stringResource(R.string.settings_section_backup))
        NbGroup {
            SettingRow(stringResource(R.string.settings_export), stringResource(R.string.settings_export_note)) { export.launch("notibridge.json") }
            NbDivider()
            SettingRow(stringResource(R.string.settings_import), stringResource(R.string.settings_import_note)) {
                import.launch(arrayOf("application/json", "*/*"))
            }
        }
        if (note.isNotBlank()) {
            Spacer(Modifier.height(NbSpacing.md))
            StatusBanner(note, if (noteIsError) Tone.Danger else Tone.Success)
        }
        SectionLabel(stringResource(R.string.settings_section_help))
        NbGroup {
            SettingRow(stringResource(R.string.settings_diag), stringResource(R.string.settings_diag_sub)) { onOpen(Screen.Diagnostics) }
            NbDivider()
            SettingRow(stringResource(R.string.settings_about), stringResource(R.string.settings_version, BuildConfig.VERSION_NAME)) { onOpen(Screen.License) }
        }
        Spacer(Modifier.height(NbSpacing.xl))
    }
    when (openPicker) {
        SettingsPicker.THEME -> NbRadioSheetPicker(
            title = stringResource(R.string.settings_theme_row),
            options = listOf(
                RadioOption(BridgeSettings.THEME_SYSTEM, stringResource(R.string.settings_theme_system)),
                RadioOption(BridgeSettings.THEME_LIGHT, stringResource(R.string.settings_theme_light)),
                RadioOption(BridgeSettings.THEME_DARK, stringResource(R.string.settings_theme_dark)),
            ),
            selected = settings.theme,
            onSelect = { next -> scope.launch { app.container.settings.setTheme(next) } },
            onDismiss = { openPicker = null },
        )
        SettingsPicker.RETENTION -> NbRadioSheetPicker(
            title = stringResource(R.string.settings_retention_row),
            options = listOf(1, 7, 30).map { days ->
                RadioOption(days, stringResource(R.string.settings_days, days))
            },
            selected = settings.bodyRetentionDays,
            onSelect = { next -> scope.launch { app.container.settings.setBodyRetentionDays(next) } },
            onDismiss = { openPicker = null },
        )
        SettingsPicker.RETRIES -> NbRadioSheetPicker(
            title = stringResource(R.string.settings_retry_row),
            options = listOf(3, 5, 7, 9).map { count ->
                RadioOption(count, stringResource(R.string.settings_retry_value, count))
            },
            selected = settings.maxAttempts,
            onSelect = { next -> scope.launch { app.container.settings.setMaxAttempts(next) } },
            onDismiss = { openPicker = null },
        )
        null -> Unit
    }
}

@Composable
private fun themeLabel(theme: String): String = when (theme) {
    BridgeSettings.THEME_LIGHT -> stringResource(R.string.settings_theme_light)
    BridgeSettings.THEME_DARK -> stringResource(R.string.settings_theme_dark)
    else -> stringResource(R.string.settings_theme_system)
}

@Composable
fun DiagnosticsScreen(onBack: () -> Unit, onOpen: (Screen) -> Unit = {}) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val app = context.applicationContext as NotiBridgeApp
    val settings by app.container.settings.flow.collectAsState(app.container.settings.current())
    val dao = app.container.db.dao()
    val pending by dao.observePending().collectAsState(0)
    val apps by dao.observeApps().collectAsState(emptyList())
    val rules by dao.observeRules().collectAsState(emptyList())
    val destinations by dao.observeDestinations().collectAsState(emptyList())
    var oldest by remember { mutableStateOf<Long?>(null) }
    var lastEvent by remember { mutableStateOf<Long?>(null) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(pending) {
        oldest = dao.oldestQueuedAt()
        lastEvent = dao.latestEventAt()
    }
    val access = listenerEnabled(context)
    val battery = batteryFree(context)
    val online = remember { online(context) }
    val missingWebhook = hasMissingWebhook(rules, destinations)
    val noActiveRules = hasEnabledAppsWithoutActiveRules(apps, rules)
    val incompatibleRules = remember(rules) { findIncompatibleRegexRules(rules) }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        NbTopBar(title = stringResource(R.string.diag_title), onBack = onBack)
        Spacer(Modifier.height(NbSpacing.xs))
        NbGroup {
        DiagLine(stringResource(R.string.diag_access), if (access) stringResource(R.string.diag_ok) else stringResource(R.string.diag_access_bad), access) { openListenerSettings(context) }
        NbDivider()
        DiagLine(stringResource(R.string.diag_listener), if (settings.listenerConnected) stringResource(R.string.diag_ok) else stringResource(R.string.diag_access_bad), settings.listenerConnected) { openListenerSettings(context) }
        NbDivider()
        DiagLine(stringResource(R.string.diag_battery), if (battery) stringResource(R.string.diag_ok) else stringResource(R.string.diag_battery_bad), battery) { openBattery(context) }
        NbDivider()
        DiagLine(stringResource(R.string.diag_network), if (online) stringResource(R.string.diag_online) else stringResource(R.string.diag_offline), online) {
            runCatching {
                context.startActivity(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        NbDivider()
        val queueText = oldest?.let { stringResource(R.string.diag_queue_age, relativeTime(it)) } ?: stringResource(R.string.diag_queue_empty)
        DiagLine(stringResource(R.string.diag_queue), "$pending  $queueText", pending < 100) { onOpen(Screen.Activity) }
        NbDivider()
        val lastText = lastEvent?.let { relativeTime(it) } ?: stringResource(R.string.diag_none)
        DiagLine(stringResource(R.string.diag_last), lastText, true) { onOpen(Screen.Activity) }
        if (missingWebhook) {
            NbDivider()
            DiagLine(
                stringResource(R.string.diag_webhook),
                stringResource(R.string.diag_missing_webhook),
                false,
            ) { openWebhook(destinations, onOpen) }
        }
        if (noActiveRules) {
            NbDivider()
            DiagLine(
                stringResource(R.string.diag_rules),
                stringResource(R.string.diag_no_active_rules),
                false,
            ) { onOpen(Screen.Rules) }
        }
        if (incompatibleRules.isNotEmpty()) {
            NbDivider()
            DiagLine(
                stringResource(R.string.diag_regex),
                stringResource(R.string.diag_incompatible_regex, incompatibleRules.size),
                false,
            ) { onOpen(Screen.Rules) }
        }
        }
        Spacer(Modifier.height(NbSpacing.md))
        NbCard(color = colors.subtle, contentPadding = PaddingValues(NbSpacing.lg)) {
            Text(stringResource(R.string.diag_types), color = colors.ink2, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(NbSpacing.md))
            Text(stringResource(R.string.diag_force_stop), color = colors.ink2, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(NbSpacing.lg))
        NbOutlinedButton(stringResource(R.string.diag_copy)) {
            val text = buildString {
                appendLine("access=$access")
                appendLine("listener=${settings.listenerConnected}")
                appendLine("battery=$battery")
                appendLine("network=$online")
                appendLine("queue=$pending")
                appendLine("enabledApps=${apps.count { it.enabled }}")
                appendLine("activeRules=${rules.count { it.enabled }}")
                appendLine("missingWebhook=$missingWebhook")
                appendLine("incompatibleRegexRules=${incompatibleRules.size}")
                appendLine("sdk=${Build.VERSION.SDK_INT}")
            }
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("notibridge", text))
            copied = true
        }
        if (copied) {
            Spacer(Modifier.height(NbSpacing.sm))
            StatusBanner(stringResource(R.string.diag_copied), Tone.Success)
        }
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
private fun DiagLine(label: String, value: String, ok: Boolean, onClick: () -> Unit) {
    val colors = LocalNbColors.current
    val okColor = if (colors.dark) colors.mint else androidx.compose.ui.graphics.Color(0xFF2E8B67)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = LocalGroupInset.current, vertical = NbSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (ok) colors.mintSoft else colors.dangerSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (ok) Icons.Filled.Check else Icons.Filled.Close,
                contentDescription = null,
                tint = if (ok) okColor else colors.danger,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(NbSpacing.md))
        Column(Modifier.weight(1f)) {
            Text(label, color = colors.ink3, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(2.dp))
            Text(value, color = if (ok) colors.ink else colors.danger, style = MaterialTheme.typography.bodyLarge)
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
fun LicenseScreen(onBack: () -> Unit) {
    val colors = LocalNbColors.current
    val context = LocalContext.current
    val license = remember {
        runCatching { context.assets.open("licenses/OFL-Pretendard.txt").bufferedReader().readText() }.getOrDefault("")
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        NbTopBar(title = stringResource(R.string.settings_about), onBack = onBack)
        NbCard {
            LineFlower(size = 56.dp)
            Spacer(Modifier.height(NbSpacing.lg))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, color = colors.ink)
            Spacer(Modifier.height(NbSpacing.xs))
            Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), color = colors.ink2, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(NbSpacing.md))
            NbChip(stringResource(R.string.settings_font), Tone.Neutral, dot = false)
        }
        Spacer(Modifier.height(NbSpacing.md))
        NbCard(color = colors.subtle) {
            Text(license, color = colors.ink2, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

private fun online(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val network = manager.activeNetwork ?: return false
    val caps = manager.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

@Serializable
private data class ExportFile(
    val version: Int = 1,
    val destinations: List<ExportDest> = emptyList(),
    val rules: List<Rule> = emptyList(),
    val apps: List<ExportApp> = emptyList(),
)

@Serializable
private data class ExportDest(
    val id: String,
    val name: String,
    val url: String,
    val method: String,
    val enabled: Boolean,
    val preset: String,
    val timeoutMs: Int,
    val cooldownSec: Int,
    val hourlyCap: Int,
    val template: String? = null,
    val headerNames: List<String> = emptyList(),
)

@Serializable
private data class ExportApp(
    val packageName: String,
    val label: String,
    val enabled: Boolean,
    val role: String,
)

internal enum class ImportFailureReason {
    READ_FAILED,
    INVALID_FORMAT,
    INVALID_URL,
    INVALID_REGEX,
    UNSUPPORTED_REGEX,
    WRITE_FAILED,
}

internal sealed interface ImportOutcome {
    data class Success(
        val destinations: Int,
        val rules: Int,
        val apps: Int,
        val needsCredentialReentry: Boolean,
        val missingDestinationRules: Int,
    ) : ImportOutcome

    data class Failure(val reason: ImportFailureReason) : ImportOutcome
}

private suspend fun exportConfig(context: Context, app: NotiBridgeApp, uri: Uri): Boolean = runCatching {
    val dao = app.container.db.dao()
    val destinations = dao.destinations().map { row ->
        ExportDest(
            id = row.id,
            name = row.name,
            url = row.url,
            method = row.method,
            enabled = row.enabled,
            preset = row.preset,
            timeoutMs = row.timeoutMs,
            cooldownSec = row.cooldownSec,
            hourlyCap = row.hourlyCap,
            template = row.template,
            headerNames = dao.headers(row.id).map { it.name },
        )
    }
    val rules = dao.rules().mapNotNull { it.toCoreOrNull(CoreJson) }
    val apps = dao.observeApps().first().map { ExportApp(it.packageName, it.label, it.enabled, it.role) }
    val file = ExportFile(destinations = destinations, rules = rules, apps = apps)
    val json = CoreJson.encodeToString(ExportFile.serializer(), file)
    withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openOutputStream(uri) ?: error("cannot open output stream")
        stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
    }
}.isSuccess

internal suspend fun importConfigJson(text: String, dao: app.notibridge.storage.BridgeDao): ImportOutcome {
    if (text.isBlank()) return ImportOutcome.Failure(ImportFailureReason.INVALID_FORMAT)
    val file = runCatching { CoreJson.decodeFromString(ExportFile.serializer(), text) }.getOrNull()
        ?: return ImportOutcome.Failure(ImportFailureReason.INVALID_FORMAT)
    if (file.version < 1) return ImportOutcome.Failure(ImportFailureReason.INVALID_FORMAT)
    for (dest in file.destinations) {
        if (WebhookRequests.parseHttpsUrl(dest.url) == null) {
            return ImportOutcome.Failure(ImportFailureReason.INVALID_URL)
        }
    }
    for (rule in file.rules) {
        val regexError = validateRuleRegexes(rule)
        if (regexError != null) {
            val reason = if (regexError == "unsupported_syntax") {
                ImportFailureReason.UNSUPPORTED_REGEX
            } else {
                ImportFailureReason.INVALID_REGEX
            }
            return ImportOutcome.Failure(reason)
        }
    }
    val now = System.currentTimeMillis()
    val destEntities = file.destinations.map { row ->
        DestinationEntity(
            id = row.id,
            name = row.name,
            url = row.url,
            method = row.method,
            enabled = row.enabled,
            preset = row.preset,
            timeoutMs = row.timeoutMs,
            hmacEnabled = false,
            hmacSecretCipher = null,
            pausedReason = null,
            cooldownSec = row.cooldownSec,
            hourlyCap = row.hourlyCap,
            template = row.template,
        )
    }
    val ruleEntities = file.rules.map { it.toEntity() }
    val appEntities = file.apps.map { row ->
        AppSelectionEntity(row.packageName, row.label, row.enabled, row.role, now)
    }
    val summary = runCatching {
        dao.importBackupAtomically(destEntities, ruleEntities, appEntities)
    }.getOrNull() ?: return ImportOutcome.Failure(ImportFailureReason.WRITE_FAILED)
    return ImportOutcome.Success(
        destinations = file.destinations.size,
        rules = file.rules.size,
        apps = file.apps.size,
        needsCredentialReentry = summary.newDestinations > 0,
        missingDestinationRules = summary.missingDestinationRules,
    )
}

private suspend fun importConfig(context: Context, app: NotiBridgeApp, uri: Uri): ImportOutcome {
    val text = runCatching {
        withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }
    }.getOrNull() ?: return ImportOutcome.Failure(ImportFailureReason.READ_FAILED)
    return importConfigJson(text, app.container.db.dao())
}

internal fun formatImportOutcome(context: Context, outcome: ImportOutcome): Pair<String, Boolean> = when (outcome) {
    is ImportOutcome.Failure -> when (outcome.reason) {
        ImportFailureReason.READ_FAILED -> context.getString(R.string.settings_import_read_failed) to true
        ImportFailureReason.INVALID_FORMAT -> context.getString(R.string.settings_import_invalid) to true
        ImportFailureReason.INVALID_URL -> context.getString(R.string.settings_import_bad_url) to true
        ImportFailureReason.INVALID_REGEX -> context.getString(R.string.settings_import_bad_regex) to true
        ImportFailureReason.UNSUPPORTED_REGEX -> context.getString(R.string.settings_import_unsupported_regex) to true
        ImportFailureReason.WRITE_FAILED -> context.getString(R.string.settings_import_write_failed) to true
    }
    is ImportOutcome.Success -> {
        val parts = mutableListOf(
            context.getString(R.string.settings_import_done, outcome.destinations, outcome.rules, outcome.apps),
        )
        if (outcome.needsCredentialReentry) {
            parts.add(context.getString(R.string.settings_import_reenter_keys))
        }
        if (outcome.missingDestinationRules > 0) {
            parts.add(context.getString(R.string.settings_import_missing_dest, outcome.missingDestinationRules))
        }
        parts.joinToString("\n") to (outcome.missingDestinationRules > 0)
    }
}
