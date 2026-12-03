package com.ultron.capture.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

enum class EntryStatus { INBOX, ORGANIZED }

enum class AiState { NONE, QUEUED, PROCESSING, DONE, FAILED }

@Entity(
    tableName = "categories",
    indices = [Index("parentId"), Index(value = ["parentId", "name"])],
    foreignKeys = [ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["parentId"], onDelete = ForeignKey.CASCADE)],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val parentId: Long? = null,
    val sortOrder: Int = 0,
    val isSystem: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "entries",
    indices = [Index("categoryId"), Index("subcategoryId"), Index("status"), Index("createdAt"), Index("contentHash"), Index("deletedAt"), Index("aiState")],
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["subcategoryId"], onDelete = ForeignKey.SET_NULL),
    ],
)
data class EntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val titleManual: Boolean = false,
    /** The user's original submission. Never modified or discarded by processing. */
    val originalText: String,
    val summary: String = "",
    val keyPoints: List<String> = emptyList(),
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val primaryType: String = "NOTE",
    val types: List<String> = emptyList(),
    /** Space-joined tags mirrored from entry_tags for full-text search. */
    val tagsText: String = "",
    val status: EntryStatus = EntryStatus.INBOX,
    /** LOCAL, AI or MANUAL: who produced the current organisation. */
    val source: String = "LOCAL",
    val provider: String? = null,
    val model: String? = null,
    val aiState: AiState = AiState.NONE,
    val aiError: String? = null,
    val aiAttempts: Int = 0,
    val importance: Int = 1,
    val projectName: String? = null,
    val favorite: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
    val lastViewedAt: Long? = null,
    val viewCount: Int = 0,
    val citationCount: Int = 0,
    val contentHash: String = "",
    val embedding: ByteArray? = null,
    val embeddingModel: String? = null,
    /** Full JSON of the latest analysis (dates, caveats, entities...). */
    val analysisJson: String? = null,
    /** APP, SHARE, IMPORT, MERGE */
    val captureSource: String = "APP",
    val mergedIntoId: Long? = null,
    val duplicateOfId: Long? = null,
    /** Clean Markdown version of the original (same wording, structured). Empty until organised. */
    @ColumnInfo(defaultValue = "''") val organizedContent: String = "",
    @ColumnInfo(defaultValue = "'[]'") val urls: List<String> = emptyList(),
    /** Non-null while the entry is archived (hidden from the main library, never deleted). */
    val archivedAt: Long? = null,
)

/** Append-only record of what Ultron did, shown on the Activity tab. */
@Entity(tableName = "activity_log", indices = [Index("at")])
data class ActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    /** CAPTURED, ORGANISED, AI_ORGANISED, AI_FAILED, EDITED, MOVED, ARCHIVED, UNARCHIVED, DELETED, RESTORED, DUPLICATED, EXPORTED, MERGED, IMPORTED, BACKUP */
    val kind: String,
    val entryId: Long? = null,
    val title: String = "",
    val detail: String = "",
)

@Fts4(contentEntity = EntryEntity::class)
@Entity(tableName = "entries_fts")
data class EntryFts(val title: String, val originalText: String, val summary: String, val tagsText: String)

@Entity(tableName = "tags", indices = [Index(value = ["name"], unique = true)])
data class TagEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(
    tableName = "entry_tags",
    primaryKeys = ["entryId", "tagId"],
    indices = [Index("tagId")],
    foreignKeys = [
        ForeignKey(entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entryId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tagId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class EntryTagCrossRef(val entryId: Long, val tagId: Long)

@Entity(
    tableName = "tasks",
    indices = [Index("entryId"), Index("done")],
    foreignKeys = [ForeignKey(entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entryId"], onDelete = ForeignKey.CASCADE)],
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryId: Long,
    val text: String,
    /** ISO yyyy-MM-dd */
    val dueDate: String? = null,
    val done: Boolean = false,
    /** True when extracted automatically; manual tasks survive re-analysis. */
    val auto: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
)

@Entity(
    tableName = "links",
    indices = [Index(value = ["fromId", "toId"], unique = true), Index("toId")],
    foreignKeys = [
        ForeignKey(entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["fromId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["toId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class LinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fromId: Long,
    val toId: Long,
    val score: Double,
    /** com.ultron.capture.core.graph.LinkKind name */
    val kind: String,
    val reason: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "chat_messages", indices = [Index("createdAt")])
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** USER or ASSISTANT */
    val role: String,
    val content: String,
    val citedIds: List<Long> = emptyList(),
    val usedAi: Boolean = false,
    val model: String? = null,
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "ai_usage", indices = [Index("createdAt")])
data class AiUsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val provider: String,
    val model: String?,
    /** ANALYZE, EMBED, ASSISTANT, TEST */
    val operation: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val success: Boolean,
    val error: String? = null,
    val durationMs: Long = 0,
    val entryId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Lightweight projections. */
data class EntryTagName(val entryId: Long, val name: String)
data class IdCount(val id: Long, val count: Int)
