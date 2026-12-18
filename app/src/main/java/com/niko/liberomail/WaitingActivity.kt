package com.niko.liberomail

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.MailFolder
import com.niko.liberomail.data.PendingReply
import com.niko.liberomail.databinding.ActivityListToolBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.ToolRow
import com.niko.liberomail.ui.ToolRowAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Email inviate che non hanno ancora ricevuto risposta. */
class WaitingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListToolBinding
    private lateinit var store: CredentialStore
    private lateinit var adapter: ToolRowAdapter

    private var sentFolder: MailFolder? = null
    private var inAttesa: List<PendingReply> = emptyList()
    private var giorni = 5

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
        supportActionBar?.title = "In attesa di risposta"

        store = CredentialStore(this)

        adapter = ToolRowAdapter { row -> showActions(row.id) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.tvHint.text =
            "Messaggi che hai inviato da più di $giorni giorni senza risposta. " +
                "Tocca per sollecitare o aprire."

        load()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun load() {
        binding.progress.visibility = View.VISIBLE
        binding.tvSummary.text = "Confronto posta inviata e risposte ricevute…"
        binding.tvEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val result = runCatching {
                withTimeout(120_000) {
                    withContext(Dispatchers.IO) {
                        val c = client()
                        val cartelle = c.listFolders()
                        val inviata = cartelle.filter { it.isSent }.maxByOrNull { it.total }
                            ?: return@withContext null
                        sentFolder = inviata
                        c.findPendingReplies(
                            sentFolder = inviata.fullName,
                            afterDays = giorni,
                            limit = 150
                        )
                    }
                }
            }
            binding.progress.visibility = View.GONE

            val list = result.getOrNull()
            if (result.isFailure || list == null) {
                binding.tvSummary.text = "Controllo non riuscito"
                binding.tvEmpty.text = result.exceptionOrNull()?.message
                    ?: "Cartella della posta inviata non trovata."
                binding.tvEmpty.visibility = View.VISIBLE
                return@launch
            }

            inAttesa = list
            adapter.submit(list.map { toRow(it) })
            binding.tvSummary.text = when (list.size) {
                0 -> "Nessun messaggio in attesa"
                1 -> "1 messaggio senza risposta"
                else -> "${list.size} messaggi senza risposta"
            }
            binding.tvEmpty.text = "Tutti i messaggi inviati hanno avuto risposta."
            binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun toRow(p: PendingReply): ToolRow {
        val quando = if (p.sentMillis > 0) {
            DateUtils.getRelativeTimeSpanString(
                p.sentMillis, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS
            ).toString()
        } else ""

        return ToolRow(
            id = p.uid.toString(),
            title = p.subject,
            sub = "A: ${p.recipient} · inviata $quando",
            badge = "${p.daysWaiting}g",
            badgeColor = when {
                p.daysWaiting >= 30 -> Color.parseColor("#C62828")
                p.daysWaiting >= 14 -> Color.parseColor("#EF6C00")
                else -> Color.parseColor("#7B6B60")
            }
        )
    }

    private fun showActions(uidText: String) {
        val uid = uidText.toLongOrNull() ?: return
        val p = inAttesa.firstOrNull { it.uid == uid } ?: return
        val folder = sentFolder ?: return

        ActionPanel.show(
            context = this,
            title = p.subject,
            subtitle = "A: ${p.recipient}",
            state = "Inviata ${p.daysWaiting} giorni fa, senza risposta.",
            actions = listOf(
                ActionPanel.Action("Sollecita: scrivi di nuovo") {
                    startActivity(Intent(this, ComposeActivity::class.java).apply {
                        putExtra(ComposeActivity.EXTRA_TO, p.recipient)
                        putExtra(
                            ComposeActivity.EXTRA_SUBJECT,
                            if (p.subject.startsWith("Re:", true)) p.subject
                            else "Re: ${p.subject}"
                        )
                        putExtra(
                            ComposeActivity.EXTRA_BODY,
                            "\n\nTi ricontatto riguardo al messaggio del " +
                                DateUtils.formatDateTime(
                                    this@WaitingActivity, p.sentMillis,
                                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR
                                ) + "."
                        )
                    })
                },
                ActionPanel.Action("Apri il messaggio inviato") {
                    startActivity(Intent(this, MessageActivity::class.java).apply {
                        putExtra(MessageActivity.EXTRA_UID, p.uid)
                        putExtra(MessageActivity.EXTRA_FOLDER, folder.fullName)
                        putExtra(MessageActivity.EXTRA_IS_SENT, true)
                    })
                }
            )
        )
    }
}
