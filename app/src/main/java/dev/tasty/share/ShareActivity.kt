package dev.tasty.share

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tasty.container
import dev.tasty.ui.theme.TastyTheme

/** Receives shares from any app: photos, links, and Recents screenshots (image + page link). */
class ShareActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val shared = SharedContentParser.parse(intent)
        val app = container
        setContent {
            TastyTheme {
                val vm = viewModel { ItemEditorViewModel(app) }
                LaunchedEffect(Unit) { vm.init(shared) }
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("Save to Tasty") },
                            navigationIcon = { IconButton(onClick = ::finish) { Icon(Icons.Default.Close, "Cancel") } },
                        )
                    },
                ) { padding ->
                    ItemEditorContent(vm, onSaved = { n ->
                        Toast.makeText(this, if (n == 1) "Saved" else "Saved $n items", Toast.LENGTH_SHORT).show()
                        finish()
                    }, modifier = Modifier.padding(padding))
                }
            }
        }
    }
}
