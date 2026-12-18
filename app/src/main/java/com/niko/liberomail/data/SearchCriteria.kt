package com.niko.liberomail.data

import java.io.Serializable

/**
 * Criteri di ricerca. Quelli compilati valgono tutti insieme.
 * La ricerca avviene sul server, quindi copre tutta la cartella e non
 * solo i messaggi già scaricati.
 */
data class SearchCriteria(
    val text: String = "",        // cercato in oggetto, mittente e testo
    val from: String = "",
    val subject: String = "",
    val unreadOnly: Boolean = false,
    val withAttachments: Boolean = false,
    val minSizeMb: Int = 0,
    val lastDays: Int = 0         // 0 = senza limite di data
) : Serializable {

    val isEmpty: Boolean
        get() = text.isBlank() && from.isBlank() && subject.isBlank() &&
            !unreadOnly && !withAttachments && minSizeMb <= 0 && lastDays <= 0

    fun describe(): String {
        val parti = buildList {
            if (text.isNotBlank()) add("\"$text\"")
            if (from.isNotBlank()) add("da $from")
            if (subject.isNotBlank()) add("oggetto $subject")
            if (unreadOnly) add("non lette")
            if (withAttachments) add("con allegati")
            if (minSizeMb > 0) add("oltre $minSizeMb MB")
            if (lastDays > 0) add("ultimi $lastDays giorni")
        }
        return if (parti.isEmpty()) "tutti i messaggi" else parti.joinToString(" · ")
    }
}
