package com.niko.liberomail

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.MailRule
import com.niko.liberomail.data.Newsletter
import com.niko.liberomail.data.NewsletterPolicyStore
import com.niko.liberomail.data.RulesStore
import com.niko.liberomail.databinding.ActivityNewslettersBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.NewslettersAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mailing list trovate in casella: disiscrizione (anche multipla),
 * eliminazione dei messaggi e decisione su cosa fare in futuro.
 */
class NewslettersActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNewslettersBinding
    private lateinit var store: CredentialStore
    private lateinit var policies: NewsletterPolicyStore
    private lateinit var adapter: NewslettersAdapter

    private var folderName: String = "INBOX"
    private var limit: Int = 200
    private var onlyUndecided = false
    private var all: List<Newsletter> = emptyList()

    private fun client() = MailClient(
        store.imapHost, store.imapPort, store.email, store.password,
        store.smtpHost, store.smtpPort
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNewslettersBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Newsletter"

        store = CredentialStore(this)
        policies = NewsletterPolicyStore(this)
        folderName = intent.getStringExtra(EXTRA_FOLDER) ?: "INBOX"
        limit = intent.getIntExtra(EXTRA_LIMIT, 200)
        onlyUndecided = intent.getBooleanExtra(EXTRA_ONLY_UNDECIDED, false)

        adapter = NewslettersAdapter(
            policyOf = { addr -> policies.policyFor(addr) },
            onUnsubscribe = { n -> confirmUnsubscribe(n) },
            onMore = { n -> showActions(n) },
            onSelectionChanged = { count -> updateSelectionBar(count) }
        )
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.addItemDecoration(
            DividerItemDecoration(this, DividerItemDecoration.VERTICAL)
        )
        binding.recycler.adapter = adapter

        binding.btnSelectAll.setOnClickListener { adapter.selectAllUnsubscribable() }
        binding.btnUnsubSelected.setOnClickListener { unsubscribeSelected() }
        binding.btnFilterUndecided.setOnClickListener {
            onlyUndecided = !onlyUndecided
            updateFilterButton()
            applyFilter()
        }
        updateFilterButton()

        load()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun updateFilterButton() {
        binding.btnFilterUndecided.text =
            if (onlyUndecided) "Mostra tutte" else "Mostra solo da decidere"
    }

    private fun updateSelectionBar(count: Int) {
        binding.selectionBar.visibility = if (count > 0) View.VISIBLE else View.GONE
        binding.btnUnsubSelected.text =
            if (count > 0) "Disiscrivi ($count)" else "Disiscrivi"
    }

    private fun load() {
        binding.progress.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { client().scanNewsletters(folderName, limit) }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { list ->
                all = list
                applyFilter()
            }.onFailure { e ->
                binding.tvEmpty.text = "Errore: ${e.message ?: ""}"
                binding.tvEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun applyFilter() {
        val shown = if (onlyUndecided) all.filter { !policies.isDecided(it.address) } else all
        adapter.submit(shown)

        val undecided = all.count { !policies.isDecided(it.address) }
        binding.tvSummary.text =
            "${all.size} mailing list · $undecided da decidere"
        binding.tvEmpty.text =
            if (onlyUndecided) "Nessuna mailing list da decidere"
            else "Nessuna mailing list trovata"
        binding.tvEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }

    // ---------- Disiscrizione ----------

    private fun confirmUnsubscribe(n: Newsletter) {
        if (!n.canUnsubscribe) return
        val how = when {
            n.oneClick -> "La disiscrizione verrà inviata direttamente al mittente."
            n.unsubscribeUrl != null -> "Verrà aperta la pagina di disiscrizione del mittente."
            else -> "Verrà inviata un'email di disiscrizione al mittente."
        }
        AlertDialog.Builder(this)
            .setTitle("Disiscriversi da ${n.displayName}?")
            .setMessage(how)
            .setPositiveButton("Disiscrivi") { _, _ -> doUnsubscribe(n) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun doUnsubscribe(n: Newsletter) {
        val url = n.unsubscribeUrl

        if (n.oneClick && url != null) {
            binding.progress.visibility = View.VISIBLE
            lifecycleScope.launch {
                val ok = runCatching {
                    withContext(Dispatchers.IO) { client().unsubscribeOneClick(url) }
                }.getOrDefault(false)
                binding.progress.visibility = View.GONE
                if (ok) {
                    markUnsubscribed(n)
                    afterUnsubscribe(n)
                } else {
                    openUnsubPage(n)
                }
            }
            return
        }

        if (url != null) {
            openUnsubPage(n)
            markUnsubscribed(n)
            return
        }

        val mailto = n.unsubscribeMailto ?: return
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { client().unsubscribeByMail(mailto) }
            }
            binding.progress.visibility = View.GONE
            result.onSuccess {
                markUnsubscribed(n)
                afterUnsubscribe(n)
            }.onFailure { e ->
                AlertDialog.Builder(this@NewslettersActivity)
                    .setMessage("Disiscrizione non riuscita: ${e.message ?: ""}")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    /** Disiscrizione in blocco delle liste spuntate. */
    private fun unsubscribeSelected() {
        val list = adapter.selectedItems().filter { it.canUnsubscribe }
        if (list.isEmpty()) return

        val oneClick = list.count { it.oneClick }
        val others = list.size - oneClick

        AlertDialog.Builder(this)
            .setTitle("Disiscriversi da ${list.size} liste?")
            .setMessage(
                buildString {
                    if (oneClick > 0) append("$oneClick con invio diretto.\n")
                    if (others > 0) append("$others richiedono una pagina web o un'email: " +
                        "verranno gestite una alla volta.\n")
                }
            )
            .setPositiveButton("Procedi") { _, _ -> runBulkUnsubscribe(list) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun runBulkUnsubscribe(list: List<Newsletter>) {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            var done = 0
            val pending = mutableListOf<Newsletter>()

            for (n in list) {
                val url = n.unsubscribeUrl
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        when {
                            n.oneClick && url != null -> client().unsubscribeOneClick(url)
                            n.unsubscribeMailto != null -> {
                                client().unsubscribeByMail(n.unsubscribeMailto); true
                            }
                            else -> false
                        }
                    }.getOrDefault(false)
                }
                if (ok) {
                    done++
                    markUnsubscribed(n)
                } else {
                    pending.add(n)
                }
            }
            binding.progress.visibility = View.GONE
            adapter.clearSelection()
            applyFilter()

            val msg = buildString {
                append("Disiscrizioni inviate: $done.")
                if (pending.isNotEmpty()) {
                    append("\n\n${pending.size} richiedono la pagina del mittente. ")
                    append("Vuoi aprirle ora una dopo l'altra?")
                }
            }
            val b = AlertDialog.Builder(this@NewslettersActivity)
                .setTitle("Fatto")
                .setMessage(msg)
            if (pending.isNotEmpty()) {
                b.setPositiveButton("Apri") { _, _ -> pending.forEach { openUnsubPage(it) } }
                b.setNegativeButton("No", null)
            } else {
                b.setPositiveButton("OK", null)
            }
            b.show()
        }
    }

    private fun markUnsubscribed(n: Newsletter) {
        policies.setPolicy(n.address, NewsletterPolicyStore.Policy.UNSUBSCRIBED)
        adapter.markDone(n.address)
    }

    private fun openUnsubPage(n: Newsletter) {
        val url = n.unsubscribeUrl ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Impossibile aprire il link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun afterUnsubscribe(n: Newsletter) {
        AlertDialog.Builder(this)
            .setTitle("Disiscrizione inviata")
            .setMessage("Vuoi anche eliminare le ${n.count} email già ricevute da ${n.displayName}?")
            .setPositiveButton("Elimina") { _, _ -> deleteAll(n) }
            .setNegativeButton("No, grazie") { _, _ -> applyFilter() }
            .show()
    }

    // ---------- Decisione su cosa fare ----------

    private fun showActions(n: Newsletter) {
        val actions = mutableListOf<ActionPanel.Action>()

        actions.add(ActionPanel.Action("Tieni in arrivo") {
            policies.setPolicy(n.address, NewsletterPolicyStore.Policy.KEEP)
            applyFilter()
        })

        actions.add(ActionPanel.Action("Cestina sempre i prossimi messaggi") {
            policies.setPolicy(n.address, NewsletterPolicyStore.Policy.TRASH)
            RulesStore(this).addRule(
                MailRule(id = "", sender = n.address, action = MailRule.Action.TRASH)
            )
            Toast.makeText(
                this,
                "I prossimi messaggi da ${n.address} andranno nel Cestino",
                Toast.LENGTH_LONG
            ).show()
            applyFilter()
        })

        actions.add(ActionPanel.Action("Copia indirizzo") {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            cm.setPrimaryClip(
                android.content.ClipData.newPlainText("Indirizzo email", n.address)
            )
            Toast.makeText(this, "Indirizzo copiato: ${n.address}", Toast.LENGTH_LONG).show()
        })

        if (n.canUnsubscribe) {
            actions.add(ActionPanel.Action("Disiscriviti") { confirmUnsubscribe(n) })
        }

        actions.add(ActionPanel.Action("Elimina le ${n.count} email già ricevute") {
            confirmDelete(n)
        })

        val stato = when (policies.policyFor(n.address)) {
            NewsletterPolicyStore.Policy.UNDECIDED -> "Nessuna decisione presa"
            NewsletterPolicyStore.Policy.KEEP -> "Impostato: tieni in arrivo"
            NewsletterPolicyStore.Policy.TRASH -> "Impostato: cestina sempre"
            NewsletterPolicyStore.Policy.UNSUBSCRIBED -> "Impostato: disiscritto"
        }

        ActionPanel.show(
            context = this,
            title = n.displayName,
            subtitle = n.address,
            state = stato,
            actions = actions
        )
    }

    private fun confirmDelete(n: Newsletter) {
        AlertDialog.Builder(this)
            .setTitle("Eliminare ${n.count} messaggi?")
            .setMessage("Le email da ${n.address} andranno nel Cestino.")
            .setPositiveButton("Elimina") { _, _ -> deleteAll(n) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun deleteAll(n: Newsletter) {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { client().deleteMessages(folderName, n.uids) }
            }
            binding.progress.visibility = View.GONE
            result.onSuccess { load() }
                .onFailure { e ->
                    AlertDialog.Builder(this@NewslettersActivity)
                        .setMessage("Eliminazione non riuscita: ${e.message ?: ""}")
                        .setPositiveButton("OK", null).show()
                }
        }
    }

    companion object {
        const val EXTRA_FOLDER = "extra_folder"
        const val EXTRA_LIMIT = "extra_limit"
        const val EXTRA_ONLY_UNDECIDED = "extra_only_undecided"
    }
}
