package dev.tasty.ui.library

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tasty.container
import dev.tasty.data.Item
import dev.tasty.data.Urls
import dev.tasty.share.ItemEditorContent
import dev.tasty.share.ItemEditorViewModel
import dev.tasty.ui.components.CategoryChips
import dev.tasty.ui.components.ChipOption
import dev.tasty.ui.components.EmptyState
import dev.tasty.ui.components.ItemImage
import dev.tasty.ui.components.TextPromptDialog
import kotlinx.coroutines.launch

private const val ALL = -1L
private const val UNCATEGORIZED = -2L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpenItem: (Long) -> Unit,
    onAdd: () -> Unit,
    onStartSession: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
) {
    val app = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val categories by app.repository.categories.collectAsState(initial = emptyList())
    var filter by rememberSaveable { mutableLongStateOf(ALL) }
    val itemsFlow = remember(filter) {
        when (filter) {
            ALL -> app.repository.allItems
            UNCATEGORIZED -> app.repository.uncategorized
            else -> app.repository.itemsIn(filter)
        }
    }
    val items by itemsFlow.collectAsState(initial = emptyList())
    val describing by app.describer.busy.collectAsState()
    var menuFor by remember { mutableStateOf<Long?>(null) }
    var renaming by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var showNewCategory by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tasty") },
                actions = {
                    categories.firstOrNull { it.id == filter }?.let { c ->
                        Box {
                            IconButton(onClick = { menuFor = c.id }) { Icon(Icons.Default.Edit, "Edit category") }
                            DropdownMenu(expanded = menuFor == c.id, onDismissRequest = { menuFor = null }) {
                                DropdownMenuItem(
                                    text = { Text("Rename \"${c.name}\"") },
                                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                                    onClick = { renaming = c.id to c.name; menuFor = null },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete category (keeps items)") },
                                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                                    onClick = {
                                        scope.launch { app.repository.deleteCategory(c.id) }
                                        filter = ALL
                                        menuFor = null
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = onHistory) { Icon(Icons.Default.History, "Past sessions") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FloatingActionButton(onClick = onAdd) { Icon(Icons.Default.Add, "Add") }
                ExtendedFloatingActionButton(
                    onClick = onStartSession,
                    icon = { Icon(Icons.Default.People, null) },
                    text = { Text("Swipe together") },
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { FilterChip(filter == ALL, { filter = ALL }, { Text("All") }) }
                items(categories, key = { it.id }) { c ->
                    FilterChip(filter == c.id, { filter = c.id }, { Text("${c.name} · ${c.count}") })
                }
                item { FilterChip(filter == UNCATEGORIZED, { filter = UNCATEGORIZED }, { Text("Uncategorized") }) }
                item { FilterChip(false, { showNewCategory = true }, { Text("+ Category") }) }
            }

            if (items.isEmpty()) {
                EmptyState(
                    title = "Nothing saved yet",
                    body = "Share a photo or link to Tasty from any app — or open Recents, tap a page's " +
                        "screenshot and hit Share to save the picture with its link.",
                )
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 160.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                ) {
                    items(items, key = { it.id }) { item ->
                        ItemTile(item, describing = item.id in describing, onClick = { onOpenItem(item.id) })
                    }
                }
            }
        }
    }

    renaming?.let { (id, name) ->
        TextPromptDialog("Rename category", name, "Save", { renaming = null }) {
            scope.launch { app.repository.renameCategory(id, it) }
            renaming = null
        }
    }
    if (showNewCategory) {
        TextPromptDialog("New category", "", "Create", { showNewCategory = false }) {
            scope.launch { filter = app.repository.ensureCategory(it) }
            showNewCategory = false
        }
    }
}

@Composable
private fun ItemTile(item: Item, describing: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)
    ) {
        ItemImage(
            item.imagePath, item.sourceUrl, item.title,
            Modifier.fillMaxWidth()
                // Images keep their own aspect ratio (a min height would letterbox wide og:images);
                // link-only tiles have no intrinsic size, so give the gradient a fixed height.
                .then(if (item.imagePath == null) Modifier.height(140.dp) else Modifier.heightIn(max = 320.dp))
                .clip(RoundedCornerShape(16.dp)),
            contentScale = ContentScale.FillWidth,
        )
        if (describing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        val caption = item.title ?: Urls.domain(item.sourceUrl)
        if (caption != null && item.imagePath != null) {
            Text(
                caption, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddItemScreen(onDone: () -> Unit) {
    val app = LocalContext.current.container
    val vm = viewModel { ItemEditorViewModel(app) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add to Tasty") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        ItemEditorContent(vm, onSaved = { onDone() }, modifier = Modifier.padding(padding))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailScreen(itemId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.container
    val scope = rememberCoroutineScope()
    val item by remember(itemId) { app.repository.item(itemId) }.collectAsState(initial = null)
    val mine by remember(itemId) { app.repository.categoriesOf(itemId) }.collectAsState(initial = emptyList())
    val all by app.repository.categories.collectAsState(initial = emptyList())
    val describing by app.describer.busy.collectAsState()
    val describeFailures by app.describer.failures.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item?.title ?: "Saved item", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { editing = true }) { Icon(Icons.Default.Edit, "Edit") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete") }
                },
            )
        },
    ) { padding ->
        val it = item ?: return@Scaffold
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ItemImage(
                it.imagePath, it.sourceUrl, it.title,
                Modifier.fillMaxWidth().then(if (it.imagePath == null) Modifier.aspectRatio(1.6f) else Modifier)
                    .clip(RoundedCornerShape(20.dp)),
                contentScale = ContentScale.FillWidth,
            )
            it.sourceUrl?.let { url ->
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.size(8.dp))
                Text("Vibe", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { app.describer.enqueue(it.id) }, enabled = it.id !in describing) {
                    Text(if (it.description == null) "Describe" else "Redo")
                }
            }
            if (it.id in describing) LinearProgressIndicator(Modifier.fillMaxWidth())
            describeFailures[it.id]?.takeIf { _ -> it.id !in describing }?.let { reason ->
                Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            Text(
                it.description ?: "No description yet. Uses on-device Gemini Nano when available, " +
                    "or Gemini Flash-Lite if you add an API key in Settings.",
                style = MaterialTheme.typography.bodyLarge,
                color = if (it.description == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )

            Text("Categories", style = MaterialTheme.typography.titleSmall)
            val mineIds = mine.map { c -> c.id }.toSet()
            CategoryChips(
                options = all.map { c -> ChipOption(c.id, c.name) },
                selected = mineIds,
                onToggle = { cid -> scope.launch { app.repository.setInCategory(it.id, cid, cid !in mineIds) } },
                onCreate = { name ->
                    scope.launch { app.repository.setInCategory(it.id, app.repository.ensureCategory(name), true) }
                },
            )
            Spacer(Modifier.height(32.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this item?") },
            text = { Text("The image is removed from Tasty's storage.") },
            confirmButton = {
                TextButton(onClick = {
                    item?.let { scope.launch { app.repository.deleteItem(it); onBack() } }
                    confirmDelete = false
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (editing) item?.let { EditDialog(it, onDismiss = { editing = false }) }
}

@Composable
private fun EditDialog(item: Item, onDismiss: () -> Unit) {
    val app = LocalContext.current.container
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(item.title.orEmpty()) }
    var url by remember { mutableStateOf(item.sourceUrl.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("Link") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { app.repository.updateItem(item.id, title, url); onDismiss() } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
