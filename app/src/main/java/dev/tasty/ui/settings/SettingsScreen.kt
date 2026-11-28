package dev.tasty.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import dev.tasty.ai.NanoDescriber
import dev.tasty.container
import dev.tasty.debug.Diagnostics
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.container
    val settings = app.settings
    val scope = rememberCoroutineScope()
    val name by settings.displayName.collectAsState()
    val auto by settings.autoDescribe.collectAsState()
    val key by settings.geminiApiKey.collectAsState()
    val model by settings.geminiModel.collectAsState()
    var nanoStatus by remember { mutableStateOf<NanoDescriber.Status?>(null) }
    var queued by remember { mutableStateOf<Int?>(null) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { nanoStatus = app.describer.nano.status() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = name, onValueChange = settings::setDisplayName,
                label = { Text("Your name (shown to nearby phones)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            HorizontalDivider()

            Text("AI descriptions", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Describe new saves automatically", Modifier.weight(1f))
                Switch(checked = auto, onCheckedChange = settings::setAutoDescribe)
            }
            Text(
                "On-device Gemini Nano: " + when (nanoStatus) {
                    null -> "checking…"
                    NanoDescriber.Status.AVAILABLE -> "ready ✓"
                    NanoDescriber.Status.DOWNLOADABLE -> "supported, not downloaded yet"
                    NanoDescriber.Status.DOWNLOADING -> "downloading…"
                    NanoDescriber.Status.UNAVAILABLE -> "not supported on this phone"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (nanoStatus == NanoDescriber.Status.DOWNLOADABLE) {
                OutlinedButton(onClick = { app.describer.nano.downloadIfNeeded(); nanoStatus = NanoDescriber.Status.DOWNLOADING }) {
                    Text("Download Gemini Nano")
                }
            }
            Text(
                "Cloud fallback (optional): paste a Gemini API key from aistudio.google.com. " +
                    "Images are only sent to Google when Nano isn't available.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val keyState = rememberTextFieldState(key)
            LaunchedEffect(keyState) {
                snapshotFlow { keyState.text.toString() }.collect { settings.setGeminiApiKey(it) }
            }
            OutlinedSecureTextField(state = keyState, label = { Text("Gemini API key") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                value = model, onValueChange = settings::setGeminiModel, label = { Text("Cloud model") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { scope.launch { queued = app.describer.describeAllMissing() } }) {
                Text("Describe everything missing a description")
            }
            queued?.let { Text("Queued $it items") }
            HorizontalDivider()

            Text("Troubleshooting", style = MaterialTheme.typography.titleMedium)
            Text(
                "A text report of this phone's Bluetooth, Wi-Fi and permission state, recent session events and the " +
                    "app's own log. It includes your display name, not your API key or saved items.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { Diagnostics.share(context, Diagnostics.report(context)) } }) {
                    Text("Share debug report")
                }
                OutlinedButton(onClick = {
                    scope.launch { Diagnostics.copy(context, Diagnostics.report(context)); copied = true }
                }) { Text(if (copied) "Copied" else "Copy") }
            }
        }
    }
}
