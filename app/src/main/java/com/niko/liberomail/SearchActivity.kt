package com.niko.liberomail

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.data.SearchCriteria
import com.niko.liberomail.databinding.ActivitySearchBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.InboxAdapter
import com.niko.liberomail.ui.SenderSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Ricerca sul server: copre l'intera cartella, non solo i messaggi già
 * scaricati, e permette criteri che di solito non si trovano altrove,
 * come la dimensione minima o la presenza di allegati.
 */
class SearchActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySearchBinding
    private lateinit var store: CredentialStore
    private lateinit var adapter: InboxAdapter

    private var folderName = "INBOX"
    private var isSent = false

    private fun client() = MailClient(
        store.imapHost, store.imapPort, store.email, store.password,
        store.smtpHost, store.smtpPort
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySearchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        store = CredentialStore(this)
        folderName = intent.getStringExtra(EXTRA_FOLDER) ?: "INBOX"
        isSent = intent.getBooleanExtra(EXTRA_IS_SENT, false)
        supportActionBar?.title = "Cerca in ${intent.getStringExtra(EXTRA_FOLDER_LABEL) ?: "Posta in arrivo"}"

        adapter = InboxAdapter(
            onOpen = { email -> openMessage(email) },
            onSelectionChanged = { },
            onSenderClick = { email ->
                SenderSheet.show(context = this, message = email)
            }
        )
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.btnAdvanced.setOnClickListener { toggleAdvanced() }
        binding.btnSearch.setOnClickListener { runSearch() }
        binding.etText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch(); true
            } else false
        }

        binding.tvSummary.text = "Scrivi cosa cercare, oppure usa i filtri avanzati."
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun toggleAdvanced() {
        val mostra = binding.advancedBox.visibility != View.VISIBLE
        binding.advancedBox.visibility = if (mostra) View.VISIBLE else View.GONE
        binding.btnAdvanced.text = if (mostra) "Nascondi filtri" else "Filtri avanzati"
    }

    private fun criteria(): SearchCriteria = SearchCriteria(
        text = binding.etText.text?.toString()?.trim().orEmpty(),
        from = binding.etFrom.text?.toString()?.trim().orEmpty(),
        subject = binding.etSubject.text?.toString()?.trim().orEmpty(),
        unreadOnly = binding.cbUnread.isChecked,
        withAttachments = binding.cbAttachments.isChecked,
        minSizeMb = binding.etSize.text?.toString()?.trim()?.toIntOrNull() ?: 0,
        lastDays = binding.etDays.text?.toString()?.trim()?.toIntOrNull() ?: 0
    )

    private fun runSearch() {
        val c = criteria()
        if (c.isEmpty) {
            binding.tvSummary.text = "Inserisci almeno un criterio."
            return
        }

        binding.progress.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE
        binding.tvSummary.text = "Ricerca sul server in corso…"

        lifecycleScope.launch {
            val result = runCatching {
                withTimeout(90_000) {
                    withContext(Dispatchers.IO) {
                        client().search(folderName, isSent, c, max = 200)
                    }
                }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { list ->
                adapter.submit(list)
                binding.tvSummary.text = when (list.size) {
                    0 -> "Nessun risultato · ${c.describe()}"
                    1 -> "1 messaggio trovato · ${c.describe()}"
                    else -> "${list.size} messaggi trovati · ${c.describe()}"
                }
                binding.tvEmpty.text = "Nessun messaggio corrisponde a questi criteri."
                binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }.onFailure { e ->
                val motivo = when (e) {
                    is kotlinx.coroutines.TimeoutCancellationException ->
                        "Il server ci sta mettendo troppo. Prova a restringere la ricerca."
                    else -> e.message ?: "errore sconosciuto"
                }
                binding.tvSummary.text = "Ricerca non riuscita: $motivo"
                binding.tvEmpty.visibility = View.GONE
            }
        }
    }

    private fun openMessage(email: EmailMessage) {
        startActivity(Intent(this, MessageActivity::class.java).apply {
            putExtra(MessageActivity.EXTRA_UID, email.uid)
            putExtra(MessageActivity.EXTRA_FOLDER, folderName)
            putExtra(MessageActivity.EXTRA_IS_SENT, isSent)
        })
    }

    companion object {
        const val EXTRA_FOLDER = "extra_folder"
        const val EXTRA_FOLDER_LABEL = "extra_folder_label"
        const val EXTRA_IS_SENT = "extra_is_sent"
    }
}
