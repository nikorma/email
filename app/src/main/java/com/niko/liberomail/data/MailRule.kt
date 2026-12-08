package com.niko.liberomail.data

/**
 * Regola applicata alla posta in arrivo.
 *
 * Le condizioni compilate devono valere tutte insieme: per esempio
 * mittente "fatture@" + testo "scadenza" significa "dal mittente X
 * e che contiene la parola Y". Il confronto è "contiene", senza
 * distinzione tra maiuscole e minuscole.
 */
data class MailRule(
    val id: String,
    val sender: String = "",
    val subject: String = "",
    val body: String = "",
    val action: Action = Action.TRASH,
    val forwardTo: String = ""
) {
    enum class Action(val label: String) {
        TRASH("Sposta nel Cestino"),
        FORWARD("Inoltra a un altro indirizzo"),
        MARK_READ("Segna come letta")
    }

    /** true se la regola guarda anche dentro al testo del messaggio. */
    val needsBody: Boolean get() = body.isNotBlank()

    val hasConditions: Boolean
        get() = sender.isNotBlank() || subject.isNotBlank() || body.isNotBlank()

    /**
     * [bodyText] può essere null quando il corpo non è stato scaricato:
     * in quel caso una regola che richiede il testo non corrisponde.
     */
    fun matches(
        fromDisplay: String,
        fromAddress: String,
        subjectText: String,
        bodyText: String? = null
    ): Boolean {
        if (!hasConditions) return false

        if (sender.isNotBlank()) {
            val v = sender.trim().lowercase()
            val ok = fromDisplay.lowercase().contains(v) || fromAddress.lowercase().contains(v)
            if (!ok) return false
        }
        if (subject.isNotBlank()) {
            if (!subjectText.lowercase().contains(subject.trim().lowercase())) return false
        }
        if (body.isNotBlank()) {
            val text = bodyText ?: return false
            if (!text.lowercase().contains(body.trim().lowercase())) return false
        }
        return true
    }

    fun describe(): String {
        val conds = buildList {
            if (sender.isNotBlank()) add("mittente contiene \"$sender\"")
            if (subject.isNotBlank()) add("oggetto contiene \"$subject\"")
            if (body.isNotBlank()) add("testo contiene \"$body\"")
        }.joinToString(" e ")

        val act = when (action) {
            Action.TRASH -> "sposta nel Cestino"
            Action.FORWARD -> "inoltra a $forwardTo"
            Action.MARK_READ -> "segna come letta"
        }
        return "Se $conds → $act"
    }
}
