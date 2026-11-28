package dev.tasty.share

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.tasty.ui.components.CategoryChips
import dev.tasty.ui.components.ChipOption
import dev.tasty.ui.components.ItemImage

/** Shared editor used by the share sheet and the in-app "Add" screen. */
@Composable
fun ItemEditorContent(vm: ItemEditorViewModel, onSaved: (Int) -> Unit, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) vm.addImages(uris)
    }

    LaunchedEffect(state.savedCount) { state.savedCount?.let(onSaved) }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Images
        when {
            state.imageUris.isNotEmpty() -> LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.imageUris) { uri -> Thumb(uri) { vm.removeImage(uri) } }
            }
            state.webImageUrl != null -> Box {
                AsyncImage(
                    model = state.webImageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)),
                )
                FilledTonalIconButton(onClick = vm::clearWebImage, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    Icon(Icons.Default.Close, "Remove image")
                }
            }
            state.url.isNotBlank() -> ItemImage(
                null, state.url, state.title.ifBlank { null },
                Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(16.dp)),
            )
        }
        OutlinedButton(onClick = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }) {
            Icon(Icons.Default.AddPhotoAlternate, null)
            Text("  Add photos")
        }

        OutlinedTextField(
            value = state.url,
            onValueChange = { vm.setUrl(it) },
            label = { Text("Link (optional)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.loadingPreview) LinearProgressIndicator(Modifier.fillMaxWidth())

        OutlinedTextField(
            value = state.title,
            onValueChange = vm::setTitle,
            label = { Text("Title (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text("Categories", style = MaterialTheme.typography.titleSmall)
        CategoryChips(
            options = categories.map { ChipOption(it.id, it.name) },
            selected = state.selectedCategoryIds,
            onToggle = vm::toggleCategory,
            onCreate = vm::createCategory,
        )

        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(onClick = vm::save, enabled = state.canSave, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            if (state.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(if (state.imageUris.size > 1) "Save ${state.imageUris.size} items" else "Save")
        }
    }
}

@Composable
private fun Thumb(uri: Uri, onRemove: () -> Unit) {
    Box {
        AsyncImage(
            model = uri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(width = 160.dp, height = 220.dp).clip(RoundedCornerShape(16.dp)),
        )
        FilledTonalIconButton(onClick = onRemove, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(32.dp)) {
            Icon(Icons.Default.Close, "Remove", Modifier.size(18.dp))
        }
    }
}
