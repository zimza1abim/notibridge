package app.notibridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.notibridge.NotiBridgeApp
import app.notibridge.R
import app.notibridge.core.FilterWord
import app.notibridge.core.Incoming
import app.notibridge.core.MatchExpr
import app.notibridge.core.OtpPolicy
import app.notibridge.core.Rule
import app.notibridge.core.RuleEngine
import app.notibridge.core.SimpleFilter
import app.notibridge.core.WordPlace
import app.notibridge.core.plusTyped
import app.notibridge.pipeline.RecentRing
import app.notibridge.storage.DestinationEntity
import app.notibridge.theme.LocalNbColors
import app.notibridge.theme.NbRadius
import app.notibridge.theme.NbSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val FilterWordsSaver: Saver<List<FilterWord>, Any> = listSaver(
    save = { words -> words.flatMap { listOf(it.text, it.place.name) } },
    restore = { saved -> saved.chunked(2).map { (text, place) -> FilterWord(text, WordPlace.valueOf(place)) } },
)

/** Plain-language settings for one app. Anything it does not show is kept from [rule] unchanged. */
@Composable
internal fun EasyRuleScreen(
    rule: Rule,
    filter: SimpleFilter,
    title: String,
    destinations: List<DestinationEntity>,
    recent: RecentRing,
    onSave: (Rule) -> Unit,
    onExpert: (Rule) -> Unit,
    onBack: () -> Unit,
) {
    val colors = LocalNbColors.current
    val scope = rememberCoroutineScope()
    var enabled by rememberSaveable { mutableStateOf(rule.enabled) }
    var pick by rememberSaveable { mutableStateOf(filter.only.isNotEmpty()) }
    var only by rememberSaveable(stateSaver = FilterWordsSaver) { mutableStateOf(filter.only) }
    var except by rememberSaveable(stateSaver = FilterWordsSaver) { mutableStateOf(filter.except) }
    var typedOnly by rememberSaveable { mutableStateOf("") }
    var typedExcept by rememberSaveable { mutableStateOf("") }
    var includeBody by rememberSaveable { mutableStateOf(rule.includeBody) }
    var otp by rememberSaveable { mutableStateOf(rule.otpPolicy) }
    var destinationId by rememberSaveable { mutableStateOf(rule.destinationId) }
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }

    val needWord = stringResource(R.string.easy_need_word)
    val checkNone = stringResource(R.string.easy_check_none)
    val checkResult = stringResource(R.string.easy_check_result)

    /** Null when "only some" is chosen without any word: saving that would silently forward everything. */
    fun draft(): Rule? {
        only = only.plusTyped(typedOnly)
        typedOnly = ""
        except = except.plusTyped(typedExcept)
        typedExcept = ""
        if (pick && only.isEmpty()) {
            note = needWord
            noteIsError = true
            return null
        }
        return rule.copy(
            enabled = enabled,
            match = SimpleFilter(if (pick) only else emptyList(), except).toMatch(),
            includeBody = includeBody,
            otpPolicy = otp,
            destinationId = destinationId,
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NbSpacing.screenHorizontal),
    ) {
        NbTopBar(title = title, onBack = onBack)
        NbSwitchRow(stringResource(R.string.easy_enabled), checked = enabled, onCheckedChange = { enabled = it })

        SectionLabel(stringResource(R.string.easy_which))
        ChoiceRow(
            title = stringResource(R.string.easy_all),
            detail = stringResource(R.string.easy_all_help),
            selected = !pick,
        ) { pick = false; note = "" }
        ChoiceRow(
            title = stringResource(R.string.easy_only),
            detail = stringResource(R.string.easy_only_help),
            selected = pick,
        ) { pick = true; note = "" }
        if (pick) {
            Spacer(Modifier.height(NbSpacing.sm))
            WordEditor(
                words = only,
                onWords = { only = it; note = "" },
                typed = typedOnly,
                onTyped = { typedOnly = it },
                label = stringResource(R.string.easy_only_hint),
            )
        }

        SectionLabel(stringResource(R.string.easy_except))
        HelpLine(stringResource(R.string.easy_except_help))
        Spacer(Modifier.height(NbSpacing.sm))
        WordEditor(
            words = except,
            onWords = { except = it; note = "" },
            typed = typedExcept,
            onTyped = { typedExcept = it },
            label = stringResource(R.string.easy_except_hint),
        )

        SectionLabel(stringResource(R.string.easy_content))
        ChoiceRow(
            title = stringResource(R.string.easy_content_both),
            detail = stringResource(R.string.easy_content_both_help),
            selected = includeBody,
        ) { includeBody = true }
        ChoiceRow(
            title = stringResource(R.string.easy_content_title),
            detail = stringResource(R.string.easy_content_title_help),
            selected = !includeBody,
        ) { includeBody = false }

        SectionLabel(stringResource(R.string.easy_otp))
        ChoiceRow(
            title = stringResource(R.string.easy_otp_mask),
            detail = stringResource(R.string.easy_otp_mask_help),
            selected = otp == OtpPolicy.MASK,
        ) { otp = OtpPolicy.MASK }
        ChoiceRow(
            title = stringResource(R.string.easy_otp_drop),
            detail = stringResource(R.string.easy_otp_drop_help),
            selected = otp == OtpPolicy.DROP,
        ) { otp = OtpPolicy.DROP }
        ChoiceRow(
            title = stringResource(R.string.easy_otp_pass),
            detail = stringResource(R.string.easy_otp_pass_help),
            selected = otp == OtpPolicy.PASS,
        ) { otp = OtpPolicy.PASS }

        if (destinations.size > 1) {
            val auto = stringResource(R.string.easy_dest_auto)
            SectionLabel(stringResource(R.string.easy_dest))
            NbDropdownField(
                label = stringResource(R.string.rules_dest),
                options = listOf("" to auto) + destinations.map { it.id to it.name },
                selectedLabel = destinations.firstOrNull { it.id == destinationId }?.name ?: auto,
                onSelect = { destinationId = it },
            )
        }

        Spacer(Modifier.height(NbSpacing.xl))
        if (note.isNotEmpty()) {
            StatusBanner(note, if (noteIsError) Tone.Danger else Tone.Success)
            Spacer(Modifier.height(NbSpacing.md))
        }
        NbOutlinedButton(stringResource(R.string.easy_check)) {
            val rule = draft() ?: return@NbOutlinedButton
            scope.launch {
                val (sent, total) = countRecent(rule, recent)
                note = if (total == 0) checkNone else checkResult.format(total, sent)
                noteIsError = false
            }
        }
        Spacer(Modifier.height(NbSpacing.md))
        NbButton(stringResource(R.string.rules_save)) { draft()?.let(onSave) }
        Spacer(Modifier.height(NbSpacing.sm))
        TextLink(stringResource(R.string.easy_open_expert)) { draft()?.let(onExpert) }
        Spacer(Modifier.height(NbSpacing.xl))
    }
}

