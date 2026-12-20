package io.github.redfoxius.mobilememo.sync

import io.github.redfoxius.mobilememo.data.Memo
import io.github.redfoxius.mobilememo.data.Secret
import io.github.redfoxius.mobilememo.data.Todo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTest {

    private val now = 1_800_000_000_000L
    /** Times shortly before [now], so tombstones are not old enough to expire. */
    private fun t(ms: Long) = now - 10_000 + ms

    private fun memo(uid: String, title: String, updated: Long, deletedAt: Long? = null) =
        Memo(uid = uid, title = title, body = "", createdAt = 1, updatedAt = t(updated), deletedAt = deletedAt?.let { t(it) })

    private fun state(vararg memos: Memo, tombstones: Map<String, Long> = emptyMap()) =
        SyncState(memos = memos.associateBy { it.uid }, tombstones = tombstones)

    @Test
    fun newerEditWins() {
        val a = state(memo("1", "old", 100))
        val b = state(memo("1", "new", 200))
        assertEquals("new", SyncMerge.merge(a, b, now).memos.getValue("1").title)
        assertEquals("new", SyncMerge.merge(b, a, now).memos.getValue("1").title)
    }

    @Test
    fun itemsFromBothSidesAreKept() {
        val merged = SyncMerge.merge(state(memo("1", "a", 1)), state(memo("2", "b", 1)), now)
        assertEquals(setOf("1", "2"), merged.memos.keys)
    }

    @Test
    fun deletionBeatsOlderEditButNotNewerOne() {
        val deletedHere = state(tombstones = mapOf("1" to t(150)))
        assertTrue(SyncMerge.merge(deletedHere, state(memo("1", "x", 100)), now).memos.isEmpty())
        assertEquals(mapOf("1" to t(150)), SyncMerge.merge(deletedHere, state(memo("1", "x", 100)), now).tombstones)

        // Edited on the other device after the deletion: the edit survives, the tombstone goes.
        val merged = SyncMerge.merge(deletedHere, state(memo("1", "x", 200)), now)
        assertEquals(setOf("1"), merged.memos.keys)
        assertTrue(merged.tombstones.isEmpty())
    }

    @Test
    fun deletionAtTheSameTimeWins() {
        assertTrue(SyncMerge.merge(state(tombstones = mapOf("1" to t(100))), state(memo("1", "x", 100)), now).memos.isEmpty())
    }

    @Test
    fun trashIsSyncedAsAnEdit() {
        val trashed = SyncMerge.merge(state(memo("1", "x", 100)), state(memo("1", "x", 200, deletedAt = 200)), now)
        assertEquals(t(200), trashed.memos.getValue("1").deletedAt)
    }

    @Test
    fun sameTimeTieIsTheSameOnBothDevices() {
        val a = state(memo("1", "aaa", 100))
        val b = state(memo("1", "bbb", 100))
        assertEquals(SyncMerge.merge(a, b, now), SyncMerge.merge(b, a, now))
    }

    @Test
    fun oldTombstonesExpire() {
        val old = now - (SyncMerge.TOMBSTONE_DAYS + 1) * 24 * 60 * 60 * 1000
        assertTrue(SyncMerge.merge(state(tombstones = mapOf("1" to old)), state(), now).tombstones.isEmpty())
    }

    @Test
    fun mergeIsIdempotent() {
        val a = state(memo("1", "a", 1), memo("2", "b", 5), tombstones = mapOf("3" to t(9)))
        val b = state(memo("2", "b2", 6))
        val once = SyncMerge.merge(a, b, now)
        assertEquals(once, SyncMerge.merge(once, b, now))
        assertEquals(once, SyncMerge.merge(once, once, now))
    }

    @Test
    fun codecRoundTrip() {
        val s = SyncState(
            memos = mapOf("m" to Memo(uid = "m", title = "T", body = "- [ ] x", createdAt = 1, updatedAt = 2,
                pinned = true, tags = listOf("a"), deletedAt = 3)),
            todos = mapOf("t" to Todo(uid = "t", text = "do", done = true, createdAt = 4, updatedAt = 5)),
            secrets = mapOf("s" to Secret(uid = "s", name = "N", username = "U", password = "P", url = "", notes = "",
                createdAt = 6, updatedAt = 7)),
            tombstones = mapOf("gone" to 8L),
        )
        assertEquals(s, SyncCodec.decode(SyncCodec.encode(s)))
    }

    @Test(expected = SyncCodec.InvalidSyncFileException::class)
    fun backupJsonIsNotASyncFile() {
        SyncCodec.decode("""{"memos": [], "todos": [], "secrets": []}""".toByteArray())
    }

    @Test
    fun conflictCopiesAreRecognised() {
        assertTrue(FileSync.isConflictCopy("mobile-memo.sync-conflict-20261220-120102-ABCDEFG.sync"))
        assertTrue(FileSync.isConflictCopy("mobile-memo (conflicted copy 2026-12-20 120102).sync"))
        assertFalse(FileSync.isConflictCopy("mobile-memo.sync"))
        assertFalse(FileSync.isConflictCopy("mobile-memo-auto-2026-12-20.mmbak"))
        assertFalse(FileSync.isConflictCopy("other.sync-conflict-1.sync"))
    }
}
