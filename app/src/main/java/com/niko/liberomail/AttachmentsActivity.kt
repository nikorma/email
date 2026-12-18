package com.niko.liberomail

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.AttachmentInfo
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.databinding.ActivityListToolBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.ToolRow
import com.niko.liberomail.ui.ToolRowAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

/** Tutti gli allegati della cartella, dal più pesante, da salvare o aprire. */
class AttachmentsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListToolBinding
    private lateinit var store: CredentialStore
    private lateinit var adapter: ToolRowAdapter

    private var folderName = "INBOX"
    private var isSent = false
    private var allegati: List<AttachmentInfo> = emptyList()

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
        supportActionBar?.title = "Allegati"

        store = CredentialStore(this)
        folderName = intent.getStringExtra(EXTRA_FOLDER) ?: "INBOX"
        isSent = intent.getBooleanExtra(EXTRA_IS_SENT, false)

        adapter = ToolRowAdapter { row -> showActions(row.id) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.tvHint.text = "Dal più pesante. Tocca per salvarlo o aprirlo."

        load()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun load() {
        binding.progress.visibility = View.VISIBLE
        binding.tvSummary.text = "Ricerca degli allegati…"
        binding.tvEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val result = runCatching {
                withTimeout(120_000) {
                    withContext(Dispatchers.IO) {
                        client().listAttachments(folderName, isSent, limit = 250)
                    }
                }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { list ->
                allegati = list
                adapter.submit(list.mapIndexed { i, a -> toRow(i, a) })

                val totale = list.sumOf { it.sizeBytes.coerceAtLeast(0).toLong() }
                binding.tvSummary.text = if (list.isEmpty()) {
                    "Nessun allegato trovato"
                } else {
                    "${list.size} allegati · ${StorageActivity.formatBytes(totale)} in tutto"
                }
                binding.tvEmpty.text = "Nessun allegato negli ultimi messaggi di questa cartella."
                binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }.onFailure { e ->
                binding.tvSummary.text = "Ricerca non riuscita"
                binding.tvEmpty.text = e.message ?: "errore sconosciuto"
                binding.tvEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun toRow(index: Int, a: AttachmentInfo): ToolRow {
        val quando = if (a.dateMillis > 0) {
            DateUtils.getRelativeTimeSpanString(
                a.dateMillis, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS
            ).toString()
        } else ""

        val mb = a.sizeBytes / 1_048_576.0
        return ToolRow(
            id = index.toString(),
            title = a.fileName,
            sub = "${a.contact} · $quando",
            extra = a.subject,
            badge = if (a.sizeBytes >= 0) StorageActivity.formatBytes(a.sizeBytes.toLong()) else "?",
            badgeColor = when {
                mb >= 5 -> Color.parseColor("#C62828")
                mb >= 1 -> Color.parseColor("#EF6C00")
                else -> Color.parseColor("#2E7D32")
            }
        )
    }

    private fun showActions(indexText: String) {
        val index = indexText.toIntOrNull() ?: return
        val a = allegati.getOrNull(index) ?: return

        ActionPanel.show(
            context = this,
            title = a.fileName,
            subtitle = a.subject,
            state = "${a.contact} · ${StorageActivity.formatBytes(a.sizeBytes.toLong())}" +
                if (a.mimeType.isNotBlank()) " · ${a.mimeType}" else "",
            actions = listOf(
                ActionPanel.Action("Salva nei Download") { save(a, apri = false) },
                ActionPanel.Action("Salva e apri") { save(a, apri = true) },
                ActionPanel.Action("Apri il messaggio") {
                    startActivity(Intent(this, MessageActivity::class.java).apply {
                        putExtra(MessageActivity.EXTRA_UID, a.uid)
                        putExtra(MessageActivity.EXTRA_FOLDER, folderName)
                        putExtra(MessageActivity.EXTRA_IS_SENT, isSent)
                    })
                }
            )
        )
    }

    private fun save(a: AttachmentInfo, apri: Boolean) {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val cartella = File(getExternalFilesDir(null), "allegati").apply { mkdirs() }
            val pulito = a.fileName.replace(Regex("[^A-Za-z0-9 ._-]"), "_")
            val file = File(cartella, pulito)

            val scritti = runCatching {
                withTimeout(120_000) {
                    withContext(Dispatchers.IO) {
                        if (a.partPath.isNotBlank()) {
                            client().saveAttachmentPart(folderName, a.uid, a.partPath, file)
                        } else {
                            client().saveAttachment(folderName, a.uid, a.fileName, file)
                        }
                    }
                }
            }.getOrDefault(0L)
            binding.progress.visibility = View.GONE

            if (scritti <= 0L) {
                Toast.makeText(this@AttachmentsActivity,
                    "Non è stato possibile salvare l'allegato",
                    Toast.LENGTH_LONG).show()
                return@launch
            }

            if (apri) {
                Toast.makeText(
                    this@AttachmentsActivity,
                    "Scaricato: ${file.name} (${StorageActivity.formatBytes(scritti)})",
                    Toast.LENGTH_LONG
                ).show()
                openFile(file, a.mimeType)
            } else {
                val nome = com.niko.liberomail.util.FileTools
                    .copyToDownloads(this@AttachmentsActivity, file, a.mimeType)
                Toast.makeText(
                    this@AttachmentsActivity,
                    if (nome != null) "Salvato nei Download: $nome"
                    else "Salvato nella cartella dell'app: ${file.name}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun openFile(file: File, mime: String) {
        try {
            val uri = FileProvider.getUriForFile(
                this, "${packageName}.fileprovider", file
            )
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (_: Exception) {
            Toast.makeText(this, "Nessuna app per aprire questo file", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_FOLDER = "extra_folder"
        const val EXTRA_IS_SENT = "extra_is_sent"
    }
}
