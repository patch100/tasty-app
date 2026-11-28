package dev.tasty.session

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Richer than left/right: four swipe directions, plus implicit signals (how long you lingered,
 * whether you tapped in for details) that the scorer folds in.
 */
@Serializable
enum class Reaction(val weight: Int, val emoji: String, val label: String) {
    NOPE(-2, "✕", "Nope"),     // swipe left
    MEH(0, "😐", "Meh"),       // swipe down
    LIKE(2, "♥", "Like"),      // swipe right
    LOVE(3, "★", "Love it"),   // swipe up
}

@Serializable
data class Participant(
    val id: String,
    val name: String,
    val isHost: Boolean = false,
    val ready: Boolean = false,
    val contributed: Int = 0,
    val swiped: Int = 0,
    val done: Boolean = false,
)

@Serializable
data class CardMeta(
    /** "<participantId>:<itemId>" of the item whose image is used. */
    val id: String,
    /** Everyone who had this (same link) in their picks. */
    val ownerIds: List<String>,
    val title: String? = null,
    val url: String? = null,
    val description: String? = null,
    val categories: List<String> = emptyList(),
    val hasImage: Boolean = true,
) {
    val imageOwnerId: String get() = id.substringBefore(':')
}

@Serializable
data class Vote(val cardId: String, val reaction: Reaction, val dwellMs: Long, val peeked: Boolean)

@Serializable
sealed interface Msg {
    /** guest → host, right after connecting */
    @Serializable @SerialName("hello") data class Hello(val participant: Participant) : Msg

    /** host → all: who's here and what they're up to */
    @Serializable @SerialName("roster") data class Roster(val sessionId: String, val participants: List<Participant>) : Msg

    /** guest → host: the cards from the categories I picked (replaces any earlier contribution) */
    @Serializable @SerialName("contribute") data class Contribute(val participantId: String, val cards: List<CardMeta>) : Msg

    /** either way: the FILE payload with [payloadId] is the image for [cardId] */
    @Serializable @SerialName("file") data class FileHeader(val payloadId: Long, val cardId: String) : Msg

    /** host → all: the merged, shuffled deck. Swiping starts. */
    @Serializable @SerialName("deck") data class Deck(val cards: List<CardMeta>) : Msg

    /** guest → host */
    @Serializable @SerialName("vote") data class Voted(val participantId: String, val vote: Vote, val done: Boolean) : Msg

    /** host → all */
    @Serializable @SerialName("summary") data class Summary(val summary: SessionSummary) : Msg

    /** Large messages are split to fit Nearby's BYTES payload limit. */
    @Serializable @SerialName("chunk") data class Chunk(val msgId: Long, val index: Int, val total: Int, val part: String) : Msg
}

val ProtocolJson = Json {
    classDiscriminator = "t"
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class SummaryCard(
    val cardId: String,
    val title: String? = null,
    val url: String? = null,
    val description: String? = null,
    val categories: List<String> = emptyList(),
    val ownerNames: List<String> = emptyList(),
    /** participant name → reaction */
    val reactions: Map<String, Reaction> = emptyMap(),
    val score: Double = 0.0,
    val everyoneLiked: Boolean = false,
    /** Filled in locally on each device (images live in different places on each phone). */
    val imagePath: String? = null,
)

@Serializable
data class CategoryVibe(val name: String, val avgScore: Double, val count: Int)

@Serializable
data class SessionSummary(
    val sessionId: String,
    val endedAt: Long,
    val participants: List<String>,
    val totalCards: Int,
    /** Highest in-common picks, best first. */
    val matches: List<SummaryCard>,
    /** Where you disagreed the most — good conversation starters. */
    val splits: List<SummaryCard>,
    /** Per-category average taste, across everyone. */
    val vibes: List<CategoryVibe>,
    /** Links that more than one person had saved independently. */
    val sharedSaves: List<SummaryCard>,
)
