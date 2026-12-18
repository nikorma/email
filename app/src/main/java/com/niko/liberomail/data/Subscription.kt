package com.niko.liberomail.data

import java.io.Serializable

/** Una spesa ricorrente ricostruita dalle ricevute ricevute per email. */
data class Subscription(
    val merchant: String,       // nome leggibile
    val address: String,        // indirizzo del mittente
    val count: Int,             // quante ricevute trovate
    val lastDateMillis: Long,
    val amounts: List<Double>,  // importi trovati
    val currency: String = "€"
) : Serializable {

    val lastAmount: Double? get() = amounts.lastOrNull()

    val averageAmount: Double?
        get() = if (amounts.isEmpty()) null else amounts.average()

    /** Totale speso per quanto risulta dalle ricevute trovate. */
    val total: Double get() = amounts.sum()

    /** Stima della cadenza in base a quante ricevute e in quanto tempo. */
    fun cadence(firstDateMillis: Long): String {
        if (count < 2 || firstDateMillis <= 0) return "occasionale"
        val giorni = (lastDateMillis - firstDateMillis) / 86_400_000.0
        if (giorni <= 0) return "occasionale"
        val intervallo = giorni / (count - 1)
        return when {
            intervallo <= 10 -> "settimanale"
            intervallo <= 45 -> "mensile"
            intervallo <= 120 -> "trimestrale"
            intervallo <= 240 -> "semestrale"
            else -> "annuale"
        }
    }
}

/** Un messaggio sospeso, che tornerà in arrivo alla data scelta. */
data class SnoozedMessage(
    val messageId: String,
    val subject: String,
    val contact: String,
    val wakeAtMillis: Long
) : Serializable

/** Una email inviata che non ha ancora ricevuto risposta. */
data class PendingReply(
    val uid: Long,
    val recipient: String,
    val subject: String,
    val sentMillis: Long
) : Serializable {
    val daysWaiting: Int
        get() = ((System.currentTimeMillis() - sentMillis) / 86_400_000L).toInt()
}

/** Un allegato trovato nella casella. */
data class AttachmentInfo(
    val uid: Long,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Int,
    val subject: String,
    val contact: String,
    val dateMillis: Long,
    /** Posizione della parte MIME dentro al messaggio, es. "1.3". */
    val partPath: String = ""
) : Serializable
