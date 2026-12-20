package io.github.redfoxius.mobilememo.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import java.util.UUID

@Entity(tableName = "memos", indices = [Index(value = ["uid"], unique = true)])
data class Memo(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "''") val tags: List<String> = emptyList(),
    /** Set while the note is in the trash. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    /** Stable id across devices, for sync. */
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

@Entity(tableName = "todos", indices = [Index(value = ["uid"], unique = true)])
data class Todo(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val done: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = createdAt,
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

@Entity(tableName = "secrets", indices = [Index(value = ["uid"], unique = true)])
data class Secret(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "''") val tags: List<String> = emptyList(),
    /** Set while the secret is in the trash. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

/**
 * A photo attached to a note or secret. The image itself is an encrypted file named
 * after [uid] (see AttachmentStore); this row holds what the UI needs.
 */
@Entity(tableName = "attachments", indices = [Index(value = ["owner_uid"])])
data class Attachment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = newUid(),
    /** uid of the note or secret it belongs to. */
    @ColumnInfo(name = "owner_uid") val ownerUid: String,
    val name: String,
    val mime: String,
    val size: Long,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

data class OwnerCount(val ownerUid: String, val count: Int)

/**
 * Marks an item deleted for good, so sync can delete it on other devices too.
 * Written by SQL triggers on every delete from memos, todos and secrets.
 */
@Entity(tableName = "tombstones")
data class Tombstone(
    @PrimaryKey val uid: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long,
)

fun newUid(): String = UUID.randomUUID().toString().replace("-", "")

/** Simple key-value settings, stored inside the encrypted database. */
@Entity(tableName = "settings")
data class Setting(
    @PrimaryKey val key: String,
    val value: String,
)

/** Tags are stored as one text column, one tag per line. */
class Converters {
    @TypeConverter
    fun tagsToText(tags: List<String>): String = tags.joinToString("\n")

    @TypeConverter
    fun textToTags(text: String): List<String> = text.split('\n').filter { it.isNotBlank() }
}

object Tags {
    /** Trims, drops a leading '#', removes blanks and case-insensitive duplicates. */
    fun normalize(tags: List<String>): List<String> = tags
        .map { it.trim().removePrefix("#").trim().replace('\n', ' ') }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }

    /** All tags used by [items], sorted, without duplicates. */
    fun all(items: List<List<String>>): List<String> =
        normalize(items.flatten()).sortedBy { it.lowercase() }
}
