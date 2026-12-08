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
import com.niko.liberomail.data.RulesStore
import com.niko.liberomail.databinding.ActivityNewslettersBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.NewslettersAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Elenca le newsletter trovate in casella (mittenti con intestazione
 * List-Unsubscribe) e permette di disiscriversi, eliminare e creare regole.
 */
class NewslettersActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNewslettersBinding
    private lateinit var store: CredentialStore
    private lateinit var adapter: NewslettersAdapter

    private var folderName: String = "INBOX"
    private var limit: Int = 200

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
        folderName = intent.getStringExtra(EXTRA_FOLDER) ?: "INBOX"
        limit = intent.getIntExtra(EXTRA_LIMIT, 200)

        adapter = NewslettersAdapter(
            onUnsubscribe = { n -> confirmUnsubscribe(n) },
            onMore = { n -> showActions(n) }
        )
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.addItemDecoration(
            DividerItemDecoration(this, DividerItemDecoration.VERTICAL)
        )
        binding.recycler.adapter = adapter

        load()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun load() {
        binding.progress.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { client().scanNewsletters(folderName, limit) }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { list ->
                adapter.submit(list)
                val totalMsg = list.sumOf { it.count }
                binding.tvSummary.text =
                    "${list.size} newsletter · $totalMsg messaggi in casella"
                binding.tvEmpty.text = "Nessuna newsletter trovata"
                binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }.onFailure { e ->
                binding.tvEmpty.text = "Errore: ${e.message ?: ""}"
                binding.tvEmpty.visibility = View.VISIBLE
            }
        }
    }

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

        // 1) Un clic: POST diretta, senza uscire dall'app
        if (n.oneClick && url != null) {
            binding.progress.visibility = View.VISIBLE
            lifecycleScope.launch {
                val ok = runCatching {
                    withContext(Dispatchers.IO) { client().unsubscribeOneClick(url) }
                }.getOrDefault(false)
                binding.progress.visibility = View.GONE

                if (ok) {
                    adapter.markDone(n.address)
                    afterUnsubscribe(n)
                } else {
                    // ripiego: apriamo la pagina nel browser
                    openUnsubPage(n)
                }
            }
            return
        }

        // 2) Link web: apriamo la pagina del mittente
        if (url != null) {
            openUnsubPage(n)
            adapter.markDone(n.address)
            return
        }

        // 3) Solo email: inviamo il messaggio di disiscrizione
        val mailto = n.unsubscribeMailto ?: return
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { client().unsubscribeByMail(mailto) }
            }
            binding.progress.visibility = View.GONE
            result.onSuccess {
                adapter.markDone(n.address)
                afterUnsubscribe(n)
            }.onFailure { e ->
                AlertDialog.Builder(this@NewslettersActivity)
                    .setMessage("Disiscrizione non riuscita: ${e.message ?: ""}")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun openUnsubPage(n: Newsletter) {
        val url = n.unsubscribeUrl ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Impossibile aprire il link", Toast.LENGTH_SHORT).show()
        }
    }

    /** Dopo la disiscrizione propone di ripulire la casella. */
    private fun afterUnsubscribe(n: Newsletter) {
        AlertDialog.Builder(this)
            .setTitle("Disiscrizione inviata")
            .setMessage("Vuoi anche eliminare le ${n.count} email già ricevute da ${n.displayName}?")
            .setPositiveButton("Elimina") { _, _ -> deleteAll(n) }
            .setNegativeButton("No, grazie", null)
            .show()
    }

    private fun showActions(n: Newsletter) {
        val options = mutableListOf<String>()
        if (n.canUnsubscribe) options.add("Disiscriviti")
        options.add("Elimina le ${n.count} email")
        options.add("Crea regola: cestina i prossimi messaggi")

        AlertDialog.Builder(this)
            .setTitle(n.displayName)
            .setItems(options.toTypedArray()) { _, which ->
                val choice = options[which]
                when {
                    choice == "Disiscriviti" -> confirmUnsubscribe(n)
                    choice.startsWith("Elimina") -> confirmDelete(n)
                    else -> createRule(n)
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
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

    private fun createRule(n: Newsletter) {
        RulesStore(this).addRule(MailRule.Field.SENDER, n.address)
        Toast.makeText(
            this,
            "Regola creata: i prossimi messaggi da ${n.address} andranno nel Cestino",
            Toast.LENGTH_LONG
        ).show()
    }

    companion object {
        const val EXTRA_FOLDER = "extra_folder"
        const val EXTRA_LIMIT = "extra_limit"
    }
}
