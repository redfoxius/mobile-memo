package io.github.redfoxius.mobilememo.sync

import io.github.redfoxius.mobilememo.data.Memo
import io.github.redfoxius.mobilememo.data.Secret
import io.github.redfoxius.mobilememo.data.Tags
import io.github.redfoxius.mobilememo.data.Todo
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Everything that is synced, keyed by uid. Local row ids are not part of it, so the
 * same item has different ids on different devices.
 */
data class SyncState(
    val memos: Map<String, Memo> = emptyMap(),
    val todos: Map<String, Todo> = emptyMap(),
    val secrets: Map<String, Secret> = emptyMap(),
    /** uid → time the item was deleted for good. */
    val tombstones: Map<String, Long> = emptyMap(),
) {
    /** The same state with local row ids cleared, for comparing states from different devices. */
    fun withoutIds() = copy(
        memos = memos.mapValues { it.value.copy(id = 0) },
        todos = todos.mapValues { it.value.copy(id = 0) },
        secrets = secrets.mapValues { it.value.copy(id = 0) },
    )

    companion object {
        fun of(memos: List<Memo>, todos: List<Todo>, secrets: List<Secret>, tombstones: Map<String, Long>) = SyncState(
            memos.associateBy { it.uid }, todos.associateBy { it.uid }, secrets.associateBy { it.uid }, tombstones,
        )
    }
}

object SyncMerge {
    /** Tombstones older than this are dropped; a device offline for longer may bring items back. */
    const val TOMBSTONE_DAYS = 180L

    /**
     * Last writer wins, per item. A deletion wins over an edit made at the same time
     * or earlier. The result is the same whichever side is [a] and which is [b].
     */
    fun merge(a: SyncState, b: SyncState, now: Long = System.currentTimeMillis()): SyncState {
        val tombstones = (a.tombstones.keys + b.tombstones.keys).associateWith { uid ->
            maxOf(a.tombstones[uid] ?: Long.MIN_VALUE, b.tombstones[uid] ?: Long.MIN_VALUE)
        }
        fun <T : Any> pick(x: Map<String, T>, y: Map<String, T>, updated: (T) -> Long): Map<String, T> =
            (x.keys + y.keys).mapNotNull { uid ->
                val winner = newer(x[uid], y[uid], updated) ?: return@mapNotNull null
                val deletedAt = tombstones[uid]
                if (deletedAt != null && deletedAt >= updated(winner)) null else uid to winner
            }.toMap()

        val memos = pick(a.memos, b.memos) { it.updatedAt }
        val todos = pick(a.todos, b.todos) { it.updatedAt }
        val secrets = pick(a.secrets, b.secrets) { it.updatedAt }
        val alive = memos.keys + todos.keys + secrets.keys
        val cutoff = now - TOMBSTONE_DAYS * 24 * 60 * 60 * 1000
        return SyncState(
            memos, todos, secrets,
            tombstones.filter { (uid, at) -> uid !in alive && at >= cutoff },
        )
    }

    private fun <T : Any> newer(x: T?, y: T?, updated: (T) -> Long): T? = when {
        x == null -> y
        y == null -> x
        updated(x) != updated(y) -> if (updated(x) > updated(y)) x else y
        // Same time on both devices: any fixed rule works, as long as both pick the same.
        else -> if (x.toString() >= y.toString()) x else y
    }
}

/** JSON inside the encrypted sync file. */
object SyncCodec {
    private const val FORMAT = "mobile-memo-sync"
    private const val VERSION = 1

    fun encode(state: SyncState): ByteArray = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put("memos", JSONArray(state.memos.values.sortedBy { it.uid }.map { m ->
            JSONObject().put("uid", m.uid).put("title", m.title).put("body", m.body)
                .put("createdAt", m.createdAt).put("updatedAt", m.updatedAt)
                .put("pinned", m.pinned).put("tags", JSONArray(m.tags))
                .put("deletedAt", m.deletedAt ?: JSONObject.NULL)
        }))
        .put("todos", JSONArray(state.todos.values.sortedBy { it.uid }.map { t ->
            JSONObject().put("uid", t.uid).put("text", t.text).put("done", t.done)
                .put("createdAt", t.createdAt).put("updatedAt", t.updatedAt)
        }))
        .put("secrets", JSONArray(state.secrets.values.sortedBy { it.uid }.map { s ->
            JSONObject().put("uid", s.uid).put("name", s.name).put("username", s.username)
                .put("password", s.password).put("url", s.url).put("notes", s.notes)
                .put("createdAt", s.createdAt).put("updatedAt", s.updatedAt)
                .put("pinned", s.pinned).put("tags", JSONArray(s.tags))
                .put("deletedAt", s.deletedAt ?: JSONObject.NULL)
        }))
        .put("tombstones", JSONArray(state.tombstones.entries.sortedBy { it.key }.map { (uid, at) ->
            JSONObject().put("uid", uid).put("deletedAt", at)
        }))
        .toString()
        .toByteArray(Charsets.UTF_8)

    class InvalidSyncFileException(message: String) : Exception(message)

    fun decode(bytes: ByteArray): SyncState {
        val o = try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (e: JSONException) {
            throw InvalidSyncFileException("Not JSON")
        }
        if (o.optString("format") != FORMAT) throw InvalidSyncFileException("Not a sync file")
        if (o.optInt("version") > VERSION) throw InvalidSyncFileException("Made by a newer version of the app")
        return try {
            SyncState(
                memos = o.objects("memos").map { m ->
                    Memo(
                        uid = m.getString("uid"), title = m.getString("title"), body = m.getString("body"),
                        createdAt = m.getLong("createdAt"), updatedAt = m.getLong("updatedAt"),
                        pinned = m.optBoolean("pinned"), tags = m.tags(), deletedAt = m.longOrNull("deletedAt"),
                    )
                }.associateBy { it.uid },
                todos = o.objects("todos").map { t ->
                    Todo(
                        uid = t.getString("uid"), text = t.getString("text"), done = t.getBoolean("done"),
                        createdAt = t.getLong("createdAt"), updatedAt = t.getLong("updatedAt"),
                    )
                }.associateBy { it.uid },
                secrets = o.objects("secrets").map { s ->
                    Secret(
                        uid = s.getString("uid"), name = s.getString("name"), username = s.getString("username"),
                        password = s.getString("password"), url = s.getString("url"), notes = s.getString("notes"),
                        createdAt = s.getLong("createdAt"), updatedAt = s.getLong("updatedAt"),
                        pinned = s.optBoolean("pinned"), tags = s.tags(), deletedAt = s.longOrNull("deletedAt"),
                    )
                }.associateBy { it.uid },
                tombstones = o.objects("tombstones").associate { it.getString("uid") to it.getLong("deletedAt") },
            )
        } catch (e: JSONException) {
            throw InvalidSyncFileException("Corrupted content")
        }
    }

    private fun JSONObject.objects(key: String): List<JSONObject> =
        optJSONArray(key)?.let { a -> List(a.length()) { a.getJSONObject(it) } } ?: emptyList()

    private fun JSONObject.tags(): List<String> =
        optJSONArray("tags")?.let { a -> Tags.normalize(List(a.length()) { a.optString(it) }) } ?: emptyList()

    private fun JSONObject.longOrNull(key: String): Long? = if (isNull(key)) null else optLong(key)
}
