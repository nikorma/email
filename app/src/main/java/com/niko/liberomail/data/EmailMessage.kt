package com.niko.liberomail.data

import java.io.Serializable

/** Rappresenta un'email mostrata nella lista o aperta in dettaglio. */
data class EmailMessage(
    val uid: Long,
    val contact: String,      // mittente (in arrivo) o destinatario (inviata)
    val address: String = "", // indirizzo grezzo, es. "info@example.com"
    val subject: String,
    val dateMillis: Long,
    val seen: Boolean,
    val outgoing: Boolean = false,
    val body: String = "",
    val isHtml: Boolean = false,
    val sizeBytes: Int = -1,
    val toRecipients: String = "",
    val ccRecipients: String = "",
    val replyTo: String = "",
    val unsubscribeUrl: String? = null,
    val unsubscribeMailto: String? = null,
    val oneClickUnsub: Boolean = false,
    /** true se il messaggio porta con sé dei file allegati. */
    val hasAttachments: Boolean = false,
    val senderCheck: SenderCheck = SenderCheck()
) : Serializable {

    /** true se il messaggio dichiara un modo per disiscriversi. */
    val isMailingList: Boolean
        get() = unsubscribeUrl != null || unsubscribeMailto != null


    /** Dominio del mittente/destinatario, es. "example.com". */
    val domain: String
        get() {
            val at = address.lastIndexOf('@')
            return if (at >= 0 && at < address.length - 1) {
                address.substring(at + 1).lowercase().trim()
            } else "(sconosciuto)"
        }
}

/** Riepilogo dei messaggi raggruppati per dominio. */
data class DomainStat(
    val domain: String,
    val total: Int,
    val unread: Int
) : Serializable
