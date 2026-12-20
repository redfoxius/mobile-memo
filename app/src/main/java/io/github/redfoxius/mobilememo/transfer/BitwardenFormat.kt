package io.github.redfoxius.mobilememo.transfer

import io.github.redfoxius.mobilememo.data.Secret
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Bitwarden JSON exports.
 *
 * Reads unencrypted exports and "password protected" encrypted exports (PBKDF2).
 * Writes only password-protected exports, which Bitwarden imports with that password.
 *
 * Password-protected format: the key is PBKDF2-HMAC-SHA256(password, salt as UTF-8,
 * kdfIterations, 32 bytes), stretched with HKDF-Expand into an AES-256 key ("enc")
 * and an HMAC-SHA256 key ("mac"). Values are Bitwarden "type 2" EncStrings:
 * `2.<iv>|<ciphertext>|<mac>` (Base64), AES-256-CBC with HMAC over iv + ciphertext.
 */
object BitwardenFormat {
    private const val KDF_PBKDF2 = 0
    private const val EXPORT_ITERATIONS = 600_000
    private const val TYPE_LOGIN = 1
    private const val TYPE_SECURE_NOTE = 2

    fun isPasswordProtected(bytes: ByteArray): Boolean = try {
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        root.optBoolean("encrypted") && root.optBoolean("passwordProtected")
    } catch (e: JSONException) {
        false
    }

    fun read(bytes: ByteArray, password: CharArray?): ImportResult {
        val root = try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (e: JSONException) {
            throw TransferException(TransferProblem.INVALID_FILE, e)
        }
        val plain = if (root.optBoolean("encrypted")) {
            if (!root.optBoolean("passwordProtected")) {
                throw TransferException(TransferProblem.BITWARDEN_ACCOUNT_ENCRYPTED)
            }
            JSONObject(decrypt(root, password ?: CharArray(0)))
        } else {
            root
        }
        return parseItems(plain)
    }

    fun write(secrets: List<Secret>, password: CharArray): ByteArray {
        val random = SecureRandom()
        val salt = Base64.getEncoder().encodeToString(ByteArray(16).also(random::nextBytes))
        val keys = deriveKeys(password, salt, EXPORT_ITERATIONS)
        val root = JSONObject()
            .put("encrypted", true)
            .put("passwordProtected", true)
            .put("salt", salt)
            .put("kdfType", KDF_PBKDF2)
            .put("kdfIterations", EXPORT_ITERATIONS)
            .put("kdfMemory", JSONObject.NULL)
            .put("kdfParallelism", JSONObject.NULL)
            .put("encKeyValidation_DO_NOT_EDIT", encrypt(UUID.randomUUID().toString(), keys, random))
            .put("data", encrypt(unencryptedExport(secrets).toString(), keys, random))
        return root.toString(2).toByteArray(Charsets.UTF_8)
    }

    // ---- items ----