@Composable
private fun WordEditor(
    words: List<FilterWord>,
    onWords: (List<FilterWord>) -> Unit,
    typed: String,
    onTyped: (String) -> Unit,
    label: String,
) {
    val colors = LocalNbColors.current
    var placeFor by remember { mutableStateOf<FilterWord?>(null) }
    val add = {
        onWords(words.plusTyped(typed))
        onTyped("")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        NbField(
            value = typed,
            onValue = onTyped,
            label = label,
            modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
        )
        Spacer(Modifier.width(NbSpacing.sm))
        // The outlined field keeps 8dp above its border for the floating label.
        Box(
            Modifier
                .padding(top = 8.dp)
                .height(56.dp)
                .clip(RoundedCornerShape(NbRadius.md))
                .background(colors.subtle)
                .clickable(role = Role.Button, onClick = add)
                .padding(horizontal = NbSpacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.easy_add), style = MaterialTheme.typography.labelLarge, color = colors.ink)
        }
    }
    words.forEach { word ->
        Spacer(Modifier.height(NbSpacing.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(NbRadius.md))
                .background(colors.subtle)
                .padding(start = NbSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                word.text,
                color = colors.ink,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f),
            )
            val changePlace = stringResource(R.string.easy_place_title)
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(NbRadius.sm))
                    .clickable(role = Role.Button, onClickLabel = changePlace) { placeFor = word }
                    .padding(start = NbSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(placeLabel(word.place), color = colors.ink2, style = MaterialTheme.typography.labelMedium)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.ink2)
            }
            IconButton(onClick = { onWords(words - word) }) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.easy_remove, word.text),
                    tint = colors.ink2,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
    val target = placeFor
    if (target != null) {
        NbRadioSheetPicker(
            title = stringResource(R.string.easy_place_title),
            options = listOf(
                RadioOption(WordPlace.ANYWHERE, placeLabel(WordPlace.ANYWHERE), stringResource(R.string.easy_place_any_help)),
                RadioOption(WordPlace.TITLE, placeLabel(WordPlace.TITLE), stringResource(R.string.easy_place_title_help)),
                RadioOption(WordPlace.BODY, placeLabel(WordPlace.BODY), stringResource(R.string.easy_place_body_help)),
            ),
            selected = target.place,
            onSelect = { place ->
                onWords(words.map { if (it == target) it.copy(place = place) else it }.distinct())
            },
            onDismiss = { placeFor = null },
        )
    }
}

