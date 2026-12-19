package io.github.redfoxius.mobilememo.security

import java.security.SecureRandom

object PasswordGenerator {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#\$%^&*-_=+?"
    private val groups = listOf(LOWER, UPPER, DIGITS, SYMBOLS)
    private val all = groups.joinToString("")
    private val random = SecureRandom()

    /** A random password that contains at least one character from every group. */
    fun generate(length: Int = 20): String {
        require(length >= groups.size)
        while (true) {
            val candidate = String(CharArray(length) { all[random.nextInt(all.length)] })
            if (groups.all { g -> candidate.any { it in g } }) return candidate
        }
    }
}
