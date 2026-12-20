package io.github.redfoxius.mobilememo.transfer

import app.keemobile.kotpass.constants.BasicField
import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.decode
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.errors.CryptoError
import app.keemobile.kotpass.errors.FormatError
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.Meta
import app.keemobile.kotpass.models.TimeData
import io.github.redfoxius.mobilememo.data.Secret
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.UUID

/**
 * KeePass `.kdbx` files (KDBX 3.x and 4.x) via the kotpass library.
 * Only password-protected databases are supported (no key files).
 */
object KeePassFormat {
    private const val ROOT_NAME = "Mobile Memo"

    fun read(bytes: ByteArray, password: CharArray): ImportResult {
        val database = try {
            KeePassDatabase.decode(ByteArrayInputStream(bytes), credentials(password))
        } catch (e: CryptoError) {
            // InvalidKey: the header HMAC didn't match, i.e. the password is wrong.
            throw TransferException(TransferProblem.WRONG_PASSWORD, e)
        } catch (e: FormatError) {
            throw TransferException(TransferProblem.INVALID_FILE, e)
        }
        val recycleBin = database.content.meta.recycleBinUuid
        val result = mutableListOf<ImportedSecret>()
        collect(database.content.group, recycleBin, result)
        return ImportResult(result)
    }

    fun write(secrets: List<Secret>, password: CharArray): ByteArray {
        val blank = KeePassDatabase.Ver4x.create(
            rootName = ROOT_NAME,
            meta = Meta(generator = ROOT_NAME, name = ROOT_NAME),
            credentials = credentials(password),
        )
        val entries = secrets.map { s ->
            Entry(
                uuid = UUID.randomUUID(),
                tags = s.tags,
                times = TimeData.create(Instant.ofEpochMilli(s.updatedAt)),
                fields = EntryFields.of(
                    BasicField.Title() to EntryValue.Plain(s.name),
                    BasicField.UserName() to EntryValue.Plain(s.username),
                    BasicField.Password() to EntryValue.Encrypted(EncryptedValue.fromString(s.password)),
                    BasicField.Url() to EntryValue.Plain(s.url),
                    BasicField.Notes() to EntryValue.Plain(s.notes),
                ),
            )
        }
        val database = blank.copy(content = blank.content.copy(group = blank.content.group.copy(entries = entries)))
        return ByteArrayOutputStream().also { database.encode(it) }.toByteArray()
    }

    private fun credentials(password: CharArray) =
        Credentials.from(EncryptedValue.fromString(String(password)))

    private fun collect(group: Group, recycleBin: UUID?, out: MutableList<ImportedSecret>) {
        if (recycleBin != null && group.uuid == recycleBin) return
        group.entries.forEach { out += it.toImported() }
        group.groups.forEach { collect(it, recycleBin, out) }
    }

    private fun Entry.toImported(): ImportedSecret {
        // Custom fields (TOTP seeds, PINs, security answers) go into the notes so nothing is lost.
        val extras = fields
            .filterKeys { it !in BasicField.keys }
            .map { (key, value) -> key to value.content }
        return ImportedSecret(
            name = fields.title?.content.orEmpty(),
            username = fields.userName?.content.orEmpty(),
            password = fields.password?.content.orEmpty(),
            url = fields.url?.content.orEmpty(),
            notes = Transfer.notesWithExtras(fields.notes?.content.orEmpty(), extras),
            tags = tags,
        )
    }
}
