package app.notibridge.core

/** Where a word is looked for in a notification. */
enum class WordPlace(internal val fields: List<Field>) {
    ANYWHERE(listOf(Field.TITLE, Field.SENDER, Field.BODY)),
    TITLE(listOf(Field.TITLE)),
    BODY(listOf(Field.BODY)),
}

data class FilterWord(val text: String, val place: WordPlace = WordPlace.ANYWHERE)

/**
 * The plain-language filter: forward everything, or only notifications with one of [only],
 * and never those with one of [except]. It is stored as an ordinary [MatchExpr], so the engine,
 * the database and backups need no separate format.
 */
data class SimpleFilter(
    val only: List<FilterWord> = emptyList(),
    val except: List<FilterWord> = emptyList(),
) {
    fun toMatch(): MatchExpr {
        val blocked = except.flatMap { word ->
            word.place.fields.map { Condition(it, Op.NOT_CONTAINS, word.text) }
        }
        val wanted = only.flatMap { word ->
            word.place.fields.map { Condition(it, Op.CONTAINS, word.text) }
        }
        return when {
            wanted.isNotEmpty() -> MatchExpr(wanted.map { MatchGroup(listOf(it) + blocked) })
            blocked.isNotEmpty() -> MatchExpr(listOf(MatchGroup(blocked)))
            else -> MatchExpr()
        }
    }

    companion object {
        /** Returns null when [match] says something the simple form cannot show without changing its meaning. */
        fun fromMatch(match: MatchExpr): SimpleFilter? {
            if (match.any.isEmpty()) return SimpleFilter()
            val conditions = match.any.flatMap { it.all }
            val supported = conditions.all {
                (it.op == Op.CONTAINS || it.op == Op.NOT_CONTAINS) && !it.caseSensitive && it.value.isNotBlank()
            }
            if (!supported) return null

            val split = match.any.map { group -> group.all.partition { it.op == Op.CONTAINS } }
            val blocked = split.first().second
            if (split.any { (_, other) -> other.toSet() != blocked.toSet() }) return null
            val wantedPerGroup = if (split.size == 1) 0..1 else 1..1
            if (split.any { (wanted, _) -> wanted.size !in wantedPerGroup }) return null

            return SimpleFilter(
                only = toWords(split.flatMap { it.first }) ?: return null,
                except = toWords(blocked) ?: return null,
            )
        }

        private fun toWords(conditions: List<Condition>): List<FilterWord>? =
            conditions.groupBy({ it.value }, { it.field }).flatMap { (text, fields) ->
                val found = fields.toSet()
                when {
                    found == WordPlace.ANYWHERE.fields.toSet() -> listOf(FilterWord(text))
                    Field.TITLE in found || Field.BODY in found -> {
                        if (found.any { it != Field.TITLE && it != Field.BODY }) return null
                        listOf(WordPlace.TITLE, WordPlace.BODY)
                            .filter { it.fields.single() in found }
                            .map { FilterWord(text, it) }
                    }
                    else -> return null
                }
            }
    }
}

/** Adds what the user typed. Commas separate words; words already listed are skipped. */
fun List<FilterWord>.plusTyped(typed: String): List<FilterWord> =
    typed.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        .fold(this) { words, text ->
            if (words.any { it.text.equals(text, ignoreCase = true) }) words else words + FilterWord(text)
        }
