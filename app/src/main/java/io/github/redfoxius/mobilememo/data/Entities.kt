package io.github.redfoxius.mobilememo.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

@Entity(tableName = "memos")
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
)

@Entity(tableName = "todos")
data class Todo(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val done: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(tableName = "secrets")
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
)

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
