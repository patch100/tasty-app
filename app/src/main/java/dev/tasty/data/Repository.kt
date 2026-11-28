package dev.tasty.data

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/** Where an image to save comes from. */
sealed interface ImageSource {
    data class FromUri(val uri: Uri) : ImageSource
    data class FromBytes(val bytes: ByteArray) : ImageSource
    data class FromFile(val file: File) : ImageSource
    data class FromWeb(val url: String) : ImageSource
}

class LibraryRepository(
    private val dao: LibraryDao,
    private val images: ImageStore,
    private val onItemSaved: (Long) -> Unit,
) {
    val categories: Flow<List<CategoryWithCount>> = dao.observeCategories()
    val allItems: Flow<List<Item>> = dao.observeItems()
    val uncategorized: Flow<List<Item>> = dao.observeUncategorized()
    val sessions: Flow<List<SessionRecord>> = dao.observeSessions()

    fun itemsIn(categoryId: Long) = dao.observeItemsIn(categoryId)
    fun item(id: Long) = dao.observeItem(id)
    fun categoriesOf(itemId: Long) = dao.observeCategoriesOf(itemId)

    suspend fun itemsInCategories(ids: List<Long>) = if (ids.isEmpty()) emptyList() else dao.itemsInCategories(ids)
    suspend fun categoryNamesOf(itemId: Long) = dao.categoryNamesOf(itemId)
    suspend fun getItem(id: Long) = dao.item(id)

    suspend fun ensureCategory(name: String): Long {
        val clean = name.trim()
        require(clean.isNotEmpty())
        dao.categoryByName(clean)?.let { return it.id }
        val id = dao.insertCategory(Category(name = clean))
        return if (id > 0) id else dao.categoryByName(clean)!!.id
    }

    suspend fun renameCategory(id: Long, name: String) = dao.renameCategory(id, name.trim())
    suspend fun deleteCategory(id: Long) = dao.deleteCategory(id)

    /** Returns the new item id, or null if there was nothing usable to save. */
    suspend fun saveItem(
        image: ImageSource?,
        url: String?,
        title: String?,
        description: String?,
        categoryIds: Collection<Long>,
    ): Long? {
        val path = when (image) {
            is ImageSource.FromUri -> images.saveFromUri(image.uri)
            is ImageSource.FromBytes -> images.saveFromBytes(image.bytes)
            is ImageSource.FromFile -> images.saveFromFile(image.file)
            is ImageSource.FromWeb -> LinkPreviewer.download(image.url)?.let { images.saveFromBytes(it) }
            null -> null
        }
        if (path == null && url.isNullOrBlank()) return null
        val id = dao.insertItemWithCategories(
            Item(
                imagePath = path,
                sourceUrl = url?.trim()?.takeIf { it.isNotEmpty() },
                title = title?.trim()?.takeIf { it.isNotEmpty() },
                description = description?.trim()?.takeIf { it.isNotEmpty() },
            ),
            categoryIds,
        )
        onItemSaved(id)
        return id
    }

    suspend fun updateItem(id: Long, title: String?, url: String?) =
        dao.setTitleAndUrl(id, title?.trim()?.ifEmpty { null }, url?.trim()?.ifEmpty { null })

    suspend fun setDescription(id: Long, description: String?) = dao.setDescription(id, description)

    suspend fun setInCategory(itemId: Long, categoryId: Long, inCategory: Boolean) {
        if (inCategory) dao.link(listOf(ItemCategory(itemId, categoryId))) else dao.unlink(itemId, categoryId)
    }

    suspend fun deleteItem(item: Item) {
        dao.deleteItem(item.id)
        images.delete(item.imagePath)
    }

    suspend fun itemsWithoutDescription() = dao.itemsWithoutDescription()

    suspend fun saveSession(record: SessionRecord) = dao.insertSession(record)
    suspend fun session(id: String) = dao.session(id)
    suspend fun deleteSession(id: String) = dao.deleteSession(id)
}

/** Tiny SharedPreferences-backed settings. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("tasty", Context.MODE_PRIVATE)

    /** Stable id for this install; identifies "me" in sessions. */
    val deviceId: String = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().take(8).also {
        prefs.edit().putString("device_id", it).apply()
    }

    private val _displayName = MutableStateFlow(
        prefs.getString("display_name", null)
            // The name the user gave the phone (Settings → About phone), e.g. "Sam's Pixel"
            ?: runCatching { android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL,
    )
    val displayName: StateFlow<String> = _displayName.asStateFlow()
    fun setDisplayName(v: String) { _displayName.value = v; prefs.edit().putString("display_name", v).apply() }

    private val _autoDescribe = MutableStateFlow(prefs.getBoolean("auto_describe", true))
    val autoDescribe: StateFlow<Boolean> = _autoDescribe.asStateFlow()
    fun setAutoDescribe(v: Boolean) { _autoDescribe.value = v; prefs.edit().putBoolean("auto_describe", v).apply() }

    private val _geminiApiKey = MutableStateFlow(prefs.getString("gemini_key", "") ?: "")
    val geminiApiKey: StateFlow<String> = _geminiApiKey.asStateFlow()
    fun setGeminiApiKey(v: String) { _geminiApiKey.value = v.trim(); prefs.edit().putString("gemini_key", v.trim()).apply() }

    private val _geminiModel = MutableStateFlow(prefs.getString("gemini_model", null) ?: DEFAULT_CLOUD_MODEL)
    val geminiModel: StateFlow<String> = _geminiModel.asStateFlow()
    fun setGeminiModel(v: String) { _geminiModel.value = v.trim(); prefs.edit().putString("gemini_model", v.trim()).apply() }

    companion object {
        const val DEFAULT_CLOUD_MODEL = "gemini-flash-lite-latest"
    }
}
