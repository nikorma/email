package com.niko.liberomail.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.niko.liberomail.data.BlacklistStore
import com.niko.liberomail.data.BrandCheck
import com.niko.liberomail.data.ContactStore
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.data.MailRule
import com.niko.liberomail.data.NewsletterPolicyStore
import com.niko.liberomail.data.RulesStore

/**
 * Pannello che mostra l'indirizzo completo del mittente e cosa farne:
 * copiarlo, cestinare il messaggio, trattarlo come mailing list.
 */
object SenderSheet {

    /**
     * [onDeleteThis] cestina il messaggio aperto o selezionato.
     * [onUnsubscribe] è presente solo quando il messaggio dichiara
     * un modo per disiscriversi. [onChanged] serve a ricaricare la lista.
     */
    fun show(
        context: Context,
        message: EmailMessage,
        onDeleteThis: (() -> Unit)? = null,
        onUnsubscribe: (() -> Unit)? = null,
        onChanged: (() -> Unit)? = null
    ) {
        val address = message.address.ifBlank { message.contact }
        val policies = NewsletterPolicyStore(context)
        val policy = policies.policyFor(address)

        val items = mutableListOf<ActionPanel.Action>()

        items.add(ActionPanel.Action("Copia indirizzo") { copy(context, address) })

        if (onDeleteThis != null) {
            items.add(ActionPanel.Action("Sposta questo messaggio nel Cestino") { onDeleteThis() })
        }

        items.add(ActionPanel.Action("Cestina sempre da questo mittente") {
            policies.setPolicy(address, NewsletterPolicyStore.Policy.TRASH)
            RulesStore(context).addRule(
                MailRule(id = "", sender = address, action = MailRule.Action.TRASH)
            )
            toast(context, "I prossimi messaggi da $address andranno nel Cestino")
            onChanged?.invoke()
        })

        if (policy != NewsletterPolicyStore.Policy.KEEP) {
            items.add(ActionPanel.Action("Tieni sempre in arrivo") {
                policies.setPolicy(address, NewsletterPolicyStore.Policy.KEEP)
                toast(context, "Messaggi da $address sempre in arrivo")
                onChanged?.invoke()
            })
        }

        if (onUnsubscribe != null) {
            items.add(ActionPanel.Action("Disiscriviti da questa mailing list") { onUnsubscribe() })
        }

        val blacklist = BlacklistStore(context)
        if (blacklist.contains(address)) {
            items.add(ActionPanel.Action("Togli dalla blacklist") {
                blacklist.remove(address)
                toast(context, "$address sbloccato")
                onChanged?.invoke()
            })
        } else {
            items.add(ActionPanel.Action("Blocca questo indirizzo") {
                blacklist.add(address)
                toast(context, "$address aggiunto alla blacklist")
                onChanged?.invoke()
            })
        }

        // Blocco dell'intero dominio: serve quando il mittente cambia ogni
        // volta la parte prima della chiocciola
        val dominio = address.substringAfterLast('@', "").trim()
        if (dominio.contains('.')) {
            if (blacklist.containsDomain(dominio)) {
                items.add(ActionPanel.Action("Sblocca il dominio @$dominio") {
                    blacklist.removeDomain(dominio)
                    toast(context, "@$dominio sbloccato")
                    onChanged?.invoke()
                })
            } else if (com.niko.liberomail.data.FreeMail.isFreeMail(dominio)) {
                // Dietro outlook.com o gmail.com ci sono anche mittenti veri:
                // bloccare il dominio intero farebbe più danni che altro
                items.add(ActionPanel.Action("Perché non posso bloccare @$dominio") {
                    androidx.appcompat.app.AlertDialog.Builder(context)
                        .setTitle("@$dominio è un dominio di posta gratuita")
                        .setMessage(
                            "È il dominio di " +
                                com.niko.liberomail.data.FreeMail.serviceName(dominio) +
                                ": lo usano milioni di caselle, comprese quelle di " +
                                "persone vere che potrebbero scriverti. Bloccandolo " +
                                "perderesti anche la loro posta.\n\n" +
                                "Per questi casi usa il filtro dei mittenti sospetti: " +
                                "guarda com'è fatto l'indirizzo invece del dominio, " +
                                "e cestina solo quelli con il nome generato a macchina."
                        )
                        .setPositiveButton("Apri il filtro") { _, _ ->
                            context.startActivity(
                                android.content.Intent(
                                    context, com.niko.liberomail.SuspectsActivity::class.java
                                )
                            )
                        }
                        .setNeutralButton("Blocca comunque il dominio") { _, _ ->
                            blacklist.addDomain(dominio)
                            toast(context, "@$dominio bloccato")
                            onChanged?.invoke()
                        }
                        .setNegativeButton("Annulla", null)
                        .show()
                })
            } else {
                items.add(ActionPanel.Action("Blocca tutto il dominio @$dominio") {
                    blacklist.addDomain(dominio)
                    toast(
                        context,
                        "@$dominio bloccato: anche gli altri indirizzi di " +
                            "questo dominio finiranno nel Cestino"
                    )
                    onChanged?.invoke()
                })
            }
        }

        items.add(ActionPanel.Action("Aggiungi alla rubrica") {
            ContactStore(context).addContact(message.contact, address)
            toast(context, "Contatto aggiunto alla rubrica")
        })

        items.add(ActionPanel.Action("Scrivi a questo indirizzo") {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$address"))
                )
            } catch (_: Exception) {
                copy(context, address)
            }
        })

        var stato = when (policy) {
            NewsletterPolicyStore.Policy.UNDECIDED ->
                if (message.isMailingList) "Mailing list, nessuna decisione presa" else ""
            NewsletterPolicyStore.Policy.KEEP -> "Impostato: tieni in arrivo"
            NewsletterPolicyStore.Policy.TRASH -> "Impostato: cestina sempre"
            NewsletterPolicyStore.Policy.UNSUBSCRIBED -> "Impostato: disiscritto"
        }

        // Mittente che imita un marchio o con nome generato a macchina
        val esito = BrandCheck.check(address)
        val avviso = esito.spiegazione(address)
        if (avviso != null) stato = if (stato.isBlank()) avviso else "$stato\n\n$avviso"

        val statoFinale = if (blacklist.blocks(address)) {
            if (stato.isBlank()) "Mittente bloccato: la sua posta va nel Cestino"
            else "$stato · mittente bloccato"
        } else stato

        ActionPanel.show(
            context = context,
            title = message.contact,
            subtitle = address,
            state = statoFinale.ifBlank { null },
            actions = items
        )
    }

    private fun copy(context: Context, address: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Indirizzo email", address))
        toast(context, "Indirizzo copiato: $address")
    }

    private fun toast(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}
