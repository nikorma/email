package com.niko.liberomail.data

import android.content.Context

/**
 * Ricorda cosa fare con ogni mailing list: quando arriva posta da un
 * mittente mai visto prima, resta "da decidere" finché non scegli.
 */
class NewsletterPolicyStore(context: Context) {

    private val prefs =
        context.getSharedPreferences("newsletter_policy", Context.MODE_PRIVATE)

    enum class Policy(val label: String) {
        UNDECIDED("Da decidere"),
        KEEP("Tieni in arrivo"),
        TRASH("Cestina sempre"),
        UNSUBSCRIBED("Disiscritto")
    }

    fun policyFor(address: String): Policy {
        val raw = prefs.getString(key(address), null) ?: return Policy.UNDECIDED
        return runCatching { Policy.valueOf(raw) }.getOrDefault(Policy.UNDECIDED)
    }

    fun setPolicy(address: String, policy: Policy) {
        prefs.edit().putString(key(address), policy.name).apply()
    }

    fun isDecided(address: String): Boolean = policyFor(address) != Policy.UNDECIDED

    /** Mittenti già segnalati come "nuova mailing list", per non riavvisare. */
    fun isAnnounced(address: String): Boolean =
        prefs.getBoolean("seen_" + key(address), false)

    fun markAnnounced(address: String) {
        prefs.edit().putBoolean("seen_" + key(address), true).apply()
    }

    /** Indirizzi da cestinare sempre, usati come filtro rapido. */
    fun trashedAddresses(): Set<String> =
        prefs.all.entries
            .filter { it.key.startsWith("p_") && it.value == Policy.TRASH.name }
            .map { it.key.removePrefix("p_") }
            .toSet()

    private fun key(address: String) = "p_" + address.trim().lowercase()
}
