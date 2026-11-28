package dev.tasty.session

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import dev.tasty.data.ImageSource
import dev.tasty.data.ImageStore
import dev.tasty.data.LibraryRepository
import dev.tasty.data.SessionRecord
import dev.tasty.data.Settings
import dev.tasty.data.Urls
import dev.tasty.debug.DebugLog
import dev.tasty.debug.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import kotlin.random.Random

enum class Phase { IDLE, HOSTING, SEARCHING, CONNECTING, LOBBY, SWIPING, WAITING, SUMMARY }

data class DiscoveredHost(val endpointId: String, val name: String)

data class SessionState(
    val phase: Phase = Phase.IDLE,
    val isHost: Boolean = false,
    val sessionId: String = "",
    val myId: String = "",
    val participants: List<Participant> = emptyList(),
    val discovered: List<DiscoveredHost> = emptyList(),
    val connectingTo: String? = null,
    val myCategoryIds: Set<Long> = emptySet(),
    val myCardCount: Int = 0,
    val contributionSent: Boolean = false,
    val deck: List<CardMeta> = emptyList(),
    /** cardId → local image file */
    val cardFiles: Map<String, String> = emptyMap(),
    val index: Int = 0,
    val summary: SessionSummary? = null,
    val savedMatchesTo: String? = null,
    val message: String? = null,
    /** The message is a failure worth a debug report. */
    val messageIsError: Boolean = false,
) {
    val me get() = participants.firstOrNull { it.id == myId }
    val guests get() = participants.filterNot { it.isHost }
    val allGuestsReady get() = guests.all { it.ready }
    val currentCard get() = deck.getOrNull(index)
    fun isLoaded(card: CardMeta) = !card.hasImage || card.id in cardFiles
    val filesPending get() = deck.count { !isLoaded(it) }
}

/**
 * Runs a swipe session over Nearby Connections (Bluetooth / BLE / Wi-Fi Direct / hotspot,
 * picked automatically by Google Play services).
 *
 * Topology is a star: one phone hosts, the others join. The host owns the truth — it collects each
 * guest's picks, merges duplicate links, deals the deck, collects votes and computes the summary.
 */
