package com.niko.liberomail.data

import java.io.Serializable

/**
 * Una newsletter rilevata nella casella: mittente che invia messaggi
 * con l'intestazione standard di disiscrizione (List-Unsubscribe).
 */
data class Newsletter(
    val address: String,          // indirizzo del mittente
    val displayName: String,      // nome leggibile
    val count: Int,               // quante email in casella
    val unread: Int,
    val unsubscribeUrl: String?,  // link web di disiscrizione, se presente
    val unsubscribeMailto: String?, // indirizzo a cui scrivere per disiscriversi
    val oneClick: Boolean,        // supporta la disiscrizione con un solo clic (RFC 8058)
    val uids: List<Long>          // messaggi di questo mittente
) : Serializable {

    val canUnsubscribe: Boolean
        get() = unsubscribeUrl != null || unsubscribeMailto != null

    val domain: String
        get() {
            val at = address.lastIndexOf('@')
            return if (at >= 0 && at < address.length - 1)
                address.substring(at + 1).lowercase() else address
        }
}