    private fun parseItems(root: JSONObject): ImportResult {
        val items = root.optJSONArray("items") ?: throw TransferException(TransferProblem.INVALID_FILE)
        // Bitwarden folders become tags.
        val folders = root.optJSONArray("folders").objects().associate { it.str("id") to it.str("name") }
        var skipped = 0
        val result = mutableListOf<ImportedSecret>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val extras = mutableListOf<Pair<String, String>>()
            item.optJSONArray("fields")?.let { fields ->
                for (j in 0 until fields.length()) {
                    val f = fields.optJSONObject(j) ?: continue
                    extras += f.str("name").ifBlank { "Field" } to f.str("value")
                }
            }
            val tags = listOfNotNull(folders[item.str("folderId")]?.takeIf { it.isNotBlank() })
            val pinned = item.optBoolean("favorite")
            when (item.optInt("type")) {
                TYPE_LOGIN -> {
                    val login = item.optJSONObject("login") ?: JSONObject()
                    val uris = login.optJSONArray("uris").objects().map { it.str("uri") }.filter { it.isNotBlank() }
                    uris.drop(1).forEach { extras += "URL" to it }
                    extras += "TOTP" to login.str("totp")
                    result += ImportedSecret(
                        name = item.str("name"),
                        username = login.str("username"),
                        password = login.str("password"),
                        url = uris.firstOrNull().orEmpty(),
                        notes = Transfer.notesWithExtras(item.str("notes"), extras),
                        tags = tags,
                        pinned = pinned,
                    )
                }
                TYPE_SECURE_NOTE -> result += ImportedSecret(
                    name = item.str("name"),
                    notes = Transfer.notesWithExtras(item.str("notes"), extras),
                    tags = tags,
                    pinned = pinned,
                )
                else -> skipped++ // cards, identities, SSH keys
            }
        }
        return ImportResult(result, skipped)
    }

    private fun unencryptedExport(secrets: List<Secret>): JSONObject {
        // Bitwarden has one folder per item: the first tag becomes the folder.
        val folderIds = secrets.mapNotNull { it.tags.firstOrNull() }.distinct()
            .associateWith { UUID.randomUUID().toString() }
        return JSONObject()
        .put("encrypted", false)
        .put("folders", JSONArray(folderIds.map { (name, id) -> JSONObject().put("id", id).put("name", name) }))
        .put("items", JSONArray(secrets.map { s ->
            JSONObject()
                .put("id", UUID.randomUUID().toString())
                .put("organizationId", JSONObject.NULL)
                .put("folderId", s.tags.firstOrNull()?.let(folderIds::get) ?: JSONObject.NULL)
                .put("type", TYPE_LOGIN)
                .put("reprompt", 0)
                .put("name", s.name.ifBlank { "Untitled" })
                .put("notes", s.notes.ifEmpty { null } ?: JSONObject.NULL)
                .put("favorite", s.pinned)
                .put("login", JSONObject()
                    .put("uris", if (s.url.isBlank()) JSONArray() else JSONArray(listOf(
                        JSONObject().put("match", JSONObject.NULL).put("uri", s.url),
                    )))
                    .put("username", s.username.ifEmpty { null } ?: JSONObject.NULL)
                    .put("password", s.password.ifEmpty { null } ?: JSONObject.NULL)
                    .put("totp", JSONObject.NULL))
                .put("collectionIds", JSONObject.NULL)
        }))
    }

    // ---- crypto ----

    private class Keys(val enc: ByteArray, val mac: ByteArray)

    private fun decrypt(root: JSONObject, password: CharArray): String {
        if (root.optInt("kdfType", KDF_PBKDF2) != KDF_PBKDF2) {
            throw TransferException(TransferProblem.BITWARDEN_ARGON2)
        }
        val salt = root.optString("salt")
        val iterations = root.optInt("kdfIterations")
        val validation = root.optString("encKeyValidation_DO_NOT_EDIT")
        val data = root.optString("data")
        if (salt.isEmpty() || iterations <= 0 || data.isEmpty()) throw TransferException(TransferProblem.INVALID_FILE)
        val keys = deriveKeys(password, salt, iterations)
        if (validation.isNotEmpty()) decryptEncString(validation, keys)
        return decryptEncString(data, keys)
    }

    private fun deriveKeys(password: CharArray, salt: String, iterations: Int): Keys {
        val spec = PBEKeySpec(password, salt.toByteArray(Charsets.UTF_8), iterations, 256)
        val master = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return Keys(hkdfExpand(master, "enc"), hkdfExpand(master, "mac"))
    }

    /** RFC 5869 HKDF-Expand for a 32-byte output (a single block). */
    private fun hkdfExpand(prk: ByteArray, info: String) = hkdfExpand(prk, info.toByteArray(Charsets.UTF_8))

    internal fun hkdfExpand(prk: ByteArray, info: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        mac.update(info)
        mac.update(1.toByte())
        return mac.doFinal()
    }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    private fun encrypt(plain: String, keys: Keys, random: SecureRandom): String {
        val iv = ByteArray(16).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.enc, "AES"), IvParameterSpec(iv))
        }
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val mac = hmac(keys.mac, iv, ct)
        val b64 = Base64.getEncoder()
        return "2.${b64.encodeToString(iv)}|${b64.encodeToString(ct)}|${b64.encodeToString(mac)}"
    }

    private fun decryptEncString(value: String, keys: Keys): String {
        if (!value.startsWith("2.")) throw TransferException(TransferProblem.INVALID_FILE)
        val parts = value.substring(2).split('|')
        if (parts.size != 3) throw TransferException(TransferProblem.INVALID_FILE)
        val (iv, ct, mac) = try {
            parts.map { Base64.getDecoder().decode(it) }
        } catch (e: IllegalArgumentException) {
            throw TransferException(TransferProblem.INVALID_FILE, e)
        }
        // A wrong password gives a wrong MAC key, so this is where it shows up.
        if (!MessageDigest.isEqual(hmac(keys.mac, iv, ct), mac)) {
            throw TransferException(TransferProblem.WRONG_PASSWORD)
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.enc, "AES"), IvParameterSpec(iv))
        }
        return cipher.doFinal(ct).toString(Charsets.UTF_8)
    }

    // ---- JSON helpers ----

    /** org.json returns "null" for JSON nulls in optString; treat them as empty. */
    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
