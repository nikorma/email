package com.niko.liberomail.data

import android.content.Context

/**
 * Filtro dei mittenti sospetti. Serve per i casi in cui bloccare il
 * dominio non si può, perché è un dominio di posta gratuita tipo
 * outlook.com dove scrivono anche persone vere: invece del dominio si
 * guarda com'è fatto l'indirizzo.
 *
 * Non tocca mai i contatti della rubrica né i mittenti segnati come
 * fidati, e ogni mittente intercettato resta nell'elenco, così si può
 * rimediare a un errore.
 */
class SuspectFilter(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Cestina chi richiama un marchio noto da un dominio estraneo. */
    var blockBrandFakes: Boolean
        get() = prefs.getBoolean(KEY_BRAND, false)
        set(v) = prefs.edit().putBoolean(KEY_BRAND, v).apply()

    /** Cestina chi ha la parte prima della chiocciola generata a macchina. */
    var blockGeneratedNames: Boolean
        get() = prefs.getBoolean(KEY_GENERATED, false)
        set(v) = prefs.edit().putBoolean(KEY_GENERATED, v).apply()

    val anyEnabled: Boolean get() = blockBrandFakes || blockGeneratedNames

    // ---------- Mittenti fidati ----------

    fun trusted(): List<String> =
        (prefs.getStringSet(KEY_TRUSTED, emptySet()) ?: emptySet()).sorted()

    fun trust(address: String) {
        val a = address.trim().lowercase()
        if (a.isBlank()) return
        val set = (prefs.getStringSet(KEY_TRUSTED, emptySet()) ?: emptySet()).toMutableSet()
        set.add(a)
        prefs.edit().putStringSet(KEY_TRUSTED, set).apply()
        forget(a)
    }

    fun untrust(address: String) {
        val set = (prefs.getStringSet(KEY_TRUSTED, emptySet()) ?: emptySet()).toMutableSet()
        set.removeAll { it.equals(address.trim(), true) }
        prefs.edit().putStringSet(KEY_TRUSTED, set).apply()
    }

    fun isTrusted(address: String): Boolean =
        trusted().any { it.equals(address.trim(), true) }

    // ---------- Elenco degli intercettati ----------

    /** Indirizzi finiti nel Cestino per via del filtro, dal più recente. */
    fun caught(): List<String> =
        (prefs.getString(KEY_CAUGHT, "") ?: "")
            .split('\n')
            .filter { it.isNotBlank() }

    private fun remember(address: String) {
        val a = address.trim().lowercase()
        if (a.isBlank()) return
        val attuali = caught().toMutableList()
        attuali.removeAll { it.substringBefore('|').equals(a, true) }
        attuali.add(0, "$a|${System.currentTimeMillis()}")
        while (attuali.size > 60) attuali.removeAt(attuali.size - 1)
        prefs.edit().putString(KEY_CAUGHT, attuali.joinToString("\n")).apply()
    }

    fun forget(address: String) {
        val a = address.trim().lowercase()
        val attuali = caught().filterNot { it.substringBefore('|').equals(a, true) }
        prefs.edit().putString(KEY_CAUGHT, attuali.joinToString("\n")).apply()
    }

    fun clearCaught() {
        prefs.edit().remove(KEY_CAUGHT).apply()
    }

    // ---------- Decisione ----------

    /**
     * Vero se il messaggio va cestinato. [display] è il nome mostrato,
     * [address] l'indirizzo vero.
     */
    fun shouldTrash(display: String, address: String): Boolean {
        if (!anyEnabled) return false
        val a = address.trim().lowercase()
        if (a.isBlank() || !a.contains('@')) return false
        if (fidatiCache.contains(a)) return false
        if (rubricaCache.contains(a)) return false

        val esito = BrandCheck.check(a, address.trim())

        if (blockBrandFakes && esito.marchioImitato != null) {
            remember(a)
            return true
        }
        if (blockGeneratedNames && esito.nomeGenerato) {
            // Un nome mostrato che somiglia a una persona vera non basta a
            // salvarlo: contano l'indirizzo e la rubrica, già controllati.
            remember(a)
            return true
        }
        return false
    }

    /**
     * Letti una volta sola: shouldTrash gira su ogni messaggio della
     * cartella, rileggere la rubrica ogni volta rallenterebbe il caricamento.
     */
    private val fidatiCache: Set<String> by lazy {
        trusted().map { it.lowercase() }.toSet()
    }

    private val rubricaCache: Set<String> by lazy {
        try {
            ContactStore(context).getContacts()
                .map { it.email.trim().lowercase() }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    /** Descrizione pronta per la schermata. */
    fun describe(): String = when {
        blockBrandFakes && blockGeneratedNames ->
            "Attivo su marchi imitati e indirizzi generati a macchina"
        blockBrandFakes -> "Attivo sui marchi imitati"
        blockGeneratedNames -> "Attivo sugli indirizzi generati a macchina"
        else -> "Spento"
    }

    companion object {
        private const val PREFS = "suspect_filter"
        private const val KEY_BRAND = "block_brand"
        private const val KEY_GENERATED = "block_generated"
        private const val KEY_TRUSTED = "trusted"
        private const val KEY_CAUGHT = "caught"
    }
}
