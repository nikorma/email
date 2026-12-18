package com.niko.liberomail

import android.graphics.Color
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.Subscription
import com.niko.liberomail.databinding.ActivityListToolBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.ToolRow
import com.niko.liberomail.ui.ToolRowAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Spese ricorrenti ricostruite dalle ricevute arrivate per email.
 * È una stima: dipende da come i mittenti scrivono gli oggetti.
 */
class SubscriptionsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListToolBinding
    private lateinit var store: CredentialStore
    private lateinit var adapter: ToolRowAdapter

    private var folderName = "INBOX"
    private var trovate: List<Subscription> = emptyList()

    private fun client() = MailClient(
        store.imapHost, store.imapPort, store.email, store.password,
        store.smtpHost, store.smtpPort
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListToolBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Spese ricorrenti"

        store = CredentialStore(this)
        folderName = intent.getStringExtra(EXTRA_FOLDER) ?: "INBOX"

        adapter = ToolRowAdapter { row -> showDetail(row.id) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.tvHint.text =
            "Ricostruite dalle ricevute: è una stima, non un estratto conto. " +
                "Tocca una voce per i dettagli."

        load()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun load() {
        binding.progress.visibility = View.VISIBLE
        binding.tvSummary.text = "Analisi delle ricevute in corso…"
        binding.tvEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val result = runCatching {
                withTimeout(120_000) {
                    withContext(Dispatchers.IO) {
                        client().findSubscriptions(folderName, limit = 400)
                    }
                }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { list ->
                trovate = list
                adapter.submit(list.map { toRow(it) })

                val totale = list.sumOf { it.total }
                binding.tvSummary.text = if (list.isEmpty()) {
                    "Nessuna spesa ricorrente riconosciuta"
                } else {
                    "${list.size} mittenti ricorrenti · " +
                        "${String.format("%.2f", totale)} € nelle ricevute trovate"
                }
                binding.tvEmpty.text =
                    "Nessuna ricevuta riconosciuta negli ultimi messaggi."
                binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }.onFailure { e ->
                binding.tvSummary.text = "Analisi non riuscita"
                binding.tvEmpty.text = e.message ?: "errore sconosciuto"
                binding.tvEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun toRow(s: Subscription): ToolRow {
        val quando = if (s.lastDateMillis > 0) {
            DateUtils.getRelativeTimeSpanString(
                s.lastDateMillis, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS
            ).toString()
        } else ""

        val importo = s.lastAmount
        return ToolRow(
            id = s.address,
            title = s.merchant,
            sub = "${s.count} ricevute · ultima $quando",
            extra = s.address,
            badge = if (importo != null) String.format("%.2f €", importo) else null,
            badgeColor = when {
                importo == null -> Color.parseColor("#7B6B60")
                importo >= 50 -> Color.parseColor("#C62828")
                importo >= 15 -> Color.parseColor("#EF6C00")
                else -> Color.parseColor("#2E7D32")
            }
        )
    }

    private fun showDetail(address: String) {
        val s = trovate.firstOrNull { it.address == address } ?: return

        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val prima = runCatching {
                withContext(Dispatchers.IO) {
                    client().firstDateOf(folderName, s.address, limit = 400)
                }
            }.getOrDefault(0L)
            binding.progress.visibility = View.GONE

            val cadenza = s.cadence(prima)
            val media = s.averageAmount
            val testo = buildString {
                append("${s.count} ricevute trovate, cadenza stimata: $cadenza.\n")
                if (media != null) {
                    append("Importo medio: ${String.format("%.2f", media)} €\n")
                    append("Totale nelle ricevute trovate: ${String.format("%.2f", s.total)} €\n")
                } else {
                    append("Nessun importo riconosciuto negli oggetti.\n")
                }
            }

            ActionPanel.show(
                context = this@SubscriptionsActivity,
                title = s.merchant,
                subtitle = s.address,
                state = testo.trim(),
                actions = listOf(
                    ActionPanel.Action("Cerca tutti i messaggi di questo mittente") {
                        startActivity(
                            android.content.Intent(
                                this@SubscriptionsActivity, SearchActivity::class.java
                            ).apply {
                                putExtra(SearchActivity.EXTRA_FOLDER, folderName)
                                putExtra(SearchActivity.EXTRA_FOLDER_LABEL, "Posta in arrivo")
                            }
                        )
                    },
                    ActionPanel.Action("Copia indirizzo") {
                        val cm = getSystemService(CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(
                            android.content.ClipData.newPlainText("Indirizzo", s.address)
                        )
                        android.widget.Toast.makeText(
                            this@SubscriptionsActivity,
                            "Indirizzo copiato", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            )
        }
    }

    companion object {
        const val EXTRA_FOLDER = "extra_folder"
    }
}
