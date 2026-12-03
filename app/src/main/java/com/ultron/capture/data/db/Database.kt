package com.ultron.capture.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class Converters {
    private val json = Json { ignoreUnknownKeys = true }
    private val strings = ListSerializer(String.serializer())
    private val longs = ListSerializer(Long.serializer())

    @TypeConverter fun fromStrings(v: List<String>): String = json.encodeToString(strings, v)
    @TypeConverter fun toStrings(v: String?): List<String> = if (v.isNullOrEmpty()) emptyList() else runCatching { json.decodeFromString(strings, v) }.getOrDefault(emptyList())
    @TypeConverter fun fromLongs(v: List<Long>): String = json.encodeToString(longs, v)
    @TypeConverter fun toLongs(v: String?): List<Long> = if (v.isNullOrEmpty()) emptyList() else runCatching { json.decodeFromString(longs, v) }.getOrDefault(emptyList())
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY parentId IS NOT NULL, sortOrder, name COLLATE NOCASE")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY parentId IS NOT NULL, sortOrder, name COLLATE NOCASE")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun get(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories WHERE parentId IS NULL AND name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findTop(name: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE parentId = :parentId AND name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findChild(parentId: Long, name: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE parentId = :parentId ORDER BY sortOrder, name COLLATE NOCASE")
    suspend fun children(parentId: Long): List<CategoryEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM categories WHERE (parentId IS NULL AND :parentId IS NULL) OR parentId = :parentId")
    suspend fun maxSort(parentId: Long?): Int

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Insert suspend fun insert(c: CategoryEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(c: List<CategoryEntity>)
    @Update suspend fun update(c: CategoryEntity)
    @Query("DELETE FROM categories WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM categories") suspend fun deleteAll()
}

@Dao
interface EntryDao {
    @Query("SELECT * FROM entries WHERE deletedAt IS NULL ORDER BY createdAt DESC")
    fun observeActive(): Flow<List<EntryEntity>>

    @Query("SELECT * FROM entries WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeTrash(): Flow<List<EntryEntity>>

    @Query("SELECT * FROM entries WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<EntryEntity>

    @Query("SELECT * FROM entries WHERE id = :id")
    fun observe(id: Long): Flow<EntryEntity?>

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun get(id: Long): EntryEntity?

    @Query("SELECT * FROM entries WHERE id IN (:ids)")
    suspend fun getMany(ids: List<Long>): List<EntryEntity>

    @Query("SELECT * FROM entries WHERE deletedAt IS NULL")
    suspend fun active(): List<EntryEntity>

    @Query("SELECT * FROM entries")
    suspend fun all(): List<EntryEntity>

    @Query("SELECT * FROM entries WHERE deletedAt IS NULL AND contentHash = :hash AND id != :excludeId LIMIT 1")
    suspend fun findByHash(hash: String, excludeId: Long): EntryEntity?

    @Query("SELECT id FROM entries WHERE deletedAt IS NULL AND aiState IN ('NONE','FAILED') AND source != 'MANUAL'")
    suspend fun idsNeedingAi(): List<Long>

    @Query("SELECT id FROM entries WHERE deletedAt IS NULL AND aiState = 'QUEUED'")
    suspend fun idsQueued(): List<Long>

    @Query(
        """SELECT entries.id FROM entries JOIN entries_fts ON entries.rowid = entries_fts.rowid
           WHERE entries_fts MATCH :query AND entries.deletedAt IS NULL LIMIT :limit""",
    )
    suspend fun ftsSearch(query: String, limit: Int = 200): List<Long>

    @Insert suspend fun insert(e: EntryEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(e: List<EntryEntity>)
    @Update suspend fun update(e: EntryEntity)

    @Query("UPDATE entries SET aiState = :state, aiError = :error, updatedAt = updatedAt WHERE id = :id")
    suspend fun setAiState(id: Long, state: AiState, error: String?)

    @Query("UPDATE entries SET lastViewedAt = :now, viewCount = viewCount + 1 WHERE id = :id")
    suspend fun markViewed(id: Long, now: Long)

    @Query("UPDATE entries SET citationCount = citationCount + 1 WHERE id IN (:ids)")
    suspend fun incrementCitations(ids: List<Long>)

    @Query("UPDATE entries SET categoryId = :to WHERE categoryId = :from")
    suspend fun moveCategory(from: Long, to: Long?)

    @Query("UPDATE entries SET subcategoryId = :to WHERE subcategoryId = :from")
    suspend fun moveSubcategory(from: Long, to: Long?)

    @Query("UPDATE entries SET categoryId = :top, subcategoryId = :sub WHERE subcategoryId = :from")
    suspend fun moveSubcategoryTo(from: Long, top: Long?, sub: Long?)

    @Query("UPDATE entries SET categoryId = :top, subcategoryId = :sub WHERE categoryId = :from")
    suspend fun demoteTop(from: Long, top: Long, sub: Long)

    @Query("DELETE FROM entries WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM entries WHERE deletedAt IS NOT NULL AND deletedAt < :before") suspend fun purgeTrashBefore(before: Long): Int
    @Query("DELETE FROM entries WHERE deletedAt IS NOT NULL") suspend fun emptyTrash(): Int
    @Query("DELETE FROM entries") suspend fun deleteAll()
}

@Dao
interface TagDao {
    @Query("SELECT t.name FROM entry_tags et JOIN tags t ON t.id = et.tagId WHERE et.entryId = :entryId")
    suspend fun tagNamesFor(entryId: Long): List<String>

    @Query("SELECT et.entryId AS entryId, t.name AS name FROM entry_tags et JOIN tags t ON t.id = et.tagId")
    fun observeEntryTags(): Flow<List<EntryTagName>>

    @Query("SELECT et.entryId AS entryId, t.name AS name FROM entry_tags et JOIN tags t ON t.id = et.tagId")
    suspend fun allEntryTags(): List<EntryTagName>

    @Query("SELECT t.name FROM entry_tags et JOIN tags t ON t.id = et.tagId WHERE et.entryId = :entryId ORDER BY t.name")
    suspend fun tagsFor(entryId: Long): List<String>

    @Query("SELECT * FROM tags WHERE name = :name LIMIT 1") suspend fun find(name: String): TagEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(t: TagEntity): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun link(ref: EntryTagCrossRef)
    @Query("DELETE FROM entry_tags WHERE entryId = :entryId") suspend fun clearFor(entryId: Long)
    @Query("DELETE FROM tags WHERE id NOT IN (SELECT tagId FROM entry_tags)") suspend fun deleteOrphans()
    @Query("DELETE FROM tags") suspend fun deleteAll()
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY done, dueDate IS NULL, dueDate, createdAt DESC")
    fun observeAll(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE entryId = :entryId ORDER BY done, createdAt")
    fun observeFor(entryId: Long): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE entryId = :entryId") suspend fun tasksFor(entryId: Long): List<TaskEntity>
    @Query("SELECT * FROM tasks") suspend fun all(): List<TaskEntity>
    @Insert suspend fun insert(t: TaskEntity): Long
    @Insert suspend fun insertAll(t: List<TaskEntity>)
    @Update suspend fun update(t: TaskEntity)
    @Query("DELETE FROM tasks WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM tasks WHERE entryId = :entryId AND auto = 1 AND done = 0") suspend fun clearAutoOpen(entryId: Long)
    @Query("UPDATE tasks SET entryId = :to WHERE entryId = :from") suspend fun reassign(from: Long, to: Long)
    @Query("DELETE FROM tasks") suspend fun deleteAll()
}

@Dao
interface LinkDao {
    @Query("SELECT * FROM links") fun observeAll(): Flow<List<LinkEntity>>
    @Query("SELECT * FROM links WHERE fromId = :id ORDER BY score DESC") fun observeFrom(id: Long): Flow<List<LinkEntity>>
    @Query("SELECT * FROM links") suspend fun all(): List<LinkEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(l: LinkEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(l: List<LinkEntity>)
    @Query("DELETE FROM links WHERE (fromId = :id OR toId = :id) AND kind != 'MANUAL'") suspend fun clearAuto(id: Long)
    @Query("DELETE FROM links WHERE (fromId = :a AND toId = :b) OR (fromId = :b AND toId = :a)") suspend fun deletePair(a: Long, b: Long)
    @Query("DELETE FROM links WHERE fromId = :id OR toId = :id") suspend fun clearAll(id: Long)
    @Query("SELECT toId AS id, COUNT(*) AS count FROM links GROUP BY toId") fun observeInbound(): Flow<List<IdCount>>
    @Query("DELETE FROM links") suspend fun deleteAll()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY createdAt, id") fun observe(): Flow<List<ChatMessageEntity>>
    @Query("SELECT * FROM chat_messages ORDER BY createdAt DESC, id DESC LIMIT :n") suspend fun recent(n: Int): List<ChatMessageEntity>
    @Insert suspend fun insert(m: ChatMessageEntity): Long
    @Query("DELETE FROM chat_messages") suspend fun clear()
}

@Dao
interface UsageDao {
    @Query("SELECT * FROM ai_usage ORDER BY createdAt DESC LIMIT 200") fun observeRecent(): Flow<List<AiUsageEntity>>
    @Query("SELECT * FROM ai_usage ORDER BY createdAt DESC LIMIT :limit") suspend fun recentList(limit: Int): List<AiUsageEntity>
    @Insert suspend fun insert(u: AiUsageEntity): Long
    @Query("DELETE FROM ai_usage WHERE createdAt < :before") suspend fun prune(before: Long)
}

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activity_log ORDER BY at DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 300): Flow<List<ActivityEntity>>
    @Insert suspend fun insert(a: ActivityEntity): Long
    @Insert suspend fun insertAll(a: List<ActivityEntity>)
    @Query("DELETE FROM activity_log WHERE id NOT IN (SELECT id FROM activity_log ORDER BY at DESC, id DESC LIMIT :keep)") suspend fun prune(keep: Int)
    @Query("SELECT COUNT(*) FROM activity_log") suspend fun count(): Int
    @Query("DELETE FROM activity_log") suspend fun clear()
}

@Database(
    entities = [
        CategoryEntity::class, EntryEntity::class, EntryFts::class, TagEntity::class, EntryTagCrossRef::class,
        TaskEntity::class, LinkEntity::class, ChatMessageEntity::class, AiUsageEntity::class, ActivityEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class UltronDatabase : RoomDatabase() {
    abstract fun categories(): CategoryDao
    abstract fun entries(): EntryDao
    abstract fun tags(): TagDao
    abstract fun tasks(): TaskDao
    abstract fun links(): LinkDao
    abstract fun chat(): ChatDao
    abstract fun usage(): UsageDao
    abstract fun activity(): ActivityDao

    companion object {
        const val NAME = "ultron.db"

        /** v1 -> v2: archive flag, organised content, extracted links, activity log, "General Knowledge" rename. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN organizedContent TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE entries ADD COLUMN urls TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE entries ADD COLUMN archivedAt INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS activity_log (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL, entryId INTEGER, title TEXT NOT NULL, detail TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_activity_log_at ON activity_log (at)")
                db.execSQL("UPDATE categories SET name = 'General Knowledge' WHERE name = 'Random Knowledge' AND isSystem = 1 AND parentId IS NULL AND NOT EXISTS (SELECT 1 FROM categories c2 WHERE c2.name = 'General Knowledge' AND c2.parentId IS NULL)")
            }
        }

        fun build(context: Context, inMemory: Boolean = false): UltronDatabase {
            val builder = if (inMemory) Room.inMemoryDatabaseBuilder(context, UltronDatabase::class.java)
            else Room.databaseBuilder(context, UltronDatabase::class.java, NAME)
            return builder.addMigrations(MIGRATION_1_2).build()
        }
    }
}