@Composable
private fun placeLabel(place: WordPlace): String = stringResource(
    when (place) {
        WordPlace.ANYWHERE -> R.string.easy_place_any
        WordPlace.TITLE -> R.string.easy_place_title_only
        WordPlace.BODY -> R.string.easy_place_body_only
    },
)

/** One line that tells what a rule forwards, for the app and rule lists. */
@Composable
internal fun ruleSummary(rule: Rule): String {
    if (!rule.enabled) return stringResource(R.string.easy_sum_off)
    val filter = SimpleFilter.fromMatch(rule.match) ?: return stringResource(R.string.easy_sum_expert)
    val base = if (filter.only.isEmpty()) {
        stringResource(R.string.easy_sum_all)
    } else {
        stringResource(R.string.easy_sum_only)
    }
    return if (filter.except.isEmpty()) base else base + stringResource(R.string.easy_sum_except, filter.except.size)
}

/** Returns how many recent notifications in the rule's scope would be sent, and how many there are. */
internal suspend fun countRecent(rule: Rule, recent: RecentRing): Pair<Int, Int> = withContext(Dispatchers.IO) {
    val active = rule.copy(enabled = true)
    val everything = active.copy(match = MatchExpr(), otpPolicy = OtpPolicy.PASS)
    val samples = recent.snapshot().map {
        Incoming(it.packageName, it.title, it.sender, it.body, it.category, it.channelId, it.isConversation, it.kind)
    }.filter { RuleEngine.scopeMatches(everything, it) }
    val sent = samples.count { sample ->
        RuleEngine.evaluate(listOf(active), sample, nowMs = 0L).any { !it.dropped }
    }
    sent to samples.size
}

/** Saves the rule and keeps the app's own switch in step, so "on" here never means "off" in the app list. */
internal suspend fun saveEasyRule(app: NotiBridgeApp, rule: Rule) {
    val dao = app.container.db.dao()
    dao.upsertRule(rule.toEntity())
    val active = dao.rules().filter { it.enabled }.flatMap { packagesOf(it) }.toSet()
    for (packageName in rule.scopePackages) {
        val row = dao.app(packageName) ?: continue
        val wanted = packageName in active
        if (row.enabled != wanted) dao.upsertApp(row.copy(enabled = wanted))
    }
}
