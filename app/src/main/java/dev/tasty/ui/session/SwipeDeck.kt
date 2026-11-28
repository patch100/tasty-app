package dev.tasty.ui.session

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.SentimentNeutral
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tasty.data.Urls
import dev.tasty.session.CardMeta
import dev.tasty.session.Reaction
import dev.tasty.session.SessionState
import dev.tasty.ui.components.ItemImage
import dev.tasty.ui.theme.Like
import dev.tasty.ui.theme.Love
import dev.tasty.ui.theme.Meh
import dev.tasty.ui.theme.Nope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Tinder-style deck with four directions:
 *  ← Nope   → Like   ↑ Love   ↓ Meh
 * Tap a card to flip on its details (counts as a "peek" — a soft interest signal).
 * Time spent on each card is recorded as dwell.
 */
@Composable
fun SwipeDeck(
    state: SessionState,
    onVote: (CardMeta, Reaction, dwellMs: Long, peeked: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val card = state.currentCard ?: return
    val next = state.deck.getOrNull(state.index + 1)
    val names = state.participants.associate { it.id to if (it.id == state.myId) "you" else it.name }
    var fling by remember(card.id) { mutableStateOf<Reaction?>(null) }
    val loaded = state.isLoaded(card)

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${state.index + 1} / ${state.deck.size}", style = MaterialTheme.typography.labelLarge)
            LinearProgressIndicator(
                progress = { state.index / state.deck.size.toFloat() },
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            )
            state.participants.filter { it.id != state.myId }.forEach {
                Text("${it.name.take(10)} ${it.swiped}/${state.deck.size}", style = MaterialTheme.typography.labelSmall)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (next != null && state.isLoaded(next)) {
                CardFace(next, state.cardFiles[next.id], names, showInfo = false,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 0.94f; scaleY = 0.94f; translationY = 24f })
            }
            if (loaded) {
                SwipeableCard(
                    card = card,
                    imagePath = state.cardFiles[card.id],
                    names = names,
                    fling = fling,
                    onSwiped = { reaction, dwell, peeked -> onVote(card, reaction, dwell, peeked) },
                )
            } else {
                Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(24.dp), tonalElevation = 2.dp) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        CircularProgressIndicator()
                        Text("Receiving photos… ${state.filesPending} to go", Modifier.padding(16.dp))
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ReactionButton(Icons.Default.Close, "Nope", Nope, 64, loaded) { fling = Reaction.NOPE }
            ReactionButton(Icons.Default.SentimentNeutral, "Meh", Meh, 52, loaded) { fling = Reaction.MEH }
            ReactionButton(Icons.Default.Star, "Love it", Love, 52, loaded) { fling = Reaction.LOVE }
            ReactionButton(Icons.Default.Favorite, "Like", Like, 64, loaded) { fling = Reaction.LIKE }
        }
        Text(
            "← nope · ↓ meh · ↑ love · like →   (tap card for details)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun ReactionButton(icon: ImageVector, label: String, color: Color, size: Int, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(size.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = color.copy(alpha = 0.14f), contentColor = color),
    ) { Icon(icon, label, Modifier.size((size / 2.2).dp)) }
}

