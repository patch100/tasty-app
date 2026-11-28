package dev.tasty.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "categories", indices = [Index(value = ["name"], unique = true)])
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * A saved thing: an image, a URL, or (ideally) both.
 * [imagePath] is an absolute path inside the app's private files dir.
 */
@Entity(tableName = "items")
data class Item(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val imagePath: String?,
    val sourceUrl: String?,
    val title: String?,
    val description: String?,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "item_categories",
    primaryKeys = ["itemId", "categoryId"],
    foreignKeys = [
        ForeignKey(entity = Item::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Category::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("categoryId")],
)
data class ItemCategory(val itemId: Long, val categoryId: Long)

/** A finished swipe session. [summaryJson] is a serialized [dev.tasty.session.SessionSummary]. */
@Entity(tableName = "sessions")
data class SessionRecord(
    @PrimaryKey val sessionId: String,
    val endedAt: Long,
    val participantNames: String,
    val summaryJson: String,
)

data class CategoryWithCount(val id: Long, val name: String, val count: Int)

@Dao
interface LibraryDao {
    // Categories
    @Query(
        """SELECT c.id, c.name, COUNT(ic.itemId) AS count FROM categories c
           LEFT JOIN item_categories ic ON ic.categoryId = c.id
           GROUP BY c.id ORDER BY c.name COLLATE NOCASE"""
    )
    fun observeCategories(): Flow<List<CategoryWithCount>>

    @Query("SELECT * FROM categories WHERE name = :name LIMIT 1")
    suspend fun categoryByName(name: String): Category?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategory(category: Category): Long

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteCategory(id: Long)

    @Query("UPDATE categories SET name = :name WHERE id = :id")
    suspend fun renameCategory(id: Long, name: String)

    // Items
    @Query("SELECT * FROM items ORDER BY createdAt DESC")
    fun observeItems(): Flow<List<Item>>

    @Query(
        """SELECT i.* FROM items i JOIN item_categories ic ON ic.itemId = i.id
           WHERE ic.categoryId = :categoryId ORDER BY i.createdAt DESC"""
    )
    fun observeItemsIn(categoryId: Long): Flow<List<Item>>

    @Query(
        """SELECT * FROM items WHERE id NOT IN (SELECT itemId FROM item_categories)
           ORDER BY createdAt DESC"""
    )
    fun observeUncategorized(): Flow<List<Item>>

    @Query(
        """SELECT DISTINCT i.* FROM items i JOIN item_categories ic ON ic.itemId = i.id
           WHERE ic.categoryId IN (:categoryIds) ORDER BY i.createdAt DESC"""
    )
    suspend fun itemsInCategories(categoryIds: List<Long>): List<Item>

    @Query("SELECT * FROM items WHERE id = :id")
    fun observeItem(id: Long): Flow<Item?>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun item(id: Long): Item?

    @Query("SELECT * FROM items WHERE description IS NULL OR description = ''")
    suspend fun itemsWithoutDescription(): List<Item>

    @Insert
    suspend fun insertItem(item: Item): Long

    @Query("UPDATE items SET description = :description WHERE id = :id")
    suspend fun setDescription(id: Long, description: String?)

    @Query("UPDATE items SET title = :title, sourceUrl = :url WHERE id = :id")
    suspend fun setTitleAndUrl(id: Long, title: String?, url: String?)

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun deleteItem(id: Long)

    // Item <-> category
    @Query("SELECT c.* FROM categories c JOIN item_categories ic ON ic.categoryId = c.id WHERE ic.itemId = :itemId")
    fun observeCategoriesOf(itemId: Long): Flow<List<Category>>

    @Query("SELECT c.name FROM categories c JOIN item_categories ic ON ic.categoryId = c.id WHERE ic.itemId = :itemId")
    suspend fun categoryNamesOf(itemId: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun link(links: List<ItemCategory>)

    @Query("DELETE FROM item_categories WHERE itemId = :itemId AND categoryId = :categoryId")
    suspend fun unlink(itemId: Long, categoryId: Long)

    @Transaction
    suspend fun insertItemWithCategories(item: Item, categoryIds: Collection<Long>): Long {
        val id = insertItem(item)
        if (categoryIds.isNotEmpty()) link(categoryIds.map { ItemCategory(id, it) })
        return id
    }

    // Sessions
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(record: SessionRecord)

    @Query("SELECT * FROM sessions ORDER BY endedAt DESC")
    fun observeSessions(): Flow<List<SessionRecord>>

    @Query("SELECT * FROM sessions WHERE sessionId = :id")
    suspend fun session(id: String): SessionRecord?

    @Query("DELETE FROM sessions WHERE sessionId = :id")
    suspend fun deleteSession(id: String)
}

@Database(
    entities = [Category::class, Item::class, ItemCategory::class, SessionRecord::class],
    version = 1,
    exportSchema = true,
)
abstract class TastyDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao

    companion object {
        fun build(context: Context): TastyDatabase =
            Room.databaseBuilder(context, TastyDatabase::class.java, "tasty.db").build()
    }
}
