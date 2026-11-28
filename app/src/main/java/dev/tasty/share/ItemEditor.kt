package dev.tasty.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tasty.AppContainer
import dev.tasty.data.ImageSource
import dev.tasty.data.LinkPreviewer
import dev.tasty.data.Urls
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What another app handed us via the share sheet. */
data class SharedContent(val imageUris: List<Uri>, val url: String?, val title: String?)

object SharedContentParser {
    /**
     * Handles plain image shares, URL shares (e.g. Chrome "Share"), and Android 14+ overview/Recents
     * screenshots, which attach the page link alongside the image (as EXTRA_TEXT and/or ClipData).
     */
    fun parse(intent: Intent): SharedContent {
        val uris = linkedSetOf<Uri>()
        val texts = mutableListOf<CharSequence>()

        when (intent.action) {
            Intent.ACTION_SEND -> intent.streamExtra()?.let(uris::add)
            Intent.ACTION_SEND_MULTIPLE -> uris += intent.streamListExtra()
        }
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let(texts::add)
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                val item = clip.getItemAt(i)
                item.uri?.let { u ->
                    if (u.scheme == "http" || u.scheme == "https") texts += u.toString() else uris += u
                }
                item.text?.let(texts::add)
            }
        }
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE)
        val url = texts.firstNotNullOfOrNull { Urls.firstUrl(it) } ?: Urls.firstUrl(subject)
        // If the shared text is more than just the link, use the rest as a title hint.
        val textTitle = texts.firstOrNull()?.toString()?.replace(url ?: "\u0000", "")?.trim()?.takeIf { it.length in 2..140 }
        return SharedContent(uris.toList(), url, subject?.takeIf { it != url } ?: textTitle)
    }

    @Suppress("DEPRECATION")
    private fun Intent.streamExtra(): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else getParcelableExtra(Intent.EXTRA_STREAM) as? Uri

    @Suppress("DEPRECATION")
    private fun Intent.streamListExtra(): List<Uri> =
        if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
}

data class EditorState(
    val imageUris: List<Uri> = emptyList(),
    val webImageUrl: String? = null,
    val url: String = "",
    val title: String = "",
    val selectedCategoryIds: Set<Long> = emptySet(),
    val loadingPreview: Boolean = false,
    val saving: Boolean = false,
    val savedCount: Int? = null,
    val error: String? = null,
) {
    val hasImage get() = imageUris.isNotEmpty() || webImageUrl != null
    val canSave get() = !saving && (hasImage || url.isNotBlank())
}

class ItemEditorViewModel(private val app: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()
    val categories = app.repository.categories.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var previewJob: Job? = null
    private var initialized = false

    fun init(content: SharedContent) {
        if (initialized) return
        initialized = true
        _state.update { it.copy(imageUris = content.imageUris, title = content.title.orEmpty()) }
        content.url?.let { setUrl(it, debounce = false) }
    }

    fun addImages(uris: List<Uri>) = _state.update { it.copy(imageUris = (it.imageUris + uris).distinct()) }
    fun removeImage(uri: Uri) = _state.update { it.copy(imageUris = it.imageUris - uri) }
    fun clearWebImage() = _state.update { it.copy(webImageUrl = null) }
    fun setTitle(v: String) = _state.update { it.copy(title = v) }

    fun setUrl(v: String, debounce: Boolean = true) {
        _state.update { it.copy(url = v) }
        previewJob?.cancel()
        val url = Urls.firstUrl(v) ?: return
        previewJob = viewModelScope.launch {
            if (debounce) delay(600)
            _state.update { it.copy(loadingPreview = true) }
            val preview = LinkPreviewer.fetch(url)
            _state.update { s ->
                s.copy(
                    loadingPreview = false,
                    title = s.title.ifBlank { preview?.title.orEmpty() },
                    // Only use the page's og:image when the user didn't share their own picture.
                    webImageUrl = if (s.imageUris.isEmpty()) preview?.imageUrl else s.webImageUrl,
                )
            }
        }
    }

    fun toggleCategory(id: Long) = _state.update {
        it.copy(selectedCategoryIds = if (id in it.selectedCategoryIds) it.selectedCategoryIds - id else it.selectedCategoryIds + id)
    }

    fun createCategory(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val id = app.repository.ensureCategory(name)
            _state.update { it.copy(selectedCategoryIds = it.selectedCategoryIds + id) }
        }
    }

    fun save() {
        val s = _state.value
        if (!s.canSave) return
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val url = Urls.firstUrl(s.url) ?: s.url.takeIf { it.isNotBlank() }
            val sources: List<ImageSource?> = when {
                s.imageUris.isNotEmpty() -> s.imageUris.map { ImageSource.FromUri(it) }
                s.webImageUrl != null -> listOf(ImageSource.FromWeb(s.webImageUrl))
                else -> listOf(null)
            }
            var saved = 0
            for (src in sources) {
                if (app.repository.saveItem(src, url, s.title, null, s.selectedCategoryIds) != null) saved++
            }
            _state.update {
                if (saved > 0) it.copy(saving = false, savedCount = saved)
                else it.copy(saving = false, error = "Couldn't read that image")
            }
        }
    }
}
