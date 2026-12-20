package io.github.redfoxius.mobilememo.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoDao {
    @Query("SELECT * FROM memos ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<Memo>>

    @Query(
        """
        SELECT * FROM memos
        WHERE title LIKE '%' || :query || '%' OR body LIKE '%' || :query || '%'
        ORDER BY updated_at DESC
        """
    )
    fun search(query: String): Flow<List<Memo>>

    @Query("SELECT * FROM memos ORDER BY id")
    suspend fun getAll(): List<Memo>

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

    @Insert
    suspend fun insertAll(todos: List<Todo>)

    @Query("DELETE FROM todos WHERE done = 1")
    suspend fun deleteDone()
}

@Dao
interface SecretDao {
    @Query("SELECT * FROM secrets ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<Secret>>

    @Query("SELECT * FROM secrets ORDER BY id")
    suspend fun getAll(): List<Secret>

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