class SessionManager(
    context: Context,
    private val repo: LibraryRepository,
    private val images: ImageStore,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val client by lazy { Nearby.getConnectionsClient(appContext) }

    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    // --- connection bookkeeping (all touched on the main thread) ---
    private val endpointToParticipant = mutableMapOf<String, String>()
    private var hostEndpoint: String? = null

    // --- host-only ---
    private val contributions = mutableMapOf<String, List<CardMeta>>() // participantId → cards
    private val votes = mutableMapOf<String, MutableMap<String, Vote>>() // participantId → cardId → vote

    // --- my own picks: cardId → library image path ---
    private val myCardFiles = mutableMapOf<String, String>()

    // --- file payload pairing: header and file may arrive in either order ---
    private val pendingHeaders = mutableMapOf<Long, String>()
    private val incomingFiles = mutableMapOf<Long, Payload>()
    private val completedFiles = mutableMapOf<Long, File>()
    private val chunkBuffers = mutableMapOf<Long, Array<String?>>()

    private val sessionDir get() = File(appContext.cacheDir, "session/${_state.value.sessionId}").apply { mkdirs() }

    // ------------------------------------------------------------------ public API

    fun startHosting() {
        resetInternals()
        val id = settings.deviceId
        val sid = UUID.randomUUID().toString().take(8)
        _state.value = SessionState(
            phase = Phase.HOSTING, isHost = true, sessionId = sid, myId = id,
            participants = listOf(Participant(id, settings.displayName.value, isHost = true)),
        )
        DebugLog.i(TAG, "startHosting session=$sid name=\"${settings.displayName.value}\" strategy=P2P_STAR")
        scope.launch(Dispatchers.Main) {
            runCatching {
                client.startAdvertising(
                    settings.displayName.value, SERVICE_ID, lifecycle,
                    AdvertisingOptions.Builder().setStrategy(STRATEGY).build(),
                ).await()
            }.onSuccess { DebugLog.i(TAG, "advertising started") }
                .onFailure { fail("Couldn't start hosting", it) }
        }
    }

    fun startSearching() {
        resetInternals()
        _state.value = SessionState(phase = Phase.SEARCHING, myId = settings.deviceId)
        DebugLog.i(TAG, "startSearching")
        scope.launch(Dispatchers.Main) {
            runCatching {
                client.startDiscovery(SERVICE_ID, discovery, DiscoveryOptions.Builder().setStrategy(STRATEGY).build()).await()
            }.onSuccess { DebugLog.i(TAG, "discovery started") }
                .onFailure { fail("Couldn't search for nearby sessions", it) }
        }
    }

    fun join(host: DiscoveredHost) {
        _state.update { it.copy(phase = Phase.CONNECTING, connectingTo = host.name) }
        scope.launch(Dispatchers.Main) {
            DebugLog.i(TAG, "requestConnection to ${host.endpointId} (\"${host.name}\")")
            runCatching { client.requestConnection(settings.displayName.value, host.endpointId, lifecycle).await() }
                .onFailure {
                    DebugLog.w(TAG, "requestConnection failed", it)
                    Diagnostics.recordError("Couldn't connect", it)
                    _state.update { s -> s.copy(phase = Phase.SEARCHING, message = userMessage("Couldn't connect", it), messageIsError = true) }
                }
        }
    }

    /** Choose which of my categories go into the session. */
    fun setMyCategories(ids: Set<Long>) {
        _state.update { it.copy(myCategoryIds = ids, contributionSent = false) }
        scope.launch(Dispatchers.Main) {
            val cards = buildMyCards(ids)
            _state.update { it.copy(myCardCount = cards.size) }
            if (_state.value.isHost) {
                contributions[_state.value.myId] = cards
                updateParticipant(_state.value.myId) { it.copy(ready = true, contributed = cards.size) }
                broadcastRoster()
            }
        }
    }

    /** Guest: send my picks (and their images) to the host. */
    fun sendMyPicks() {
        val host = hostEndpoint ?: return
        scope.launch(Dispatchers.Main) {
            val s = _state.value
            val cards = buildMyCards(s.myCategoryIds)
            send(host, Msg.Contribute(s.myId, cards))
            cards.filter { it.hasImage }.forEach { card -> sendFile(host, card.id, myCardFiles[card.id] ?: return@forEach) }
            _state.update { it.copy(contributionSent = true, myCardCount = cards.size) }
        }
    }

    /** Host: everyone's in, deal the deck. */
    fun startSwiping() {
        val s = _state.value
        if (!s.isHost) return
        client.stopAdvertising()
        val deck = mergeDeck(contributions.values.flatten())
        val files = buildMap {
            putAll(myCardFiles)
            deck.forEach { c -> receivedHostFiles[c.id]?.let { put(c.id, it) } }
        }
        _state.update { it.copy(phase = if (deck.isEmpty()) Phase.WAITING else Phase.SWIPING, deck = deck, cardFiles = files, index = 0) }
        broadcast(Msg.Deck(deck))
        // Each guest needs every image it didn't provide itself.
        endpointToParticipant.forEach { (endpoint, pid) ->
            deck.filter { it.hasImage && it.imageOwnerId != pid }.forEach { card ->
                files[card.id]?.let { sendFile(endpoint, card.id, it) }
            }
        }
        if (deck.isEmpty()) finishSession()
    }

    fun vote(card: CardMeta, reaction: Reaction, dwellMs: Long, peeked: Boolean) {
        val s = _state.value
        if (s.currentCard?.id != card.id) return
        val v = Vote(card.id, reaction, dwellMs, peeked)
        val nextIndex = s.index + 1
        val done = nextIndex >= s.deck.size
        _state.update { it.copy(index = nextIndex, phase = if (done) Phase.WAITING else Phase.SWIPING) }
        if (s.isHost) {
            recordVote(s.myId, v, done)
        } else {
            hostEndpoint?.let { send(it, Msg.Voted(s.myId, v, done)) }
        }
    }

    /** Host: wrap up now even if someone is still swiping. */
    fun finishSession() {
        val s = _state.value
        if (!s.isHost) return
        val summary = Scoring.summarize(s.sessionId, s.deck, s.participants, votes)
        broadcast(Msg.Summary(summary))
        onSummary(summary)
    }

    /** Copies matched cards into a new category in my library. */
    fun saveMatchesToLibrary() {
        val s = _state.value
        val summary = s.summary ?: return
        scope.launch {
            val name = "Matches · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(summary.endedAt))
            val categoryId = repo.ensureCategory(name)
            val cardsById = s.deck.associateBy { it.id }
            for (m in summary.matches) {
                val card = cardsById[m.cardId] ?: continue
                val (owner, itemId) = card.id.split(':').let { it[0] to it.getOrNull(1)?.toLongOrNull() }
                if (owner == s.myId && itemId != null) {
                    repo.setInCategory(itemId, categoryId, true)
                } else {
                    val file = s.cardFiles[card.id]?.let(::File)?.takeIf { it.exists() }
                    repo.saveItem(file?.let { ImageSource.FromFile(it) }, card.url, card.title, card.description, listOf(categoryId))
                }
            }
            _state.update { it.copy(savedMatchesTo = name) }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null, messageIsError = false) }

    fun leave() {
        runCatching {
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
        }
        val dir = if (_state.value.sessionId.isNotEmpty()) sessionDir else null
        resetInternals()
        _state.value = SessionState()
        dir?.let { scope.launch(Dispatchers.IO) { it.deleteRecursively() } }
    }

    // ------------------------------------------------------------------ Nearby callbacks

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (info.serviceId != SERVICE_ID) return
            DebugLog.i(TAG, "found host $endpointId (\"${info.endpointName}\")")
            _state.update { s -> s.copy(discovered = (s.discovered.filterNot { it.endpointId == endpointId } + DiscoveredHost(endpointId, info.endpointName))) }
        }

        override fun onEndpointLost(endpointId: String) {
            DebugLog.i(TAG, "lost host $endpointId")
            _state.update { s -> s.copy(discovered = s.discovered.filterNot { it.endpointId == endpointId }) }
        }
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            val s = _state.value
            val acceptable = (s.isHost && s.phase == Phase.HOSTING) || (!s.isHost && s.phase == Phase.CONNECTING)
            DebugLog.i(TAG, "connection initiated by $endpointId (\"${info.endpointName}\") incoming=${info.isIncomingConnection} accept=$acceptable phase=${s.phase}")
            if (acceptable) client.acceptConnection(endpointId, payloads) else client.rejectConnection(endpointId)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            val ok = result.status.statusCode == ConnectionsStatusCodes.STATUS_OK
            DebugLog.i(TAG, "connection result $endpointId: ${result.status.statusCode} ${ConnectionsStatusCodes.getStatusCodeString(result.status.statusCode)}")
            val s = _state.value
            if (s.isHost) return // the guest will say Hello
            if (!ok) {
                _state.update { it.copy(phase = Phase.SEARCHING, message = "Connection was declined") }
                return
            }
            hostEndpoint = endpointId
            client.stopDiscovery()
            _state.update { it.copy(phase = Phase.LOBBY, discovered = emptyList()) }
            send(endpointId, Msg.Hello(Participant(s.myId, settings.displayName.value)))
        }

        override fun onDisconnected(endpointId: String) {
            val s = _state.value
            DebugLog.i(TAG, "disconnected $endpointId phase=${s.phase}")
            if (s.isHost) {
                val pid = endpointToParticipant.remove(endpointId) ?: return
                val name = s.participants.firstOrNull { it.id == pid }?.name ?: "Someone"
                if (s.phase == Phase.HOSTING) {
                    contributions.remove(pid)
                    _state.update { st -> st.copy(participants = st.participants.filterNot { it.id == pid }, message = "$name left") }
                } else {
                    // Keep their votes, but stop waiting for them.
                    updateParticipant(pid) { it.copy(done = true) }
                    _state.update { it.copy(message = "$name disconnected") }
                    maybeFinish()
                }
                broadcastRoster()
            } else if (endpointId == hostEndpoint && s.phase != Phase.SUMMARY) {
                hostEndpoint = null
                _state.update { it.copy(phase = Phase.IDLE, message = "Lost connection to the host") }
            }
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> payload.asBytes()?.let { onBytes(endpointId, it) }
                Payload.Type.FILE -> incomingFiles[payload.id] = payload
                else -> Unit
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val payload = incomingFiles[update.payloadId] ?: return
            when (update.status) {
                PayloadTransferUpdate.Status.SUCCESS -> {
                    incomingFiles.remove(update.payloadId)
                    scope.launch(Dispatchers.Main) {
                        val file = withContext(Dispatchers.IO) { copyIncoming(payload) } ?: return@launch
                        val cardId = pendingHeaders.remove(update.payloadId)
                        if (cardId != null) onFileForCard(cardId, file) else completedFiles[update.payloadId] = file
                    }
                }
                PayloadTransferUpdate.Status.FAILURE, PayloadTransferUpdate.Status.CANCELED -> {
                    incomingFiles.remove(update.payloadId)
                    DebugLog.w(TAG, "file ${update.payloadId} from $endpointId: ${update.status}")
                }
                else -> Unit
            }
        }
    }

    // ------------------------------------------------------------------ message handling

    private fun onBytes(endpointId: String, bytes: ByteArray) {
        val msg = runCatching { ProtocolJson.decodeFromString(Msg.serializer(), bytes.decodeToString()) }
            .onFailure { DebugLog.w(TAG, "bad message from $endpointId", it) }.getOrNull() ?: return
        handle(endpointId, msg)
    }

    private fun handle(endpointId: String, msg: Msg) {
        val s = _state.value
        when (msg) {
            is Msg.Chunk -> {
                val buf = chunkBuffers.getOrPut(msg.msgId) { arrayOfNulls(msg.total) }
                buf[msg.index] = msg.part
                if (buf.all { it != null }) {
                    chunkBuffers.remove(msg.msgId)
                    onBytes(endpointId, buf.joinToString("").encodeToByteArray())
                }
            }

            is Msg.Hello -> if (s.isHost) {
                endpointToParticipant[endpointId] = msg.participant.id
                val p = msg.participant.copy(isHost = false, ready = false)
                _state.update { st -> st.copy(participants = st.participants.filterNot { it.id == p.id } + p) }
                broadcastRoster()
            }

            is Msg.Roster -> if (!s.isHost) {
                _state.update { it.copy(sessionId = msg.sessionId, participants = msg.participants) }
            }

            is Msg.Contribute -> if (s.isHost) {
                contributions[msg.participantId] = msg.cards
                updateParticipant(msg.participantId) { it.copy(contributed = msg.cards.size) }
                checkGuestReady(msg.participantId)
                broadcastRoster()
            }

            is Msg.FileHeader -> {
                val done = completedFiles.remove(msg.payloadId)
                if (done != null) onFileForCard(msg.cardId, done) else pendingHeaders[msg.payloadId] = msg.cardId
            }

            is Msg.Deck -> if (!s.isHost) {
                val own = msg.cards.mapNotNull { c -> myCardFiles[c.id]?.let { c.id to it } }.toMap()
                _state.update {
                    it.copy(
                        phase = if (msg.cards.isEmpty()) Phase.WAITING else Phase.SWIPING,
                        deck = msg.cards, index = 0,
                        cardFiles = it.cardFiles + own + receivedGuestFiles,
                    )
                }
            }

            is Msg.Voted -> if (s.isHost) recordVote(msg.participantId, msg.vote, msg.done)

            is Msg.Summary -> if (!s.isHost) onSummary(msg.summary)
        }
    }

    // Files that arrive before the deck (guest) / that guests contributed (host).
    private val receivedGuestFiles = mutableMapOf<String, String>()
    private val receivedHostFiles = mutableMapOf<String, String>()

    private fun onFileForCard(cardId: String, file: File) {
        val s = _state.value
        if (s.isHost) {
            receivedHostFiles[cardId] = file.absolutePath
            checkGuestReady(cardId.substringBefore(':'))
            broadcastRoster()
        } else {
            receivedGuestFiles[cardId] = file.absolutePath
            _state.update { it.copy(cardFiles = it.cardFiles + (cardId to file.absolutePath)) }
        }
    }

    private fun checkGuestReady(pid: String) {
        val cards = contributions[pid] ?: return
        val ready = cards.filter { it.hasImage }.all { it.id in receivedHostFiles }
        updateParticipant(pid) { it.copy(ready = ready) }
    }

    private fun recordVote(pid: String, vote: Vote, done: Boolean) {
        val mine = votes.getOrPut(pid) { mutableMapOf() }
        mine[vote.cardId] = vote
        updateParticipant(pid) { it.copy(swiped = mine.size, done = done || it.done) }
        broadcastRoster()
        maybeFinish()
    }

    private fun maybeFinish() {
        val s = _state.value
        if (s.isHost && s.phase in setOf(Phase.SWIPING, Phase.WAITING) && s.participants.all { it.done }) finishSession()
    }

    private fun onSummary(summary: SessionSummary) {
        scope.launch {
            val withImages = persistSummary(summary)
            _state.update { it.copy(phase = Phase.SUMMARY, summary = withImages) }
        }
    }

    /** Copies matched images somewhere durable and stores the summary in history. */
    private suspend fun persistSummary(summary: SessionSummary): SessionSummary = withContext(Dispatchers.IO) {
        val files = _state.value.cardFiles
        val dir = File(appContext.filesDir, "history/${summary.sessionId}").apply { mkdirs() }
        val copied = mutableMapOf<String, String>()
        fun fill(card: SummaryCard): SummaryCard {
            val src = files[card.cardId]?.let(::File)?.takeIf { it.exists() } ?: return card
            val path = copied.getOrPut(card.cardId) {
                val dest = File(dir, card.cardId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg")
                runCatching { src.copyTo(dest, overwrite = true).absolutePath }.getOrDefault(src.absolutePath)
            }
            return card.copy(imagePath = path)
        }
        val out = summary.copy(
            matches = summary.matches.map(::fill),
            splits = summary.splits.map(::fill),
            sharedSaves = summary.sharedSaves.map(::fill),
        )
        repo.saveSession(
            SessionRecord(
                sessionId = summary.sessionId,
                endedAt = summary.endedAt,
                participantNames = summary.participants.joinToString(", "),
                summaryJson = ProtocolJson.encodeToString(SessionSummary.serializer(), out),
            )
        )
        out
    }

    // ------------------------------------------------------------------ deck building

    private suspend fun buildMyCards(categoryIds: Set<Long>): List<CardMeta> {
        val me = _state.value.myId
        val items = repo.itemsInCategories(categoryIds.toList())
        myCardFiles.clear()
        return items.map { item ->
            val id = "$me:${item.id}"
            item.imagePath?.takeIf { File(it).exists() }?.let { myCardFiles[id] = it }
            CardMeta(
                id = id,
                ownerIds = listOf(me),
                title = item.title,
                url = item.sourceUrl,
                description = item.description,
                categories = repo.categoryNamesOf(item.id).take(4),
                hasImage = id in myCardFiles,
            )
        }
    }

    /** Same link saved by multiple people → one card, all of them as owners. Then shuffle. */
    private fun mergeDeck(cards: List<CardMeta>): List<CardMeta> =
        DeckMerger.merge(cards).shuffled(Random(_state.value.sessionId.hashCode()))

    // ------------------------------------------------------------------ sending

    private fun send(endpointId: String, msg: Msg) = sendTo(listOf(endpointId), msg)

    private fun broadcast(msg: Msg) {
        val endpoints = endpointToParticipant.keys.toList()
        if (endpoints.isNotEmpty()) sendTo(endpoints, msg)
    }

    private fun sendTo(endpoints: List<String>, msg: Msg) {
        val json = ProtocolJson.encodeToString(Msg.serializer(), msg)
        val bytes = json.encodeToByteArray()
        if (bytes.size <= MAX_BYTES) {
            client.sendPayload(endpoints, Payload.fromBytes(bytes))
            return
        }
        val parts = json.chunked(CHUNK_CHARS)
        val msgId = Random.nextLong()
        parts.forEachIndexed { i, part ->
            val chunk = ProtocolJson.encodeToString(Msg.serializer(), Msg.Chunk(msgId, i, parts.size, part))
            client.sendPayload(endpoints, Payload.fromBytes(chunk.encodeToByteArray()))
        }
    }

    private fun sendFile(endpointId: String, cardId: String, path: String) {
        val payload = runCatching { Payload.fromFile(File(path)) }.getOrNull() ?: return
        send(endpointId, Msg.FileHeader(payload.id, cardId))
        client.sendPayload(endpointId, payload)
    }

    private fun broadcastRoster() {
        val s = _state.value
        if (s.isHost) broadcast(Msg.Roster(s.sessionId, s.participants))
    }

    private fun copyIncoming(payload: Payload): File? = runCatching {
        val pfd = payload.asFile()?.asParcelFileDescriptor() ?: return null
        val dest = File(sessionDir, "${payload.id}.jpg")
        pfd.use { fd -> java.io.FileInputStream(fd.fileDescriptor).use { input -> FileOutputStream(dest).use { input.copyTo(it) } } }
        payload.asFile()?.asUri()?.let { uri -> runCatching { appContext.contentResolver.delete(uri, null, null) } }
        dest
    }.onFailure { DebugLog.w(TAG, "copy failed", it) }.getOrNull()

    // ------------------------------------------------------------------ helpers

    private fun updateParticipant(id: String, f: (Participant) -> Participant) =
        _state.update { s -> s.copy(participants = s.participants.map { if (it.id == id) f(it) else it }) }

    private fun fail(what: String, error: Throwable) {
        DebugLog.w(TAG, what, error)
        Diagnostics.recordError(what, error)
        _state.update { it.copy(phase = Phase.IDLE, message = userMessage(what, error), messageIsError = true) }
    }

    /** "Couldn't start hosting (8 INTERNAL_ERROR). Bluetooth is off." */
    private fun userMessage(what: String, error: Throwable): String {
        val code = (error as? com.google.android.gms.common.api.ApiException)?.statusCode
        val detail = code?.let { "$it ${ConnectionsStatusCodes.getStatusCodeString(it)}" } ?: error.message
        return "$what ($detail)." + (Diagnostics.nearbyHint(appContext)?.let { " $it" } ?: "")
    }

    private fun resetInternals() {
        endpointToParticipant.clear()
        hostEndpoint = null
        contributions.clear()
        votes.clear()
        myCardFiles.clear()
        pendingHeaders.clear()
        incomingFiles.clear()
        completedFiles.clear()
        chunkBuffers.clear()
        receivedGuestFiles.clear()
        receivedHostFiles.clear()
    }

    private companion object {
        const val TAG = "SessionManager"
        const val SERVICE_ID = "dev.tasty.session"
        val STRATEGY: Strategy = Strategy.P2P_STAR
        const val MAX_BYTES = 30_000 // Nearby's BYTES payloads cap out around 32 KB
        const val CHUNK_CHARS = 4_000
    }
}
