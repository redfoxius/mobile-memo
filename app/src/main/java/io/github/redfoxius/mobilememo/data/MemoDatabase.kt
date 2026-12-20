package io.github.redfoxius.mobilememo.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [Memo::class, Todo::class, Secret::class, Setting::class],
    version = 3,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class MemoDatabase : RoomDatabase() {
    abstract fun memoDao(): MemoDao
    abstract fun todoDao(): TodoDao
    abstract fun secretDao(): SecretDao
    abstract fun settingDao(): SettingDao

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

        /** Opens the SQLCipher-encrypted database with the given raw passphrase. */
        fun open(context: Context, passphrase: ByteArray): MemoDatabase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, MemoDatabase::class.java, NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
        }
    }
}
