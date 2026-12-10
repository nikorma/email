package com.niko.liberomail.data

import android.content.Context
import java.util.Calendar

/**
 * La frase del giorno mostrata all'apertura: sempre la stessa per tutta
 * la giornata, diversa il giorno dopo, e disattivabile.
 */
object DailyQuip {

    private const val PREFS = "daily_quip"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_HIDDEN_DAY = "hidden_day"

    private val QUIPS = listOf(
        "La posta in arrivo è come il garage: si riempie da sola.",
        "Ogni newsletter che cancelli è un piccolo atto di libertà.",
        "Nessuno ha mai letto per intero i termini e condizioni. Nessuno.",
        "\"Ti scrivo due righe\" e poi tre schermate di testo.",
        "Lo spam non dorme mai. Tu sì, ogni tanto.",
        "Un messaggio non letto è una promessa di lavoro futuro.",
        "Le offerte imperdibili tornano ogni settimana. Imperdibili davvero.",
        "Rispondere subito è un superpotere. Usarlo con moderazione, pure.",
        "Il Cestino è il posto dove le email vanno a riflettere.",
        "C'è chi archivia e chi lascia 4.000 messaggi non letti. Nessun giudizio.",
        "\"In allegato come da accordi\" — e l'allegato non c'è.",
        "La cartella Bozze: un cimitero di buone intenzioni.",
        "Ogni \"disiscriviti\" è un passo verso una casella più leggera.",
        "Se l'oggetto è tutto maiuscolo, probabilmente puoi cestinarlo.",
        "La posta si controlla due volte al giorno. In teoria.",
        "Un'email breve richiede più tempo di una lunga. Chiedi a chiunque.",
        "Oggi è un buon giorno per svuotare lo spam.",
        "Rispondi a tutti: il pulsante che ha rovinato più giornate di ogni altro.",
        "\"Gentilissimo\" di solito precede una richiesta impegnativa.",
        "Il messaggio più importante arriva sempre mentre sei in fila alla cassa.",
        "Le mailing list sono come i gatti randagi: se li nutri, tornano.",
        "C'è sempre un allegato da 12 MB che poteva essere un link.",
        "La posta inviata racconta di te più di quella ricevuta.",
        "Chi scrive \"urgente\" nell'oggetto raramente lo è davvero.",
        "Una casella ordinata è un lusso silenzioso.",
        "\"Resto in attesa di un suo cortese riscontro\" significa: rispondimi.",
        "Il miglior filtro antispam resta il dito che cancella.",
        "Ogni tanto cerca nel Cestino: ci trovi cose che non ricordavi.",
        "Le promozioni del Black Friday arrivano anche a luglio.",
        "Scrivere di notte è facile. Rileggere la mattina, meno.",
        "Un oggetto chiaro vale più di tre paragrafi.",
        "La casella piena non è disordine: è archeologia.",
        "\"Buongiorno, le scrivo in merito a\" — e già sai che sarà lungo.",
        "Il tasto Inoltra andrebbe venduto con le istruzioni.",
        "Chi mette tutti in copia non vuole informare: vuole testimoni.",
        "Qualcuno, da qualche parte, sta ancora aspettando una tua risposta.",
        "Il weekend è fatto anche per non aprire la posta.",
        "Il bello della posta elettronica è che puoi sempre rispondere domani."
    )

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /** Nascosta solo per oggi: domani torna. */
    fun hideForToday(context: Context) {
        prefs(context).edit().putInt(KEY_HIDDEN_DAY, dayKey()).apply()
    }

    fun shouldShow(context: Context): Boolean {
        if (!isEnabled(context)) return false
        return prefs(context).getInt(KEY_HIDDEN_DAY, -1) != dayKey()
    }

    /** La frase di oggi: identica per tutta la giornata. */
    fun today(): String {
        val index = Math.floorMod(dayKey() * 31 + 7, QUIPS.size)
        return QUIPS[index]
    }

    /** Numero progressivo del giorno, per cambiare frase a mezzanotte. */
    private fun dayKey(): Int {
        val c = Calendar.getInstance()
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
