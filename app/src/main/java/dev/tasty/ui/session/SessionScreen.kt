package dev.tasty.ui.session

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.tasty.container
import dev.tasty.debug.Diagnostics
import dev.tasty.session.Participant
import dev.tasty.session.Phase
import dev.tasty.session.SessionManager
import dev.tasty.session.SessionState
import dev.tasty.ui.components.CategoryChips
import dev.tasty.ui.components.ChipOption

private fun nearbyPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 37 -> arrayOf(
        Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.NEARBY_WIFI_DEVICES,
        Manifest.permission.ACCESS_LOCAL_NETWORK,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
        Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.NEARBY_WIFI_DEVICES,
    )
    Build.VERSION.SDK_INT >= 31 -> arrayOf(
        Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION,
    )
    Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    else -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(onExit: () -> Unit) {
    val context = LocalContext.current
    val app = context.container
    val session = app.session
    val state by session.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var confirmLeave by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) pendingAction?.invoke()
        else session.clearMessage().also { pendingAction = null }
    }
    fun withPermissions(action: () -> Unit) {
        val missing = nearbyPermissions().filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) action() else { pendingAction = action; permissionLauncher.launch(missing.toTypedArray()) }
    }

    val leave = { session.leave(); onExit() }
    val inSession = state.phase !in setOf(Phase.IDLE, Phase.SUMMARY)
    BackHandler { if (inSession) confirmLeave = true else leave() }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        if (state.messageIsError) {
            val result = snackbar.showSnackbar(message, actionLabel = "Debug report", withDismissAction = true, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) Diagnostics.share(context, Diagnostics.report(context))
        } else {
            snackbar.showSnackbar(message)
        }
        session.clearMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(titleFor(state)) },
                navigationIcon = {
                    IconButton(onClick = { if (inSession) confirmLeave = true else leave() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Leave")
                    }
                },
            )
        },
    ) { padding ->
        val mod = Modifier.padding(padding).fillMaxSize()
        when (state.phase) {
            Phase.IDLE -> StartChoice(
                onHost = { withPermissions(session::startHosting) },
                onJoin = { withPermissions(session::startSearching) },
                modifier = mod,
            )
            Phase.SEARCHING -> Searching(state, session, mod)
            Phase.CONNECTING -> Centered(mod) {
                CircularProgressIndicator()
                Text("Connecting to ${state.connectingTo}…")
            }
            Phase.HOSTING, Phase.LOBBY -> Lobby(state, session, mod)
            Phase.SWIPING -> SwipeDeck(state, onVote = session::vote, modifier = mod)
            Phase.WAITING -> Waiting(state, session, mod)
            Phase.SUMMARY -> state.summary?.let {
                SummaryContent(
                    it, mod,
                    savedTo = state.savedMatchesTo,
                    onSaveMatches = session::saveMatchesToLibrary,
                    onDone = leave,
                )
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave the session?") },
            text = { Text(if (state.isHost) "Everyone else will be disconnected." else "Your swipes so far still count.") },
            confirmButton = { TextButton(onClick = { confirmLeave = false; leave() }) { Text("Leave") } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Stay") } },
        )
    }
}

private fun titleFor(s: SessionState) = when (s.phase) {
    Phase.IDLE -> "Swipe together"
    Phase.HOSTING -> "Hosting"
    Phase.SEARCHING -> "Find a session"
    Phase.CONNECTING -> "Connecting"
    Phase.LOBBY -> "Lobby"
    Phase.SWIPING -> "Swipe"
    Phase.WAITING -> "Waiting for everyone"
    Phase.SUMMARY -> "Your matches"
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        content()
    }
}

@Composable
private fun StartChoice(onHost: () -> Unit, onJoin: () -> Unit, modifier: Modifier) {
    Centered(modifier) {
        Text(
            "Get phones close together. One person hosts, everyone else joins — no internet needed.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
        )
        Button(onClick = onHost, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Default.WifiTethering, null); Spacer(Modifier.size(8.dp)); Text("Host a session")
        }
        OutlinedButton(onClick = onJoin, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Default.Wifi, null); Spacer(Modifier.size(8.dp)); Text("Join a nearby session")
        }
    }
}

@Composable
private fun Searching(state: SessionState, session: SessionManager, modifier: Modifier) {
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(12.dp))
            Text("Looking for nearby hosts…")
        }
        state.discovered.forEach { host ->
            Card(onClick = { session.join(host) }, modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    supportingContent = { Text("Tap to join") },
                    leadingContent = { Icon(Icons.Default.PhoneAndroid, null) },
                ) { Text(host.name) }
            }
        }
    }
}

@Composable
private fun Lobby(state: SessionState, session: SessionManager, modifier: Modifier) {
    val app = LocalContext.current.container
    val categories by app.repository.categories.collectAsState(initial = emptyList())

    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Who's here", style = MaterialTheme.typography.titleMedium)
        state.participants.forEach { ParticipantRow(it, isMe = it.id == state.myId) }
        if (state.isHost && state.guests.isEmpty()) {
            Text("Waiting for friends to tap “Join a nearby session”…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Text("What are you bringing?", style = MaterialTheme.typography.titleMedium)
        if (categories.isEmpty()) Text("You don't have any categories yet — save some things first.")
        CategoryChips(
            options = categories.map { ChipOption(it.id, "${it.name} · ${it.count}") },
            selected = state.myCategoryIds,
            onToggle = { id ->
                val now = state.myCategoryIds
                session.setMyCategories(if (id in now) now - id else now + id)
            },
            onCreate = null,
        )
        Text("${state.myCardCount} of your items will go in the deck.", style = MaterialTheme.typography.bodySmall)

        if (state.isHost) {
            val waitingOn = state.guests.filterNot { it.ready }
            Button(
                onClick = session::startSwiping,
                enabled = waitingOn.isEmpty() && state.participants.sumOf { it.contributed } > 0,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Text(
                    if (waitingOn.isEmpty()) "Start swiping (${state.participants.sumOf { it.contributed }} cards)"
                    else "Waiting on ${waitingOn.joinToString { it.name }}"
                )
            }
        } else {
            val me = state.me
            Button(
                onClick = session::sendMyPicks,
                enabled = !state.contributionSent,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Text(
                    when {
                        !state.contributionSent -> "I'm ready — send my ${state.myCardCount} picks"
                        me?.ready == true -> "Sent! Waiting for the host to start"
                        else -> "Sending photos…"
                    }
                )
            }
        }
    }
}

@Composable
private fun ParticipantRow(p: Participant, isMe: Boolean) {
    ListItem(
        supportingContent = {
            Text(
                (if (p.isHost) "Host · " else "") +
                    if (p.ready) "${p.contributed} cards ready" else "Picking categories…"
            )
        },
        leadingContent = {
            Icon(
                if (p.ready) Icons.Default.CheckCircle else Icons.Default.HourglassTop, null,
                tint = if (p.ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    ) { Text(p.name + if (isMe) " (you)" else "") }
}

@Composable
private fun Waiting(state: SessionState, session: SessionManager, modifier: Modifier) {
    Centered(modifier) {
        Text("You're done! 🎉", style = MaterialTheme.typography.headlineSmall)
        state.participants.forEach {
            Text("${it.name}: ${it.swiped}/${state.deck.size}" + if (it.done) " ✓" else "")
        }
        if (state.isHost) {
            Button(onClick = session::finishSession) { Text("Show results now") }
        } else {
            CircularProgressIndicator()
            Text("Results appear when everyone finishes (or the host ends it).", textAlign = TextAlign.Center)
        }
    }
}
