package io.github.redfoxius.mobilememo.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoDao {
    @Query("SELECT * FROM memos WHERE deleted_at IS NULL ORDER BY pinned DESC, updated_at DESC")
    fun observeAll(): Flow<List<Memo>>

    @Query("SELECT * FROM memos WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC")
    fun observeTrash(): Flow<List<Memo>>

    @Query("DELETE FROM memos WHERE deleted_at IS NOT NULL AND deleted_at < :before")
    suspend fun purgeTrash(before: Long)

    @Query(
        """
        SELECT * FROM memos
        WHERE deleted_at IS NULL
          AND (title LIKE '%' || :query || '%' OR body LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%')
        ORDER BY pinned DESC, updated_at DESC
        """
    )
    fun search(query: String): Flow<List<Memo>>

    @Query("SELECT * FROM memos ORDER BY id")
    suspend fun getAll(): List<Memo>

    @Query("SELECT * FROM memos WHERE uid = :uid")
    suspend fun getByUid(uid: String): Memo?

    @Query("DELETE FROM memos WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)

    @Insert
    suspend fun insertAll(memos: List<Memo>)

    @Query("SELECT * FROM memos WHERE id = :id")
    suspend fun getById(id: Long): Memo?

    @Insert
    suspend fun insert(memo: Memo): Long

    @Update
    suspend fun update(memo: Memo)

    @Delete
    suspend fun delete(memo: Memo)
}

@Dao
interface TodoDao {
    // Open tasks first (newest on top), then completed ones.
    @Query("SELECT * FROM todos ORDER BY done ASC, created_at DESC")
    fun observeAll(): Flow<List<Todo>>

    @Insert
    suspend fun insert(todo: Todo): Long

    @Update
    suspend fun update(todo: Todo)

    @Delete
    suspend fun delete(todo: Todo)

    @Query("SELECT * FROM todos ORDER BY id")
    suspend fun getAll(): List<Todo>

    @Query("SELECT * FROM todos WHERE uid = :uid")
    suspend fun getByUid(uid: String): Todo?

    @Query("DELETE FROM todos WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)

    @Insert
    suspend fun insertAll(todos: List<Todo>)

    @Query("DELETE FROM todos WHERE done = 1")
    suspend fun deleteDone()
}

@Dao
interface SecretDao {
    @Query("SELECT * FROM secrets WHERE deleted_at IS NULL ORDER BY pinned DESC, name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<Secret>>

    @Query("SELECT * FROM secrets WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC")
    fun observeTrash(): Flow<List<Secret>>

    @Query("DELETE FROM secrets WHERE deleted_at IS NOT NULL AND deleted_at < :before")
    suspend fun purgeTrash(before: Long)

    @Query("SELECT * FROM secrets ORDER BY id")
    suspend fun getAll(): List<Secret>

    @Query("SELECT * FROM secrets WHERE uid = :uid")
    suspend fun getByUid(uid: String): Secret?

    @Query("DELETE FROM secrets WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)

    @Insert
    suspend fun insertAll(secrets: List<Secret>)

    @Insert
    suspend fun insert(secret: Secret): Long

    @Update
    suspend fun update(secret: Secret)

    @Delete
    suspend fun delete(secret: Secret)
}

@Dao
interface SettingDao {
    @Query("SELECT * FROM settings")
    fun observeAll(): Flow<List<Setting>>

    @Query("SELECT * FROM settings")
    suspend fun getAll(): List<Setting>

    @Upsert
    suspend fun put(setting: Setting)

    @Query("DELETE FROM settings WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface TombstoneDao {
    @Query("SELECT * FROM tombstones")
    suspend fun getAll(): List<Tombstone>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(tombstones: List<Tombstone>)

    @Query("DELETE FROM tombstones")
    suspend fun deleteAll()
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE owner_uid = :ownerUid ORDER BY created_at")
    fun observeFor(ownerUid: String): Flow<List<Attachment>>

    @Query("SELECT owner_uid AS ownerUid, COUNT(*) AS count FROM attachments GROUP BY owner_uid")
    fun observeCounts(): Flow<List<OwnerCount>>

    @Query("SELECT * FROM attachments ORDER BY created_at")
    suspend fun getAll(): List<Attachment>

    @Insert
    suspend fun insert(attachment: Attachment): Long

    @Delete
    suspend fun delete(attachment: Attachment)

    /** Attachments, added before [before], whose note or secret no longer exists. */
    @Query(
        """
        SELECT * FROM attachments
        WHERE created_at < :before
          AND owner_uid NOT IN (SELECT uid FROM memos) AND owner_uid NOT IN (SELECT uid FROM secrets)
        """
    )
    suspend fun orphans(before: Long): List<Attachment>
}
