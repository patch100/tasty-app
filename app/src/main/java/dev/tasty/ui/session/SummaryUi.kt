package dev.tasty.ui.session

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tasty.container
import dev.tasty.data.Urls
import dev.tasty.session.ProtocolJson
import dev.tasty.session.SessionSummary
import dev.tasty.session.SummaryCard
import dev.tasty.ui.components.EmptyState
import dev.tasty.ui.components.ItemImage
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
fun SummaryContent(
    summary: SessionSummary,
    modifier: Modifier = Modifier,
    savedTo: String? = null,
    onSaveMatches: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null,
) {
    val unanimous = summary.matches.count { it.everyoneLiked }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        unanimous > 0 -> "You all liked $unanimous of ${summary.totalCards}"
                        summary.matches.isNotEmpty() -> "No perfect matches — here's the closest"
                        else -> "No votes yet"
                    },
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                )
                Text(summary.participants.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (onSaveMatches != null || onDone != null) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onSaveMatches?.let {
                    Button(onClick = it, enabled = savedTo == null && summary.matches.isNotEmpty()) {
                        Text(savedTo?.let { name -> "Saved to “$name”" } ?: "Save matches to my library")
                    }
                }
                onDone?.let { OutlinedButton(onClick = it) { Text("Done") } }
            }
        }

        itemsIndexed(summary.matches, key = { _, c -> "match-" + c.cardId }) { i, card -> MatchCard(i + 1, card) }

        if (summary.sharedSaves.isNotEmpty()) {
            item { SectionTitle("Great minds", "Links more than one of you had already saved") }
            items(summary.sharedSaves, key = { "shared-" + it.cardId }) { MatchCard(null, it) }
        }

        if (summary.vibes.isNotEmpty()) {
            item { SectionTitle("Category vibes", "Average group enthusiasm by category") }
            items(summary.vibes, key = { "vibe-" + it.name }) { v ->
                Column {
                    Row { Text(v.name, Modifier.weight(1f)); Text("%.1f".format(v.avgScore)) }
                    // Map score range [-2, 3.5] onto the bar
                    LinearProgressIndicator(progress = { ((v.avgScore + 2) / 5.5).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        if (summary.splits.isNotEmpty()) {
            item { SectionTitle("Hot takes", "Where you disagreed the most") }
            items(summary.splits, key = { "split-" + it.cardId }) { MatchCard(null, it) }
        }
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column(Modifier.padding(top = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatchCard(rank: Int?, card: SummaryCard) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box {
                ItemImage(
                    card.imagePath?.takeIf { File(it).exists() }, card.url, card.title,
                    Modifier.size(width = 96.dp, height = 120.dp).clip(RoundedCornerShape(12.dp)),
                )
                rank?.let {
                    Text(
                        "#$it", fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(6.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(card.title ?: Urls.domain(card.url) ?: "Untitled", style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                card.url?.let { url ->
                    Text(
                        Urls.domain(url) ?: url,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
                    )
                }
                card.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    card.reactions.forEach { (name, r) -> SuggestionChip(onClick = {}, label = { Text("${r.emoji} $name") }) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- history

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onOpen: (String) -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.container
    val sessions by app.repository.sessions.collectAsState(initial = emptyList())
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Past sessions") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        if (sessions.isEmpty()) {
            EmptyState("No sessions yet", "Swipe together with a friend and the results land here.", Modifier.padding(padding))
        } else {
            LazyColumn(Modifier.padding(padding)) {
                items(sessions, key = { it.sessionId }) { s ->
                    ListItem(
                        supportingContent = { Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.endedAt))) },
                        modifier = Modifier.clickable { onOpen(s.sessionId) },
                    ) { Text(s.participantNames) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryDetailScreen(sessionId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.container
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<SessionSummary?>(null) }
    LaunchedEffect(sessionId) {
        summary = app.repository.session(sessionId)?.let {
            runCatching { ProtocolJson.decodeFromString(SessionSummary.serializer(), it.summaryJson) }.getOrNull()
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Session results") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = {
                        scope.launch {
                            app.repository.deleteSession(sessionId)
                            File(context.filesDir, "history/$sessionId").deleteRecursively()
                            onBack()
                        }
                    }) { Icon(Icons.Default.Delete, "Delete") }
                },
            )
        },
    ) { padding ->
        summary?.let { SummaryContent(it, Modifier.padding(padding)) }
            ?: Box(Modifier.padding(padding).fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { Text("Loading…") }
    }
}
