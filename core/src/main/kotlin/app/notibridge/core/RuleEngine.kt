package app.notibridge.core

import java.util.Locale

object RuleEngine {
    const val BODY_LIMIT = 4_000

    fun evaluate(
        rules: List<Rule>,
        incoming: Incoming,
        nowMs: Long,
        lastMatchAtMs: (String) -> Long? = { null },
        forceExcludeBody: Boolean = false,
    ): List<Evaluated> {
        val ordered = rules
            .filter { it.enabled }
            .sortedWith(compareByDescending<Rule> { it.priority }.thenBy { it.id })
        val out = ArrayList<Evaluated>()
        for (rule in ordered) {
            if (!scopeMatches(rule, incoming)) continue
            if (coolingDown(rule, nowMs, lastMatchAtMs(rule.id))) continue
            if (!conditionsMatch(rule.match, incoming)) continue
            out += apply(rule, incoming, forceExcludeBody)
            if (rule.stopOnMatch) break
        }
        return out
    }

    fun scopeMatches(rule: Rule, incoming: Incoming): Boolean = when (rule.scopeKind) {
        ScopeKind.MESSAGING ->
            (incoming.kind == EventKind.SMS || incoming.kind == EventKind.RCS) &&
                (rule.scopePackages.isEmpty() || incoming.packageName in rule.scopePackages)
        ScopeKind.APP -> incoming.packageName in rule.scopePackages
    }

    private fun coolingDown(rule: Rule, nowMs: Long, lastMs: Long?): Boolean {
        if (rule.cooldownSec <= 0 || lastMs == null) return false
        return nowMs - lastMs < rule.cooldownSec * 1_000L
    }

    fun conditionsMatch(expr: MatchExpr, incoming: Incoming): Boolean {
        if (expr.any.isEmpty()) return true
        return expr.any.any { group -> group.all.all { conditionMatches(it, incoming) } }
    }

    fun conditionMatches(condition: Condition, incoming: Incoming): Boolean {
        val raw = fieldValue(condition.field, incoming)
        val sensitive = condition.caseSensitive
        val left = if (sensitive) raw else raw.lowercase(Locale.ROOT)
        val right = if (sensitive) condition.value else condition.value.lowercase(Locale.ROOT)
        val positive = when (condition.op) {
            Op.EQ -> left == right
            Op.NEQ -> left != right
            Op.CONTAINS -> left.contains(right)
            Op.NOT_CONTAINS -> !left.contains(right)
            Op.STARTS -> left.startsWith(right)
            Op.ENDS -> left.endsWith(right)
            Op.REGEX -> SafeRegex.test(condition.value, raw, sensitive) == SafeRegex.RegexOutcome.YES
            Op.NOT_REGEX -> SafeRegex.test(condition.value, raw, sensitive) == SafeRegex.RegexOutcome.NO
        }
        return positive
    }

    private fun fieldValue(field: Field, incoming: Incoming): String = when (field) {
        Field.PACKAGE -> incoming.packageName
        Field.TITLE -> incoming.title
        Field.BODY -> incoming.body
        Field.SENDER -> incoming.sender
        Field.CATEGORY -> incoming.category
        Field.CHANNEL_ID -> incoming.channelId
        Field.IS_CONVERSATION -> if (incoming.isConversation) "true" else "false"
    }

    fun apply(rule: Rule, incoming: Incoming, forceExcludeBody: Boolean): Evaluated {
        val original = incoming.body
        val context = buildString {
            append(incoming.title)
            append('\n')
            append(incoming.sender)
            append('\n')
            append(original)
        }
        val otp = OtpMasker.detected(original, context) ||
            OtpMasker.detected(incoming.title, context) ||
            OtpMasker.detected(incoming.sender, context)
        if (rule.otpPolicy == OtpPolicy.DROP && otp) {
            return Evaluated(
                rule = rule,
                body = "",
                otpDetected = true,
                masked = false,
                dropped = true,
                truncated = false,
                title = incoming.title,
                sender = incoming.sender,
            )
        }
        var body = original
        var title = incoming.title
        var sender = incoming.sender
        var masked = false
        if (rule.otpPolicy == OtpPolicy.MASK && otp) {
            val nextBody = OtpMasker.mask(body, context)
            val nextTitle = OtpMasker.mask(title, context)
            val nextSender = OtpMasker.mask(sender, context)
            if (nextBody != body || nextTitle != title || nextSender != sender) masked = true
            body = nextBody
            title = nextTitle
            sender = nextSender
        }
        var truncated = body.length > BODY_LIMIT
        for (mask in rule.masks) {
            if (mask.regex.isBlank()) continue
            if (body.length > SafeRegex.MAX_INPUT) truncated = true
            when (val outcome = SafeRegex.replaceStrict(mask.regex, body, mask.replace)) {
                is SafeRegex.ReplaceOutcome.Applied -> {
                    if (outcome.text != body) masked = true
                    body = outcome.text
                }
                SafeRegex.ReplaceOutcome.Failed -> {
                    if (body.isNotEmpty()) {
                        body = mask.replace.ifBlank { SafeRegex.FAIL_CLOSED_MASK }
                        masked = true
                    }
                    truncated = false
                    break
                }
            }
        }
        if (!rule.includeBody || forceExcludeBody) {
            body = ""
            truncated = false
        } else if (body.length > BODY_LIMIT) {
            truncated = true
            body = SafeRegex.clipSafely(body, BODY_LIMIT)
        }
        return Evaluated(
            rule = rule,
            body = body,
            otpDetected = otp,
            masked = masked,
            dropped = false,
            truncated = truncated,
            title = title,
            sender = sender,
        )
    }
}
