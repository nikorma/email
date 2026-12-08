package com.niko.liberomail

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.data.MailFolder
import com.niko.liberomail.databinding.ActivityStorageBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.LargestAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mostra quanto spazio occupa la casella e quali messaggi pesano di più,
 * con la possibilità di eliminarli.
 */
class StorageActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStorageBinding
    private lateinit var store: CredentialStore
    private lateinit var adapter: LargestAdapter

    private var folderName = "INBOX"
    private var isSent = false
    private var folders: List<MailFolder> = emptyList()

    private fun client() = MailClient(
        store.imapHost, store.imapPort, store.email, store.password,
        store.smtpHost, store.smtpPort
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStorageBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Spazio occupato"

        store = CredentialStore(this)
        folderName = intent.getStringExtra(EXTRA_FOLDER) ?: "INBOX"
        isSent = intent.getBooleanExtra(EXTRA_IS_SENT, false)

        adapter = LargestAdapter { msg -> showActions(msg) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.btnAllFolders.setOnClickListener { analyzeAllFolders() }

        load()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun load() {
        binding.progress.visibility = View.VISIBLE
        binding.tvHint.text = "Analisi in corso…"
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val c = client()
                    val quota = c.getQuota()
                    val largest = c.fetchLargest(folderName, isSent, top = 60)
                    Triple(quota, largest, largest.sumOf { it.sizeBytes.coerceAtLeast(0).toLong() })
                }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { (quota, largest, _) ->
                showQuota(quota)
                adapter.submit(largest)
                binding.tvHint.text =
                    "I ${largest.size} messaggi più pesanti di questa cartella. Tocca per eliminare."
            }.onFailure { e ->
                binding.tvQuota.text = "Errore: ${e.message ?: ""}"
                binding.tvHint.text = ""
            }
        }
    }

    private fun showQuota(quota: Pair<Long, Long>?) {
        if (quota == null) {
            binding.quotaBar.visibility = View.GONE
            binding.tvQuota.text =
                "Il server non comunica lo spazio totale della casella.\n" +
                    "Usa \"Analizza tutte le cartelle\" per calcolare quanto occupano i messaggi."
            return
        }
        val (usedKb, limitKb) = quota
        if (limitKb <= 0) {
            binding.quotaBar.visibility = View.GONE
            binding.tvQuota.text = "Spazio usato: ${formatKb(usedKb)}"
            return
        }
        val percent = ((usedKb.toDouble() / limitKb) * 100).toInt().coerceIn(0, 100)
        binding.quotaBar.visibility = View.VISIBLE
        binding.quotaBar.progress = percent
        binding.tvQuota.text =
            "${formatKb(usedKb)} usati su ${formatKb(limitKb)} — $percent% della casella"
    }

    /** Calcola quanto pesa ogni cartella, utile se il server non espone la quota. */
    private fun analyzeAllFolders() {
        binding.progress.visibility = View.VISIBLE
        binding.tvHint.text = "Calcolo dimensione di tutte le cartelle…"
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val c = client()
                    val list = c.listFolders().filter { it.total > 0 }
                    folders = list
                    list.map { f -> f to c.folderSizeBytes(f.fullName) }
                        .sortedByDescending { it.second }
                }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { pairs ->
                val total = pairs.sumOf { it.second }
                val text = pairs.joinToString("\n") { (f, bytes) ->
                    "• ${f.displayName} (${f.total}) — ${formatBytes(bytes)}"
                }
                AlertDialog.Builder(this@StorageActivity)
                    .setTitle("Totale: ${formatBytes(total)}")
                    .setMessage(text)
                    .setPositiveButton("OK", null)
                    .show()
                binding.tvHint.text =
                    "I messaggi più pesanti di questa cartella. Tocca per eliminare."
            }.onFailure { e ->
                binding.tvHint.text = "Errore nel calcolo: ${e.message ?: ""}"
            }
        }
    }

    private fun showActions(msg: EmailMessage) {
        AlertDialog.Builder(this)
            .setTitle(msg.subject)
            .setMessage("${msg.contact}\n${formatBytes(msg.sizeBytes.toLong())}")
            .setPositiveButton("Elimina") { _, _ -> delete(msg) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun delete(msg: EmailMessage) {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    client().deleteMessages(folderName, listOf(msg.uid))
                }
            }.getOrDefault(false)
            binding.progress.visibility = View.GONE
            if (ok) load() else {
                AlertDialog.Builder(this@StorageActivity)
                    .setMessage("Eliminazione non riuscita.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    companion object {
        const val EXTRA_FOLDER = "extra_folder"
        const val EXTRA_IS_SENT = "extra_is_sent"

        fun formatBytes(bytes: Long): String = when {
            bytes >= 1_073_741_824 -> String.format("%.2f GB", bytes / 1_073_741_824.0)
            bytes >= 1_048_576 -> String.format("%.1f MB", bytes / 1_048_576.0)
            bytes >= 1024 -> String.format("%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }

        fun formatKb(kb: Long): String = formatBytes(kb * 1024)
    }
}
