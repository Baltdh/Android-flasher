package com.pocketflasher.android

import java.util.Locale

/**
 * Small, deterministic SHA-256 input validator used by the UI and unit tests.
 */
internal object Sha256Verifier {
    private val sha256Pattern = Regex("[0-9a-f]{64}")
    private val embeddedPattern = Regex("(?<![0-9a-z])[0-9a-f]{64}(?![0-9a-z])")

    /**
     * Lowercases and strips whitespace. When the text is a line from a checksum file
     * ("<hash>  image.img", "SHA256: <hash>"), returns only the hash. Text holding two
     * different hashes is ambiguous and is not reduced to either of them.
     */
    fun normalize(value: String): String {
        val lower = value.lowercase(Locale.ROOT)
        val compact = lower.filterNot { it.isWhitespace() }
        if (sha256Pattern.matches(compact)) return compact
        return embeddedPattern.findAll(lower).map { it.value }.distinct().singleOrNull() ?: compact
    }

    fun isValidExpectedHash(value: String): Boolean =
        sha256Pattern.matches(normalize(value))

    /**
     * Returns true/false for a valid expected hash, or null when its format is invalid.
     */
    fun matches(actualHash: String, expectedHash: String): Boolean? {
        val expected = normalize(expectedHash)
        if (!sha256Pattern.matches(expected)) return null
        val actual = normalize(actualHash)
        if (!sha256Pattern.matches(actual)) return null
        return actual == expected
    }
}
