package io.github.redfoxius.mobilememo.data

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupCodecTest {

    private val data = BackupData(
        memos = listOf(
            Memo(title = "T", body = "B", createdAt = 1, updatedAt = 2),
            Memo(title = "P", body = "", createdAt = 1, updatedAt = 2, pinned = true, tags = listOf("a", "b c")),
        ),
        todos = listOf(Todo(text = "Do", done = true, createdAt = 3)),
        secrets = listOf(Secret(name = "N", username = "U", password = "P", url = "", notes = "", createdAt = 4, updatedAt = 5)),
    )

    @Test
    fun passwordRoundTrip() {
        val bytes = BackupCodec.encode(data, "backup-pass".toCharArray())
        assertEquals(data, BackupCodec.decode(bytes, "backup-pass".toCharArray()))
    }

    /** Automatic backups use a stored key; the file must still open with the password. */
    @Test
    fun derivedKeyFileOpensWithPassword() {
        val key = BackupCodec.deriveKey("backup-pass".toCharArray())
        val bytes = BackupCodec.encrypt(BackupCodec.serialize(data), key)
        assertEquals(data, BackupCodec.decode(bytes, "backup-pass".toCharArray()))
    }

    @Test(expected = WrongBackupPasswordException::class)
    fun wrongPassword() {
        val bytes = BackupCodec.encode(data, "backup-pass".toCharArray())
        BackupCodec.decode(bytes, "other".toCharArray())
    }

    /** Backups made before tags existed still open. */
    @Test
    fun readsBackupWithoutTags() {
        val legacy = BackupData(listOf(Memo(title = "T", body = "B", createdAt = 1, updatedAt = 2)), emptyList(), emptyList())
        val bytes = BackupCodec.encode(legacy, "pw-12345".toCharArray())
        assertEquals(legacy, BackupCodec.decode(bytes, "pw-12345".toCharArray()))
    }

    @Test
    fun tagsAreNormalized() {
        assertEquals(listOf("Work", "home"), Tags.normalize(listOf(" #Work ", "work", "", "home")))
        assertEquals(listOf("a", "b"), Converters().textToTags(Converters().tagsToText(listOf("a", "b"))))
        assertEquals(emptyList<String>(), Converters().textToTags(""))
    }

    @Test
    fun serializeIsStable() {
        assertEquals(
            BackupCodec.serialize(data).toString(Charsets.UTF_8),
            BackupCodec.serialize(data.copy()).toString(Charsets.UTF_8),
        )
    }
}
