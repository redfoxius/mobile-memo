package io.github.redfoxius.mobilememo.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [Memo::class, Todo::class, Secret::class],
    version = 1,
    exportSchema = true,
)
abstract class MemoDatabase : RoomDatabase() {
    abstract fun memoDao(): MemoDao
    abstract fun todoDao(): TodoDao
    abstract fun secretDao(): SecretDao

    companion object {
        const val NAME = "mobile-memo.db"

        /** Opens the SQLCipher-encrypted database with the given raw passphrase. */
        fun open(context: Context, passphrase: ByteArray): MemoDatabase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, MemoDatabase::class.java, NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
                .build()
        }
    }
}
