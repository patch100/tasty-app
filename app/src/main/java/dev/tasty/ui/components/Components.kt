package dev.tasty.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.tasty.data.Urls
import java.io.File
import kotlin.math.absoluteValue

data class ChipOption(val id: Long, val label: String)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryChips(
    options: List<ChipOption>,
    selected: Set<Long>,
    onToggle: (Long) -> Unit,
    onCreate: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var showNew by remember { mutableStateOf(false) }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { opt ->
            val isSel = opt.id in selected
            FilterChip(
                selected = isSel,
                onClick = { onToggle(opt.id) },
                label = { Text(opt.label) },
                leadingIcon = if (isSel) {
                    { Icon(Icons.Default.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
                } else null,
            )
        }
        if (onCreate != null) {
            AssistChip(
                onClick = { showNew = true },
                label = { Text("New category") },
                leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(FilterChipDefaults.IconSize)) },
            )
        }
    }
    if (showNew && onCreate != null) {
        TextPromptDialog(
            title = "New category",
            initial = "",
            confirm = "Create",
            onDismiss = { showNew = false },
            onConfirm = { onCreate(it); showNew = false },
        )
    }
}

@Composable
fun TextPromptDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Shows an item's image, or a colorful link placeholder when it's URL-only. */
@Composable
fun ItemImage(
    imagePath: String?,
    url: String?,
    title: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    if (imagePath != null) {
        AsyncImage(model = File(imagePath), contentDescription = title, modifier = modifier, contentScale = contentScale)
    } else {
        val seed = (url ?: title ?: "").hashCode().absoluteValue
        val palette = listOf(
            Color(0xFFFF5A5F) to Color(0xFFFFB400),
            Color(0xFF00A699) to Color(0xFF3D5AFE),
            Color(0xFF8E24AA) to Color(0xFFFF4081),
            Color(0xFF43A047) to Color(0xFF00BCD4),
        )
        val (a, b) = palette[seed % palette.size]
        Box(modifier.background(Brush.linearGradient(listOf(a, b))), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                Icon(Icons.Default.Link, null, tint = Color.White, modifier = Modifier.size(32.dp))
                Text(
                    title ?: Urls.domain(url) ?: "Link",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Urls.domain(url)?.let { Text(it, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action()
        }
    }
}
