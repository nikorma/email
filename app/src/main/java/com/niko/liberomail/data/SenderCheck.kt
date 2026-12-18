package com.niko.liberomail.data

import java.io.Serializable

/**
 * Esito dei controlli di autenticità del mittente.
 *
 * Ogni email porta nelle intestazioni il risultato delle verifiche fatte dal
 * server (SPF, DKIM, DMARC): dicono se chi ha spedito era davvero autorizzato
 * a usare quel dominio. Quasi nessun programma di posta le mostra.
 */
data class SenderCheck(
    val level: Level = Level.UNKNOWN,
    val reasons: ArrayList<String> = arrayListOf()
) : Serializable {

    enum class Level {
        /** Il dominio del mittente ha superato le verifiche. */
        VERIFIED,
        /** Nessuna informazione: non significa che sia falso. */
        UNKNOWN,
        /** Qualcosa non torna: trattalo con prudenza. */
        SUSPICIOUS
    }

    val title: String
        get() = when (level) {
            Level.VERIFIED -> "Mittente verificato"
            Level.UNKNOWN -> "Mittente non verificabile"
            Level.SUSPICIOUS -> "Attenzione: mittente sospetto"
        }

    val shortText: String
        get() = when (level) {
            Level.VERIFIED -> "Il dominio ha superato i controlli di autenticità."
            Level.UNKNOWN -> "Il server non ha lasciato esiti di verifica."
            Level.SUSPICIOUS -> reasons.firstOrNull() ?: "Controlli di autenticità non superati."
        }
}
