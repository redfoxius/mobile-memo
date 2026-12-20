package io.github.redfoxius.mobilememo.data

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [Memo::class, Todo::class, Secret::class, Setting::class, Tombstone::class, Attachment::class],
    version = 5,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class MemoDatabase : RoomDatabase() {
    abstract fun memoDao(): MemoDao
    abstract fun todoDao(): TodoDao
    abstract fun secretDao(): SecretDao
    abstract fun settingDao(): SettingDao
    abstract fun tombstoneDao(): TombstoneDao
    abstract fun attachmentDao(): AttachmentDao

    /** SQLCipher keeps the passphrase it was given for reconnecting; wiped by [closeAndWipe]. */
    private var passphrase: ByteArray? = null

    /** Closes the database and overwrites the passphrase held for it. */
    fun closeAndWipe() {
        close()
        passphrase?.fill(0)
        passphrase = null
    }

    companion object {
        const val NAME = "mobile-memo.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `settings` " +
                        "(`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))"
                )
            }
        }

        /** Tags, pinning and trash for notes and secrets. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("memos", "secrets")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `pinned` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `tags` TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `deleted_at` INTEGER")
                }
            }
        }

        private val SYNCED_TABLES = listOf("memos", "todos", "secrets")

        /**
         * Every delete leaves a tombstone with the time in milliseconds, so sync can tell
         * a deletion from an item the other device simply hasn't seen yet.
         */
        private fun createTombstoneTriggers(db: SupportSQLiteDatabase) {
            for (table in SYNCED_TABLES) {
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `tombstone_$table` AFTER DELETE ON `$table` BEGIN " +
                        "INSERT OR REPLACE INTO `tombstones` (`uid`, `deleted_at`) VALUES " +
                        "(OLD.`uid`, CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)); END"
                )
            }
        }

        /** Stable ids, todo update times and tombstones, for file sync. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in SYNCED_TABLES) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `uid` TEXT NOT NULL DEFAULT ''")
                    db.execSQL("UPDATE `$table` SET `uid` = lower(hex(randomblob(16)))")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_${table}_uid` ON `$table` (`uid`)")
                }
                db.execSQL("ALTER TABLE `todos` ADD COLUMN `updated_at` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `todos` SET `updated_at` = `created_at`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tombstones` " +
                        "(`uid` TEXT NOT NULL, `deleted_at` INTEGER NOT NULL, PRIMARY KEY(`uid`))"
                )
                createTombstoneTriggers(db)
            }
        }

        /** Photo attachments. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`uid` TEXT NOT NULL, `owner_uid` TEXT NOT NULL, `name` TEXT NOT NULL, `mime` TEXT NOT NULL, " +
                        "`size` INTEGER NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, " +
                        "`created_at` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_owner_uid` ON `attachments` (`owner_uid`)")
            }
        }

        private val CALLBACK = object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = createTombstoneTriggers(db)
        }

        /** Opens the SQLCipher-encrypted database with the given raw passphrase. */
        /** SQLCipher overwrites its own memory buffers when they are freed. */
        private val MEMORY_SECURITY = object : SQLiteDatabaseHook {
            override fun preKey(connection: SQLiteConnection) {
                // Hardening only: if this SQLCipher build rejects it, open the database anyway.
                runCatching { connection.execute("PRAGMA cipher_memory_security = ON", null, null) }
                    .onFailure { Log.w("MemoDatabase", "cipher_memory_security not applied", it) }
            }

            override fun postKey(connection: SQLiteConnection) = Unit
        }

        fun open(context: Context, passphrase: ByteArray): MemoDatabase {
            System.loadLibrary("sqlcipher")
            val key = passphrase.copyOf()
            return Room.databaseBuilder(context, MemoDatabase::class.java, NAME)
                .openHelperFactory(SupportOpenHelperFactory(key, MEMORY_SECURITY, false))
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .addCallback(CALLBACK)
                .build()
                .also { it.passphrase = key }
        }
    }
}
