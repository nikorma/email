package com.niko.liberomail.data

import android.content.Context

/**
 * Elenco dei mittenti bloccati: la loro posta finisce nel Cestino
 * appena arriva. Si può togliere un indirizzo in qualsiasi momento.
 */
class BlacklistStore(context: Context) {

    private val prefs =
        context.getSharedPreferences("blacklist", Context.MODE_PRIVATE)

    fun addresses(): List<String> =
        (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).sorted()

    fun contains(address: String): Boolean =
        addresses().any { it.equals(address.trim(), true) }

    fun add(address: String) {
        val pulito = address.trim().lowercase()
        if (pulito.isBlank()) return
        val attuali = (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).toMutableSet()
        attuali.add(pulito)
        prefs.edit().putStringSet(KEY, attuali).apply()
    }

    fun addAll(list: Collection<String>) {
        val attuali = (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).toMutableSet()
        list.map { it.trim().lowercase() }.filter { it.isNotBlank() }.forEach { attuali.add(it) }
        prefs.edit().putStringSet(KEY, attuali).apply()
    }

    /** Blocca un dominio intero: salvato come "@dominio". */
    fun addDomain(domain: String) {
        val d = domain.trim().lowercase().removePrefix("@")
        if (d.isBlank() || !d.contains('.')) return
        add("@$d")
    }

    fun removeDomain(domain: String) {
        remove("@" + domain.trim().lowercase().removePrefix("@"))
    }

    fun containsDomain(domain: String): Boolean {
        val d = "@" + domain.trim().lowercase().removePrefix("@")
        return addresses().any { it == d }
    }

    /** Solo le voci che bloccano un dominio intero. */
    fun domains(): List<String> = addresses().filter { it.startsWith("@") }

    /** Vero se l'indirizzo è bloccato, anche solo per via del suo dominio. */
    fun blocks(address: String): Boolean {
        val a = address.trim().lowercase()
        if (a.isBlank()) return false
        return addresses().any { voce -> a.contains(voce) }
    }

    fun remove(address: String) {
        val attuali = (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).toMutableSet()
        attuali.removeAll { it.equals(address.trim(), true) }
        prefs.edit().putStringSet(KEY, attuali).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        private const val KEY = "blocked_addresses"
    }
}
