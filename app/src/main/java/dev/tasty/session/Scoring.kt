package dev.tasty.session

import dev.tasty.data.Urls

import kotlin.math.max

/**
 * Turns everyone's swipes into a summary.
 *
 * Per-person score for a card = reaction weight (Nope -2, Meh 0, Like 2, Love 3)
 *   +0.5 if they lingered on a card they liked (dwell > 1.5x their median), or peeked at its details
 *   -0.5 for an instant Nope (dwell < 0.5x their median)
 * Group score = min(person scores) + 0.3 * mean(person scores) + 0.75 if several people had saved it.
 * Using the minimum rewards cards that *everyone* is into over ones one person is obsessed with.
 */
object Scoring {
    fun summarize(
        sessionId: String,
        deck: List<CardMeta>,
        participants: List<Participant>,
        votes: Map<String, Map<String, Vote>>,
        now: Long = System.currentTimeMillis(),
    ): SessionSummary {
        val names = participants.associate { it.id to it.name }
        val medianDwell = votes.mapValues { (_, v) -> median(v.values.map { it.dwellMs }) }
        val minVoters = minOf(2, max(1, votes.count { it.value.isNotEmpty() }))

        data class Scored(val card: CardMeta, val perPerson: Map<String, Double>, val reactions: Map<String, Reaction>, val group: Double)

        val scored = deck.mapNotNull { card ->
            val cardVotes = votes.mapNotNull { (pid, v) -> v[card.id]?.let { pid to it } }.toMap()
            if (cardVotes.size < minVoters) return@mapNotNull null
            val perPerson = cardVotes.mapValues { (pid, vote) ->
                val med = medianDwell[pid] ?: 0.0
                var s = vote.reaction.weight.toDouble()
                if (vote.reaction.weight > 0 && (vote.peeked || (med > 0 && vote.dwellMs > 1.5 * med))) s += 0.5
                if (vote.reaction == Reaction.NOPE && med > 0 && vote.dwellMs < 0.5 * med) s -= 0.5
                s
            }
            val group = perPerson.values.min() + 0.3 * perPerson.values.average() +
                if (card.ownerIds.size > 1) 0.75 else 0.0
            Scored(card, perPerson, cardVotes.mapValues { it.value.reaction }, group)
        }

        fun Scored.toSummary() = SummaryCard(
            cardId = card.id,
            title = card.title,
            url = card.url,
            description = card.description,
            categories = card.categories,
            ownerNames = card.ownerIds.mapNotNull { names[it] },
            reactions = reactions.mapKeys { (pid, _) -> names[pid] ?: pid },
            score = group,
            everyoneLiked = reactions.size == participants.size && reactions.values.all { it.weight > 0 },
        )

        val positive = scored.filter { s -> s.reactions.values.all { it.weight > 0 } }
        val matches = (positive.ifEmpty { scored })
            .sortedByDescending { it.group }
            .take(12)
            .map { it.toSummary() }

        val splits = scored
            .filter { it.perPerson.size > 1 }
            .map { it to (it.perPerson.values.max() - it.perPerson.values.min()) }
            .filter { it.second >= 4 }
            .sortedByDescending { it.second }
            .take(5)
            .map { it.first.toSummary() }

        val vibes = scored
            .flatMap { s -> s.card.categories.ifEmpty { listOf("Uncategorized") }.map { it to s.perPerson.values.average() } }
            .groupBy({ it.first }, { it.second })
            .map { (name, scores) -> CategoryVibe(name, scores.average(), scores.size) }
            .sortedByDescending { it.avgScore }

        val sharedSaves = scored.filter { it.card.ownerIds.size > 1 }.sortedByDescending { it.group }.map { it.toSummary() }

        return SessionSummary(
            sessionId = sessionId,
            endedAt = now,
            participants = participants.map { it.name },
            totalCards = deck.size,
            matches = matches,
            splits = splits,
            vibes = vibes,
            sharedSaves = sharedSaves,
        )
    }

    private fun median(xs: List<Long>): Double {
        if (xs.isEmpty()) return 0.0
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2].toDouble() else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0
    }
}

/**
 * Builds the shared deck. The same link saved by *different* people becomes one card
 * ("saved by both"); one person's several photos of the same page stay separate cards.
 */
object DeckMerger {
    fun merge(cards: List<CardMeta>): List<CardMeta> {
        val out = mutableListOf<CardMeta>()
        val byKey = mutableMapOf<String, MutableList<Int>>() // normalized url -> indices in out
        for (card in cards) {
            val key = Urls.normalize(card.url)
            val target = key?.let { k ->
                byKey[k]?.firstOrNull { i -> out[i].ownerIds.none { it in card.ownerIds } }
            }
            if (target == null) {
                out += card
                key?.let { byKey.getOrPut(it) { mutableListOf() } += out.lastIndex }
                continue
            }
            val existing = out[target]
            val merged = existing.copy(
                ownerIds = (existing.ownerIds + card.ownerIds).distinct(),
                title = existing.title ?: card.title,
                description = existing.description ?: card.description,
                categories = (existing.categories + card.categories).distinct(),
            )
            // prefer a copy that actually has an image
            out[target] = if (!existing.hasImage && card.hasImage) merged.copy(id = card.id, hasImage = true) else merged
        }
        return out
    }
}
