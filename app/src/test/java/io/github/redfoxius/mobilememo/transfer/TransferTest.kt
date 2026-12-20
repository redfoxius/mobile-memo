package io.github.redfoxius.mobilememo.transfer

import io.github.redfoxius.mobilememo.data.Secret
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TransferTest {

    private val secrets = listOf(
        Secret(name = "GitHub", username = "redfoxius", password = "p@ss \"quoted\", with comma",
            url = "https://github.com", notes = "line 1\nline 2", createdAt = 1, updatedAt = 1_700_000_000_000),
        Secret(name = "Bank PIN", username = "", password = "1234", url = "", notes = "", createdAt = 2, updatedAt = 2),
    )

    private fun ImportedSecret.key() = listOf(name, username, password, url, notes)
    private fun Secret.key() = listOf(name, username, password, url, notes)

    @Test
    fun hkdfExpand_matchesRfc5869TestCase1() {
        val prk = hex("077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")
        val okm = BitwardenFormat.hkdfExpand(prk, info)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf", okm.toHex())
    }

    @Test
    fun bitwarden_passwordProtectedRoundTrip() {
        val bytes = BitwardenFormat.write(secrets, "correct horse".toCharArray())
        assertEquals(ImportFormat.BITWARDEN_JSON, Transfer.detect(bytes))
        assertTrue(Transfer.needsPassword(bytes))
        val read = Transfer.read(bytes, "correct horse".toCharArray())
        assertEquals(secrets.map { it.key() }, read.secrets.map { it.key() })
    }

    @Test
    fun bitwarden_wrongPassword() {
        val bytes = BitwardenFormat.write(secrets, "correct horse".toCharArray())
        try {
            Transfer.read(bytes, "wrong".toCharArray())
            fail()
        } catch (e: TransferException) {
            assertEquals(TransferProblem.WRONG_PASSWORD, e.problem)
        }
    }

    @Test
    fun bitwarden_unencryptedImport() {
        val json = """
            {"encrypted": false, "folders": [], "items": [
              {"type": 1, "name": "Mail", "notes": null,
               "fields": [{"name": "PIN", "value": "0000", "type": 1}],
               "login": {"uris": [{"match": null, "uri": "https://mail.example"}, {"uri": "https://m.example"}],
                         "username": "me", "password": "pw", "totp": "otpauth://x"}},
              {"type": 2, "name": "Wifi", "notes": "key: abc", "secureNote": {"type": 0}},
              {"type": 3, "name": "Card", "card": {}}
            ]}
        """.trimIndent().toByteArray()
        assertFalse(Transfer.needsPassword(bytes = json))
        val result = Transfer.read(json, null)
        assertEquals(1, result.skippedItems)
        val mail = result.secrets[0]
        assertEquals(listOf("Mail", "me", "pw", "https://mail.example"), listOf(mail.name, mail.username, mail.password, mail.url))
        assertEquals("PIN: 0000\nURL: https://m.example\nTOTP: otpauth://x", mail.notes)
        assertEquals(ImportedSecret(name = "Wifi", notes = "key: abc"), result.secrets[1])
    }

    @Test
    fun bitwarden_accountEncryptedIsRejected() {
        val json = """{"encrypted": true, "encKeyValidation_DO_NOT_EDIT": "2.a|b|c", "items": []}""".toByteArray()
        try {
            Transfer.read(json, null)
            fail()
        } catch (e: TransferException) {
            assertEquals(TransferProblem.BITWARDEN_ACCOUNT_ENCRYPTED, e.problem)
        }
    }

    @Test
    fun keepass_roundTrip() {
        val bytes = KeePassFormat.write(secrets, "kdbx pass".toCharArray())
        assertEquals(ImportFormat.KEEPASS, Transfer.detect(bytes))
        val read = Transfer.read(bytes, "kdbx pass".toCharArray())
        assertEquals(secrets.map { it.key() }.toSet(), read.secrets.map { it.key() }.toSet())
    }

    @Test
    fun keepass_wrongPassword() {
        val bytes = KeePassFormat.write(secrets, "kdbx pass".toCharArray())
        try {
            Transfer.read(bytes, "nope".toCharArray())
            fail()
        } catch (e: TransferException) {
            assertEquals(TransferProblem.WRONG_PASSWORD, e.problem)
        }
    }

    @Test
    fun csv_bitwardenExport() {
        val csv = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\r\n" +
            ",,login,GitHub,\"multi\nline\",\"PIN: 1\",0,https://github.com,me,\"a,\"\"b\",JBSW\r\n" +
            ",,note,Recovery codes,abc def,,0,,,,\r\n"
        val result = Transfer.read(csv.toByteArray(), null)
        assertEquals(2, result.secrets.size)
        val gh = result.secrets[0]
        assertEquals(listOf("GitHub", "me", "a,\"b", "https://github.com"), listOf(gh.name, gh.username, gh.password, gh.url))
        assertEquals("multi\nline\n\nTOTP: JBSW\nPIN: 1", gh.notes)
        assertEquals("Recovery codes", result.secrets[1].name)
    }

    @Test
    fun csv_keePassXcExport() {
        val csv = "\"Group\",\"Title\",\"Username\",\"Password\",\"URL\",\"Notes\",\"TOTP\"\n" +
            "\"Root\",\"Server\",\"admin\",\"s3cret\",\"ssh://host\",\"\",\"\"\n"
        val s = Transfer.read(csv.toByteArray(), null).secrets.single()
        assertEquals(ImportedSecret("Server", "admin", "s3cret", "ssh://host", ""), s)
    }

    @Test
    fun duplicatesAreSkipped() {
        val incoming = listOf(
            ImportedSecret("GitHub", "redfoxius", secrets[0].password),
            ImportedSecret("New", "x", "y"),
            ImportedSecret("New", "x", "y"),
        )
        assertEquals(listOf(ImportedSecret("New", "x", "y")), Transfer.withoutDuplicates(incoming, secrets))
    }

    private val tagged = listOf(
        Secret(name = "Work VPN", username = "me", password = "x", url = "", notes = "", createdAt = 1, updatedAt = 1,
            pinned = true, tags = listOf("work", "network")),
        Secret(name = "Home Wi-Fi", username = "", password = "y", url = "", notes = "", createdAt = 1, updatedAt = 1),
    )

    @Test
    fun bitwarden_keepsFavoriteAndFirstTagAsFolder() {
        val bytes = BitwardenFormat.write(tagged, "pw".toCharArray())
        val read = Transfer.read(bytes, "pw".toCharArray()).secrets
        assertEquals(listOf(true, false), read.map { it.pinned })
        assertEquals(listOf(listOf("work"), emptyList<String>()), read.map { it.tags })
    }

    @Test
    fun keepass_keepsTags() {
        val bytes = KeePassFormat.write(tagged, "pw".toCharArray())
        val read = Transfer.read(bytes, "pw".toCharArray()).secrets.associateBy { it.name }
        assertEquals(listOf("work", "network"), read.getValue("Work VPN").tags)
        assertEquals(emptyList<String>(), read.getValue("Home Wi-Fi").tags)
    }

    @Test
    fun csv_bitwardenFolderAndFavorite() {
        val csv = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\n" +
            "Work,1,login,VPN,,,0,,me,pw,\n"
        val s = Transfer.read(csv.toByteArray(), null).secrets.single()
        assertEquals(listOf("Work"), s.tags)
        assertTrue(s.pinned)
    }

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
