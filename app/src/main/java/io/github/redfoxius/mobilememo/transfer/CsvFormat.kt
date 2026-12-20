package io.github.redfoxius.mobilememo.transfer

/**
 * CSV exports from Bitwarden and KeePassXC (and anything with similar headers).
 * Columns are found by header name, case-insensitive.
 */
object CsvFormat {
    private val NAME = listOf("name", "title", "account")
    private val USERNAME = listOf("login_username", "username", "user name", "login", "email")
    private val PASSWORD = listOf("login_password", "password")
    private val URL = listOf("login_uri", "url", "website", "uri")
    private val NOTES = listOf("notes", "note", "comments")
    private val TOTP = listOf("login_totp", "totp", "otp")
    private val TYPE = listOf("type")

    fun read(bytes: ByteArray): ImportResult {
        val rows = parse(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
        if (rows.isEmpty()) throw TransferException(TransferProblem.INVALID_FILE)
        val header = rows.first().map { it.trim().lowercase() }
        fun col(names: List<String>) = names.firstNotNullOfOrNull { n -> header.indexOf(n).takeIf { it >= 0 } }

        val name = col(NAME)
        val password = col(PASSWORD)
        if (name == null && password == null) throw TransferException(TransferProblem.INVALID_FILE)
        val username = col(USERNAME)
        val url = col(URL)
        val notes = col(NOTES)
        val totp = col(TOTP)
        val type = col(TYPE)
        val fields = header.indexOf("fields").takeIf { it >= 0 }
        val folder = header.indexOf("folder").takeIf { it >= 0 }
        val favorite = header.indexOf("favorite").takeIf { it >= 0 }

        var skipped = 0
        val result = rows.drop(1)
            .filter { row -> row.any { it.isNotBlank() } }
            .mapNotNull { row ->
                fun at(i: Int?) = i?.let { row.getOrNull(it) }.orEmpty()
                // Bitwarden CSV only exports logins and notes; skip anything else.
                val kind = at(type).lowercase()
                if (kind.isNotEmpty() && kind != "login" && kind != "note") {
                    skipped++
                    return@mapNotNull null
                }
                val extras = buildList {
                    add("TOTP" to at(totp))
                    at(fields).lines().filter { it.isNotBlank() }.forEach { line ->
                        val (k, v) = line.split(":", limit = 2).let { it[0].trim() to it.getOrElse(1) { "" }.trim() }
                        add(k.ifBlank { "Field" } to v)
                    }
                }
                ImportedSecret(
                    name = at(name),
                    username = at(username),
                    password = at(password),
                    url = at(url),
                    notes = Transfer.notesWithExtras(at(notes), extras),
                    tags = listOf(at(folder)).filter { it.isNotBlank() },
                    pinned = at(favorite).trim().let { it == "1" || it.equals("true", ignoreCase = true) },
                )
            }
        return ImportResult(result, skipped)
    }

    /** RFC 4180: commas, quoted fields with "" escapes and line breaks. */
    internal fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                when {
                    c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                    c == '"' -> inQuotes = false
                    else -> field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> { row.add(field.toString()); field.clear() }
                    '\r' -> Unit
                    '\n' -> { row.add(field.toString()); field.clear(); rows.add(row); row = mutableListOf() }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows
    }
}
