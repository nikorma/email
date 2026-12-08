package com.niko.liberomail.data

/** Un account email configurato nell'app. */
data class Account(
    val id: String,
    val email: String,
    val password: String,
    val imapHost: String,
    val imapPort: Int,
    val smtpHost: String,
    val smtpPort: Int,
    val lastUid: Long = 0L
) {
    /** Nome breve mostrato nei pulsanti, es. "mario" di mario@libero.it. */
    val shortName: String
        get() = email.substringBefore('@')

    val initial: String
        get() = (email.firstOrNull { it.isLetterOrDigit() } ?: '?').uppercaseChar().toString()
}
