package dev.tasty

import dev.tasty.data.Urls
import dev.tasty.session.CardMeta
import dev.tasty.session.DeckMerger
import dev.tasty.session.Participant
import dev.tasty.session.Reaction
import dev.tasty.session.Scoring
import dev.tasty.session.Vote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoringTest {
    private val a = Participant("a", "Ana", isHost = true)
    private val b = Participant("b", "Ben")
    private fun card(id: String, vararg owners: String, cats: List<String> = listOf("Chairs")) =
        CardMeta(id, owners.toList(), title = id, categories = cats)
    private fun v(card: String, r: Reaction, dwell: Long = 1000, peeked: Boolean = false) = card to Vote(card, r, dwell, peeked)

    @Test fun `shared love beats one-sided obsession`() {
        val deck = listOf(card("a:1", "a"), card("a:2", "a"), card("b:3", "b"))
        val votes = mapOf(
            "a" to mutableMapOf(v("a:1", Reaction.LIKE), v("a:2", Reaction.LOVE), v("b:3", Reaction.LOVE)),
            "b" to mutableMapOf(v("a:1", Reaction.LIKE), v("a:2", Reaction.NOPE), v("b:3", Reaction.LOVE)),
        )
        val s = Scoring.summarize("s", deck, listOf(a, b), votes)
        assertEquals(listOf("b:3", "a:1"), s.matches.map { it.cardId })
        assertTrue(s.matches.all { it.everyoneLiked })
        assertEquals("a:2", s.splits.single().cardId)
        assertEquals(mapOf("Ana" to Reaction.LOVE, "Ben" to Reaction.LOVE), s.matches.first().reactions)
    }

    @Test fun `lingering and peeking break ties`() {
        val deck = listOf(card("a:1", "a"), card("a:2", "a"), card("a:3", "a"))
        val votes = mapOf(
            "a" to mutableMapOf(v("a:1", Reaction.LIKE), v("a:2", Reaction.LIKE, dwell = 5000), v("a:3", Reaction.LIKE)),
            "b" to mutableMapOf(v("a:1", Reaction.LIKE), v("a:2", Reaction.LIKE, peeked = true), v("a:3", Reaction.LIKE)),
        )
        val s = Scoring.summarize("s", deck, listOf(a, b), votes)
        assertEquals("a:2", s.matches.first().cardId)
    }

    @Test fun `no unanimous picks falls back to closest calls`() {
        val deck = listOf(card("a:1", "a"), card("a:2", "a"))
        val votes = mapOf(
            "a" to mutableMapOf(v("a:1", Reaction.LOVE), v("a:2", Reaction.NOPE)),
            "b" to mutableMapOf(v("a:1", Reaction.MEH), v("a:2", Reaction.LIKE)),
        )
        val s = Scoring.summarize("s", deck, listOf(a, b), votes)
        assertEquals("a:1", s.matches.first().cardId)
        assertTrue(s.matches.none { it.everyoneLiked })
    }

    @Test fun `saved by both is surfaced and boosted`() {
        val deck = listOf(card("a:1", "a", "b"), card("a:2", "a"))
        val votes = mapOf(
            "a" to mutableMapOf(v("a:1", Reaction.LIKE), v("a:2", Reaction.LIKE)),
            "b" to mutableMapOf(v("a:1", Reaction.LIKE), v("a:2", Reaction.LIKE)),
        )
        val s = Scoring.summarize("s", deck, listOf(a, b), votes)
        assertEquals("a:1", s.matches.first().cardId)
        assertEquals(listOf("a:1"), s.sharedSaves.map { it.cardId })
        assertEquals(listOf("Ana", "Ben"), s.sharedSaves.single().ownerNames)
    }

    @Test fun `category vibes rank by enthusiasm`() {
        val deck = listOf(card("a:1", "a", cats = listOf("Lamps")), card("a:2", "a", cats = listOf("Rugs")))
        val votes = mapOf(
            "a" to mutableMapOf(v("a:1", Reaction.LOVE), v("a:2", Reaction.NOPE)),
            "b" to mutableMapOf(v("a:1", Reaction.LIKE), v("a:2", Reaction.MEH)),
        )
        val s = Scoring.summarize("s", deck, listOf(a, b), votes)
        assertEquals(listOf("Lamps", "Rugs"), s.vibes.map { it.name })
    }
}

class UrlsTest {
    @Test fun `normalize merges tracking and mobile variants`() {
        assertEquals(
            Urls.normalize("https://www.example.com/chair/?utm_source=ig&color=red"),
            Urls.normalize("http://m.example.com/chair?color=red&fbclid=abc"),
        )
    }

    @Test fun `firstUrl pulls a link out of shared text`() {
        assertEquals(
            "https://example.com/a?b=1",
            Urls.firstUrl("Look at this! https://example.com/a?b=1."),
        )
    }
}

class DeckMergerTest {
    private fun card(id: String, url: String?, hasImage: Boolean = true) =
        CardMeta(id = id, ownerIds = listOf(id.substringBefore(':')), url = url, hasImage = hasImage)

    @Test fun sameLinkFromTwoPeopleMerges() {
        val deck = DeckMerger.merge(
            listOf(card("a:1", "https://www.x.com/p?utm_source=q"), card("b:7", "https://x.com/p/")),
        )
        assertEquals(1, deck.size)
        assertEquals(listOf("a", "b"), deck[0].ownerIds)
    }

    @Test fun onePersonsPhotosOfSamePageStaySeparate() {
        val deck = DeckMerger.merge(
            listOf(card("a:1", "https://x.com/p"), card("a:2", "https://x.com/p"), card("a:3", "https://x.com/p")),
        )
        assertEquals(3, deck.size)
    }

    @Test fun mergePrefersCopyWithImage() {
        val deck = DeckMerger.merge(
            listOf(card("a:1", "https://x.com/p", hasImage = false), card("b:2", "https://x.com/p")),
        )
        assertEquals("b:2", deck.single().id)
        assertTrue(deck.single().hasImage)
    }

    @Test fun cardsWithoutLinksNeverMerge() {
        val deck = DeckMerger.merge(listOf(card("a:1", null), card("b:1", null)))
        assertEquals(2, deck.size)
    }
}
