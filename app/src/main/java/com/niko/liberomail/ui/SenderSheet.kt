package com.niko.liberomail.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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

        data class Item(val label: String, val run: () -> Unit)
        val items = mutableListOf<Item>()

        items.add(Item("Copia indirizzo") { copy(context, address) })

        if (onDeleteThis != null) {
            items.add(Item("Sposta questo messaggio nel Cestino") { onDeleteThis() })
        }

        items.add(Item("Cestina sempre da questo mittente") {
            policies.setPolicy(address, NewsletterPolicyStore.Policy.TRASH)
            RulesStore(context).addRule(
                MailRule(id = "", sender = address, action = MailRule.Action.TRASH)
            )
            toast(context, "I prossimi messaggi da $address andranno nel Cestino")
            onChanged?.invoke()
        })

        if (policy != NewsletterPolicyStore.Policy.KEEP) {
            items.add(Item("Tieni sempre in arrivo") {
                policies.setPolicy(address, NewsletterPolicyStore.Policy.KEEP)
                toast(context, "Messaggi da $address sempre in arrivo")
                onChanged?.invoke()
            })
        }

        if (onUnsubscribe != null) {
            items.add(Item("Disiscriviti da questa mailing list") { onUnsubscribe() })
        }

        items.add(Item("Aggiungi alla rubrica") {
            ContactStore(context).addContact(message.contact, address)
            toast(context, "Contatto aggiunto alla rubrica")
        })

        items.add(Item("Scrivi a questo indirizzo") {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$address"))
                )
            } catch (_: Exception) {
                copy(context, address)
            }
        })

        val stato = when (policy) {
            NewsletterPolicyStore.Policy.UNDECIDED ->
                if (message.isMailingList) "Mailing list, nessuna decisione presa" else ""
            NewsletterPolicyStore.Policy.KEEP -> "Impostato: tieni in arrivo"
            NewsletterPolicyStore.Policy.TRASH -> "Impostato: cestina sempre"
            NewsletterPolicyStore.Policy.UNSUBSCRIBED -> "Impostato: disiscritto"
        }

        AlertDialog.Builder(context)
            .setTitle(message.contact)
            .setMessage(if (stato.isBlank()) address else "$address\n\n$stato")
            .setItems(items.map { it.label }.toTypedArray()) { _, which -> items[which].run() }
            .setNegativeButton("Chiudi", null)
            .show()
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