@Composable
private fun SwipeableCard(
    card: CardMeta,
    imagePath: String?,
    names: Map<String, String>,
    fling: Reaction?,
    onSwiped: (Reaction, Long, Boolean) -> Unit,
) {
    val shownAt = remember(card.id) { System.currentTimeMillis() }
    val x = remember(card.id) { Animatable(0f) }
    val y = remember(card.id) { Animatable(0f) }
    var showInfo by remember(card.id) { mutableStateOf(false) }
    var peeked by remember(card.id) { mutableStateOf(false) }
    var gone by remember(card.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = with(LocalDensity.current) { maxWidth.toPx() }
        val h = with(LocalDensity.current) { maxHeight.toPx() }

        suspend fun flyOut(r: Reaction) {
            if (gone) return
            gone = true
            val (tx, ty) = when (r) {
                Reaction.NOPE -> -w * 1.5f to y.value
                Reaction.LIKE -> w * 1.5f to y.value
                Reaction.LOVE -> x.value to -h * 1.5f
                Reaction.MEH -> x.value to h * 1.5f
            }
            scope.launch { x.animateTo(tx, tween(260)) }
            y.animateTo(ty, tween(260))
            onSwiped(r, System.currentTimeMillis() - shownAt, peeked)
        }

        LaunchedEffect(fling) { fling?.let { flyOut(it) } }

        val likeAlpha = (x.value / (w * 0.3f)).coerceIn(0f, 1f)
        val nopeAlpha = (-x.value / (w * 0.3f)).coerceIn(0f, 1f)
        val loveAlpha = (-y.value / (h * 0.2f)).coerceIn(0f, 1f)
        val mehAlpha = (y.value / (h * 0.2f)).coerceIn(0f, 1f)

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = x.value
                    translationY = y.value
                    rotationZ = (x.value / w) * 14f
                }
                .pointerInput(card.id) {
                    detectTapGestures(onTap = { showInfo = !showInfo; peeked = true })
                }
                .pointerInput(card.id) {
                    // Track the drag synchronously; the Animatables only mirror it for drawing, so the
                    // decision never depends on whether queued snapTo calls have run yet.
                    var dx = 0f
                    var dy = 0f
                    fun springBack() = scope.launch {
                        launch { x.animateTo(0f) }
                        y.animateTo(0f)
                    }
                    detectDragGestures(
                        onDragStart = { dx = x.value; dy = y.value },
                        onDragEnd = {
                            val horizontal = abs(dx) / w > abs(dy) / h
                            val r = when {
                                horizontal && dx > w * 0.3f -> Reaction.LIKE
                                horizontal && dx < -w * 0.3f -> Reaction.NOPE
                                !horizontal && dy < -h * 0.18f -> Reaction.LOVE
                                !horizontal && dy > h * 0.18f -> Reaction.MEH
                                else -> null
                            }
                            if (r != null) scope.launch { flyOut(r) } else springBack()
                        },
                        onDragCancel = { springBack() },
                        onDrag = { change, drag ->
                            change.consume()
                            dx += drag.x
                            dy += drag.y
                            val (tx, ty) = dx to dy
                            scope.launch {
                                x.snapTo(tx)
                                y.snapTo(ty)
                            }
                        },
                    )
                },
        ) {
            CardFace(card, imagePath, names, showInfo, Modifier.fillMaxSize())
            Stamp("LIKE", Like, likeAlpha, Modifier.align(Alignment.TopStart).padding(24.dp).graphicsLayer { rotationZ = -15f })
            Stamp("NOPE", Nope, nopeAlpha, Modifier.align(Alignment.TopEnd).padding(24.dp).graphicsLayer { rotationZ = 15f })
            Stamp("LOVE", Love, loveAlpha, Modifier.align(Alignment.BottomCenter).padding(48.dp))
            Stamp("MEH", Meh, mehAlpha, Modifier.align(Alignment.TopCenter).padding(48.dp))
        }
    }
}

@Composable
private fun Stamp(text: String, color: Color, alpha: Float, modifier: Modifier) {
    if (alpha <= 0.01f) return
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Black,
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .border(4.dp, color, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
private fun CardFace(card: CardMeta, imagePath: String?, names: Map<String, String>, showInfo: Boolean, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(24.dp), shadowElevation = 6.dp) {
        Box(Modifier.fillMaxSize()) {
            ItemImage(imagePath, card.url, card.title, Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)))
            val hasText = card.title != null || card.url != null
            if (hasText || showInfo) {
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                        .padding(start = 20.dp, end = 20.dp, top = 48.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    card.title?.let {
                        Text(it, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                            maxLines = if (showInfo) 4 else 2, overflow = TextOverflow.Ellipsis)
                    }
                    Urls.domain(card.url)?.let { Text(it, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge) }
                    if (showInfo) {
                        card.description?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodyMedium) }
                        if (card.categories.isNotEmpty()) {
                            Text(card.categories.joinToString(" · "), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium)
                        }
                        val owners = card.ownerIds.mapNotNull { names[it] }
                        if (owners.isNotEmpty()) {
                            Text(
                                (if (owners.size > 1) "Saved by " else "From ") + owners.joinToString(" & "),
                                color = Color.White, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.background(Color.White.copy(alpha = 0.18f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
