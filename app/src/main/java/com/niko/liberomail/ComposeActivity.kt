package com.niko.liberomail

import android.content.Intent
import android.os.Bundle
import android.provider.ContactsContract
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.niko.liberomail.data.ContactStore
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.databinding.ActivityComposeBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.util.FileTools
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ComposeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityComposeBinding
    private lateinit var store: CredentialStore

    private val pickPhoneEmail =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode == RESULT_OK) {
                val uri = res.data?.data ?: return@registerForActivityResult
                try {
                    contentResolver.query(
                        uri,
                        arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                        null, null, null
                    )?.use { c ->
                        if (c.moveToFirst()) addRecipient(c.getString(0))
                    }
                } catch (_: Exception) {
                }
            }
        }

    /** Documenti scelti dall'utente, già copiati nella cartella dell'app. */
    private val allegati = mutableListOf<File>()

    /** Scelta di uno o più documenti dalla memoria del telefono. */
    private val pickDocuments =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode != RESULT_OK) return@registerForActivityResult
            val data = res.data ?: return@registerForActivityResult

            val uris = mutableListOf<android.net.Uri>()
            data.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            }
            data.data?.let { if (uris.isEmpty()) uris.add(it) }

            var troppoGrandi = 0
            for (uri in uris) {
                val file = FileTools.importFromUri(this, uri)
                if (file == null) troppoGrandi++ else allegati.add(file)
            }

            if (troppoGrandi > 0) {
                AlertDialog.Builder(this)
                    .setTitle("Documento non allegato")
                    .setMessage(
                        if (troppoGrandi == 1)
                            "Un documento non è stato allegato: supera i 25 MB consentiti " +
                                "dai server di posta, oppure non è leggibile."
                        else
                            "$troppoGrandi documenti non sono stati allegati: superano i " +
                                "25 MB consentiti dai server di posta, oppure non sono leggibili."
                    )
                    .setPositiveButton("OK", null)
                    .show()
            }
            refreshAttachments()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityComposeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Nuovo messaggio"

        store = CredentialStore(this)

        binding.btnRubrica.setOnClickListener { pickFromRubrica() }
        binding.btnPhone.setOnClickListener { pickFromPhone() }
        binding.btnToggleCc.setOnClickListener { toggleCc() }
        binding.btnAttach.setOnClickListener { chooseDocuments() }

        prefill()
    }

    /** Riempie i campi quando si arriva da Rispondi, Rispondi a tutti o Inoltra. */
    private fun prefill() {
        intent.getStringExtra(EXTRA_TO)?.let { binding.etTo.setText(it) }
        intent.getStringExtra(EXTRA_SUBJECT)?.let { binding.etSubject.setText(it) }
        intent.getStringExtra(EXTRA_BODY)?.let {
            binding.etBody.setText(it)
            binding.etBody.setSelection(0)
        }
        intent.getStringArrayListExtra(EXTRA_ATTACHMENTS)?.forEach { path ->
            val f = File(path)
            if (f.exists() && f.length() > 0) allegati.add(f)
        }
        refreshAttachments()

        val cc = intent.getStringExtra(EXTRA_CC).orEmpty()
        if (cc.isNotBlank()) {
            binding.etCc.setText(cc)
            showCc(true)
        }
        // Se i destinatari ci sono già, parte dal testo del messaggio
        if (!binding.etTo.text.isNullOrBlank()) binding.etBody.requestFocus()
    }

    private fun toggleCc() {
        showCc(binding.boxCc.visibility != View.VISIBLE)
    }

    private fun showCc(show: Boolean) {
        binding.boxCc.visibility = if (show) View.VISIBLE else View.GONE
        binding.btnToggleCc.text = if (show) "Togli Cc" else "Aggiungi Cc"
    }

    private fun addRecipient(email: String?) {
        if (email.isNullOrBlank()) return
        val cur = binding.etTo.text?.toString()?.trim().orEmpty()
        val newText = if (cur.isEmpty()) email else "$cur, $email"
        binding.etTo.setText(newText)
        binding.etTo.setSelection(binding.etTo.text?.length ?: 0)
    }

    private fun pickFromRubrica() {
        val contacts = ContactStore(this).getContacts()
        if (contacts.isEmpty()) {
            AlertDialog.Builder(this)
                .setMessage("La rubrica è vuota. Aggiungi contatti dalla schermata Rubrica.")
                .setPositiveButton("OK", null).show()
            return
        }
        val labels = contacts.map {
            if (it.name.isNotBlank()) "${it.name} <${it.email}>" else it.email
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Rubrica")
            .setItems(labels) { _, which -> addRecipient(contacts[which].email) }
            .show()
    }

    private fun pickFromPhone() {
        val intent = Intent(Intent.ACTION_PICK).apply {
            type = ContactsContract.CommonDataKinds.Email.CONTENT_TYPE
        }
        try {
            pickPhoneEmail.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Nessuna app contatti disponibile", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Allegati ----------

    private fun chooseDocuments() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            pickDocuments.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this, "Nessuna app per scegliere i file", Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun refreshAttachments() {
        binding.rowAttachments.removeAllViews()

        if (allegati.isEmpty()) {
            binding.boxAttachments.visibility = View.GONE
            binding.btnAttach.text = "Allega un documento"
            return
        }

        val totale = allegati.sumOf { it.length() }
        binding.tvAttachmentsTitle.text =
            "${allegati.size} allegati · ${FileTools.readable(totale)} · tocca per togliere"
        if (allegati.size == 1) {
            binding.tvAttachmentsTitle.text =
                "1 allegato · ${FileTools.readable(totale)} · tocca per toglierlo"
        }

        for (file in allegati.toList()) {
            val chip = com.niko.liberomail.databinding.ItemAttachmentChipBinding
                .inflate(layoutInflater, binding.rowAttachments, false)
            chip.tvName.text = file.name
            chip.tvSize.text = FileTools.readable(file.length())
            chip.tvKind.text = file.extension.uppercase().take(5).ifBlank { "FILE" }
            chip.chipCard.setOnClickListener { confirmRemove(file) }
            binding.rowAttachments.addView(chip.root)
        }

        binding.boxAttachments.visibility = View.VISIBLE
        binding.btnAttach.text = "Allega un altro documento"

        if (totale > FileTools.MAX_ALLEGATO) {
            Toast.makeText(
                this,
                "Gli allegati superano i 25 MB: molti server rifiutano l'invio",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun confirmRemove(file: File) {
        AlertDialog.Builder(this)
            .setTitle("Togliere ${file.name}?")
            .setMessage("Non verrà allegato al messaggio.")
            .setPositiveButton("Togli") { _, _ ->
                allegati.remove(file)
                runCatching { file.delete() }
                refreshAttachments()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_compose, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> { finish(); true }
            R.id.action_attach -> { chooseDocuments(); true }
            R.id.action_send -> { send(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun send() {
        val to = binding.etTo.text?.toString()?.trim().orEmpty()
        val cc = binding.etCc.text?.toString()?.trim().orEmpty()
        val subject = binding.etSubject.text?.toString()?.trim().orEmpty()
        val body = binding.etBody.text?.toString().orEmpty()

        if (to.isEmpty()) {
            binding.etTo.error = "Inserisci almeno un destinatario"
            return
        }

        setSending(true)
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    MailClient(
                        store.imapHost, store.imapPort, store.email, store.password,
                        store.smtpHost, store.smtpPort
                    ).sendEmail(to, subject, body, cc, allegati.toList())
                }
            }
            setSending(false)
            result.onSuccess {
                for (f in allegati) runCatching { f.delete() }
                allegati.clear()
                Toast.makeText(
                    this@ComposeActivity, "Email inviata", Toast.LENGTH_SHORT
                ).show()
                finish()
            }.onFailure { e ->
                AlertDialog.Builder(this@ComposeActivity)
                    .setTitle("Invio non riuscito")
                    .setMessage(e.message ?: "Errore sconosciuto")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun setSending(sending: Boolean) {
        binding.progress.visibility = if (sending) View.VISIBLE else View.GONE
        binding.etTo.isEnabled = !sending
        binding.etCc.isEnabled = !sending
        binding.etSubject.isEnabled = !sending
        binding.etBody.isEnabled = !sending
        binding.btnAttach.isEnabled = !sending
    }

    companion object {
        const val EXTRA_TO = "extra_to"
        const val EXTRA_CC = "extra_cc"
        const val EXTRA_SUBJECT = "extra_subject"
        const val EXTRA_BODY = "extra_body"

        /** Percorsi dei file da allegare, usati da Inoltra. */
        const val EXTRA_ATTACHMENTS = "extra_attachments"
    }
}
