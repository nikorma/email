package com.niko.liberomail

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.niko.liberomail.data.AttachmentRef
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.databinding.ActivityMessageBinding
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.SenderSheet
import com.niko.liberomail.util.FileTools
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MessageActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMessageBinding
    private lateinit var store: CredentialStore
    private var uid: Long = -1L
    private var current: EmailMessage? = null
    private var folderName: String = "INBOX"
    private var isSent: Boolean = false
    private var allegati: List<AttachmentRef> = emptyList()

    private fun client() =
        MailClient(store.imapHost, store.imapPort, store.email, store.password,
            store.smtpHost, store.smtpPort)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMessageBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = ""

        store = CredentialStore(this)
        uid = intent.getLongExtra(EXTRA_UID, -1L)
        folderName = intent.getStringExtra(EXTRA_FOLDER) ?: "INBOX"
        isSent = intent.getBooleanExtra(EXTRA_IS_SENT, false)
        if (uid < 0) { finish(); return }

        setupWebView()
        loadBody()
    }

    private fun setupWebView() {
        binding.webView.settings.apply {
            javaScriptEnabled = false
            loadsImagesAutomatically = true
            blockNetworkImage = false
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            @Suppress("DEPRECATION")
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
    }

    private fun loadBody() {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching {
                // Oltre il minuto consideriamo il caricamento perso: senza questo
                // limite l'attesa restava infinita e sembrava un blocco.
                kotlinx.coroutines.withTimeout(60_000) {
                    withContext(Dispatchers.IO) { client().fetchBody(folderName, isSent, uid) }
                }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { msg ->
                if (msg == null) {
                    binding.tvSubject.text = "Messaggio non trovato"
                    return@onSuccess
                }
                current = msg
                binding.tvSubject.text = msg.subject
                binding.tvContact.text = if (msg.outgoing) "A: ${msg.contact}" else msg.contact

                // Tocca il mittente per vedere e copiare l'indirizzo
                val openSender = View.OnClickListener { showSenderSheet() }
                binding.tvContact.setOnClickListener(openSender)
                binding.avatar.setOnClickListener(openSender)
                binding.tvAddress.text = msg.address
                binding.tvAddress.visibility =
                    if (msg.address.isBlank()) View.GONE else View.VISIBLE
                binding.tvDate.text = if (msg.dateMillis > 0) {
                    DateUtils.formatDateTime(
                        this@MessageActivity, msg.dateMillis,
                        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR
                    )
                } else ""

                showSecurityBanner(msg)
                loadAttachments()

                binding.avatar.text = initialOf(msg.contact)
                binding.avatar.backgroundTintList =
                    android.content.res.ColorStateList.valueOf(colorFor(msg.contact))

                try {
                    binding.webView.loadDataWithBaseURL(
                        "https://mail.invalid/", wrapHtml(msg.body), "text/html", "UTF-8", null
                    )
                } catch (e: Throwable) {
                    binding.webView.loadData(
                        "Il messaggio è troppo pesante per essere mostrato per intero.",
                        "text/plain", "UTF-8"
                    )
                }
            }.onFailure { e ->
                binding.tvSubject.text = "Messaggio non caricato"
                val motivo = when (e) {
                    is OutOfMemoryError ->
                        "Il messaggio è troppo pesante per la memoria disponibile."
                    is kotlinx.coroutines.TimeoutCancellationException ->
                        "Il server ci sta mettendo troppo: riprova, oppure il messaggio " +
                            "contiene allegati molto grandi."
                    else -> e.message ?: "errore sconosciuto"
                }
                binding.webView.loadData(
                    "Impossibile leggere il messaggio.\n\n$motivo", "text/plain", "UTF-8"
                )
            }
        }
    }

    // ---------- Allegati ----------

    /**
     * Cerca gli allegati del messaggio aperto e li mostra come pastiglie
     * sotto l'intestazione. La ricerca gira a parte per non far aspettare
     * la lettura del testo.
     */
    private fun loadAttachments() {
        binding.boxAttachments.visibility = View.GONE
        binding.rowAttachments.removeAllViews()

        lifecycleScope.launch {
            val lista = runCatching {
                kotlinx.coroutines.withTimeout(45_000) {
                    withContext(Dispatchers.IO) { client().listAttachmentsOf(folderName, uid) }
                }
            }.getOrDefault(emptyList())

            allegati = lista
            if (lista.isEmpty()) return@launch

            val veri = lista.count { !it.inlineImage }
            val immagini = lista.size - veri
            binding.tvAttachmentsTitle.text = when {
                veri == 0 && immagini == 1 -> "1 immagine nel messaggio"
                veri == 0 -> "$immagini immagini nel messaggio"
                veri == 1 && immagini == 0 -> "1 allegato"
                immagini == 0 -> "$veri allegati"
                veri == 1 -> "1 allegato e $immagini nel testo"
                else -> "$veri allegati e $immagini nel testo"
            }

            for (a in lista) {
                val chip = com.niko.liberomail.databinding.ItemAttachmentChipBinding
                    .inflate(layoutInflater, binding.rowAttachments, false)
                chip.tvName.text = a.fileName
                chip.tvSize.text = when {
                    a.inlineImage -> listOf("nel testo", a.readableSize)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    else -> a.readableSize.ifBlank { a.kind }
                }
                chip.tvKind.text = a.kind
                chip.chipCard.setOnClickListener { showAttachmentActions(a) }
                binding.rowAttachments.addView(chip.root)
            }

            binding.boxAttachments.visibility = View.VISIBLE
            binding.boxAttachments.alpha = 0f
            binding.boxAttachments.animate().alpha(1f).setDuration(260).start()
        }
    }

    /** Struttura del messaggio, da mostrare quando un allegato non compare. */
    private fun showPartsDiagnostics() {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val testo = runCatching {
                kotlinx.coroutines.withTimeout(60_000) {
                    withContext(Dispatchers.IO) { client().describeParts(folderName, uid) }
                }
            }.getOrElse { "Errore: ${it.message ?: it.javaClass.simpleName}" }
            binding.progress.visibility = View.GONE

            AlertDialog.Builder(this@MessageActivity)
                .setTitle("Struttura del messaggio")
                .setMessage(testo)
                .setPositiveButton("Copia") { _, _ ->
                    val cm = getSystemService(CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("Struttura", testo)
                    )
                    android.widget.Toast.makeText(
                        this@MessageActivity, "Copiato", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
                .setNegativeButton("Chiudi", null)
                .show()
        }
    }

    private fun showAttachmentActions(a: AttachmentRef) {
        ActionPanel.show(
            context = this,
            title = a.fileName,
            subtitle = listOf(a.readableSize, a.mimeType)
                .filter { it.isNotBlank() }.joinToString(" · "),
            state = "Il file viene scaricato dal server e poi aperto, " +
                "salvato nei Download o inviato ad un'altra app.",
            actions = listOf(
                ActionPanel.Action("Apri") { download(a, Azione.APRI) },
                ActionPanel.Action("Salva nei Download") { download(a, Azione.SALVA) },
                ActionPanel.Action("Condividi") { download(a, Azione.CONDIVIDI) }
            )
        )
    }

    private enum class Azione { APRI, SALVA, CONDIVIDI }

    private fun download(a: AttachmentRef, azione: Azione) {
        binding.progress.visibility = View.VISIBLE
        android.widget.Toast.makeText(
            this, "Scarico ${a.fileName}…", android.widget.Toast.LENGTH_SHORT
        ).show()

        lifecycleScope.launch {
            val file = FileTools.freshFile(this@MessageActivity, a.fileName)
            val scritti = runCatching {
                kotlinx.coroutines.withTimeout(180_000) {
                    withContext(Dispatchers.IO) {
                        client().saveAttachmentPart(folderName, uid, a.partPath, file)
                    }
                }
            }.getOrDefault(0L)
            binding.progress.visibility = View.GONE

            if (scritti <= 0L) {
                android.widget.Toast.makeText(
                    this@MessageActivity,
                    "Non è stato possibile scaricare l'allegato",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                runCatching { file.delete() }
                return@launch
            }

            when (azione) {
                Azione.APRI -> {
                    if (!FileTools.open(this@MessageActivity, file, a.mimeType)) {
                        android.widget.Toast.makeText(
                            this@MessageActivity,
                            "Nessuna app sul telefono apre i file ${a.kind}. " +
                                "Il file è pronto: prova \"Salva nei Download\".",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
                Azione.SALVA -> {
                    val nome = FileTools.copyToDownloads(this@MessageActivity, file, a.mimeType)
                    android.widget.Toast.makeText(
                        this@MessageActivity,
                        if (nome != null) "Salvato nei Download: $nome"
                        else "Salvato nella cartella dell'app: ${file.name}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                Azione.CONDIVIDI -> {
                    if (!FileTools.share(this@MessageActivity, file, a.mimeType)) {
                        android.widget.Toast.makeText(
                            this@MessageActivity, "Condivisione non riuscita",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun wrapHtml(body: String): String = """
        <html><head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
          body { margin:0; padding:14px; font-family:sans-serif; font-size:15px;
                 line-height:1.5; color:#1A1C1E; word-wrap:break-word; overflow-wrap:anywhere; }
          img { max-width:100%; height:auto; }
          table { max-width:100%; }
          a { color:#0B57D0; }
          pre { white-space:pre-wrap; word-wrap:break-word; }
        </style>
        </head><body>$body</body></html>
    """.trimIndent()

    private fun initialOf(name: String): String {
        val c = name.trim().firstOrNull { it.isLetterOrDigit() }
        return c?.uppercaseChar()?.toString() ?: "?"
    }

    private fun colorFor(key: String): Int {
        val colors = intArrayOf(
            Color.parseColor("#1E88E5"), Color.parseColor("#43A047"),
            Color.parseColor("#E53935"), Color.parseColor("#8E24AA"),
            Color.parseColor("#FB8C00"), Color.parseColor("#00897B"),
            Color.parseColor("#3949AB"), Color.parseColor("#D81B60")
        )
        return colors[Math.abs(key.hashCode()) % colors.size]
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_message, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> { finish(); true }
            R.id.action_delete -> { confirmDelete(); true }
            R.id.action_sender -> { showSenderSheet(); true }
            R.id.action_attachments_diag -> { showPartsDiagnostics(); true }
            R.id.action_snooze -> { showSnoozeOptions(); true }
            R.id.action_reply -> { reply(all = false); true }
            R.id.action_reply_all -> { reply(all = true); true }
            R.id.action_forward -> { forward(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    /** Rispondi al mittente, o a tutti i destinatari del messaggio. */
    private fun reply(all: Boolean) {
        val msg = current ?: return
        val me = store.email.lowercase()

        val to = msg.replyTo.ifBlank { msg.address }.ifBlank { msg.contact }

        val cc = if (!all) "" else {
            (splitAddresses(msg.toRecipients) + splitAddresses(msg.ccRecipients))
                .filter { it.lowercase() != me && it.lowercase() != to.lowercase() }
                .distinct()
                .joinToString(", ")
        }

        val subject =
            if (msg.subject.startsWith("Re:", true)) msg.subject else "Re: ${msg.subject}"

        startActivity(Intent(this, ComposeActivity::class.java).apply {
            putExtra(ComposeActivity.EXTRA_TO, to)
            putExtra(ComposeActivity.EXTRA_CC, cc)
            putExtra(ComposeActivity.EXTRA_SUBJECT, subject)
            putExtra(ComposeActivity.EXTRA_BODY, quoted(msg))
        })
    }

    /** Inoltra il messaggio: destinatario da scegliere, testo già pronto. */
    private fun forward() {
        val msg = current ?: return

        if (allegati.isEmpty()) {
            openForward(msg, emptyList())
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Inoltrare anche gli allegati?")
            .setMessage(
                "Il messaggio ha ${allegati.size} " +
                    (if (allegati.size == 1) "allegato" else "allegati") +
                    ". Posso scaricarli e allegarli al messaggio che stai per inoltrare."
            )
            .setPositiveButton("Sì, con gli allegati") { _, _ -> forwardWithAttachments(msg) }
            .setNeutralButton("Solo il testo") { _, _ -> openForward(msg, emptyList()) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun forwardWithAttachments(msg: EmailMessage) {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val percorsi = ArrayList<String>()
            for (a in allegati) {
                val file = FileTools.freshFile(this@MessageActivity, a.fileName)
                val scritti = runCatching {
                    kotlinx.coroutines.withTimeout(180_000) {
                        withContext(Dispatchers.IO) {
                            client().saveAttachmentPart(folderName, uid, a.partPath, file)
                        }
                    }
                }.getOrDefault(0L)
                if (scritti > 0L) percorsi.add(file.absolutePath) else runCatching { file.delete() }
            }
            binding.progress.visibility = View.GONE

            if (percorsi.isEmpty()) {
                android.widget.Toast.makeText(
                    this@MessageActivity,
                    "Allegati non scaricati: inoltro solo il testo",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            openForward(msg, percorsi)
        }
    }

    private fun openForward(msg: EmailMessage, percorsi: List<String>) {
        val subject =
            if (msg.subject.startsWith("Fwd:", true)) msg.subject else "Fwd: ${msg.subject}"

        startActivity(Intent(this, ComposeActivity::class.java).apply {
            putExtra(ComposeActivity.EXTRA_SUBJECT, subject)
            putExtra(ComposeActivity.EXTRA_BODY, quoted(msg))
            if (percorsi.isNotEmpty()) {
                putStringArrayListExtra(
                    ComposeActivity.EXTRA_ATTACHMENTS, ArrayList(percorsi)
                )
            }
        })
    }

    /** Testo originale citato sotto la risposta. */
    private fun quoted(msg: EmailMessage): String {
        val data = if (msg.dateMillis > 0) {
            DateUtils.formatDateTime(
                this, msg.dateMillis,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR
            )
        } else ""

        val testo = htmlToText(msg.body)
        return buildString {
            append("\n\n")
            append("----- Messaggio originale -----\n")
            append("Da: ${msg.contact}")
            if (msg.address.isNotBlank()) append(" <${msg.address}>")
            append("\n")
            if (data.isNotBlank()) append("Data: $data\n")
            append("Oggetto: ${msg.subject}\n")
            if (msg.toRecipients.isNotBlank()) append("A: ${msg.toRecipients}\n")
            append("\n")
            append(testo)
        }
    }

    /**
     * Converte l'HTML in testo per la citazione. Si lavora su una porzione:
     * su messaggi molto lunghi l'operazione avviene mentre l'utente aspetta
     * e bloccherebbe l'app.
     */
    private fun htmlToText(html: String): String {
        val sorgente = if (html.length > MAX_QUOTE_CHARS) {
            html.substring(0, MAX_QUOTE_CHARS)
        } else {
            html
        }
        val testo = try {
            androidx.core.text.HtmlCompat
                .fromHtml(sorgente, androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT)
                .toString()
                .trim()
        } catch (_: Throwable) {
            sorgente.replace(Regex("<[^>]+>"), " ").trim()
        }
        return if (html.length > MAX_QUOTE_CHARS) {
            testo + "\n\n[...] (messaggio originale accorciato)"
        } else {
            testo
        }
    }

    private fun splitAddresses(list: String): List<String> =
        list.split(',').map { it.trim() }.filter { it.isNotBlank() }

    /** Mostra l'esito dei controlli di autenticita' del mittente. */
    private fun showSecurityBanner(msg: com.niko.liberomail.data.EmailMessage) {
        val check = msg.senderCheck
        val banner = binding.tvSecurity
        banner.visibility = View.VISIBLE

        when (check.level) {
            com.niko.liberomail.data.SenderCheck.Level.VERIFIED -> {
                banner.setBackgroundColor(android.graphics.Color.parseColor("#E8F5E9"))
                banner.setTextColor(android.graphics.Color.parseColor("#1B5E20"))
                banner.text = "✓ ${check.title} · tocca per i dettagli"
            }
            com.niko.liberomail.data.SenderCheck.Level.SUSPICIOUS -> {
                banner.setBackgroundColor(android.graphics.Color.parseColor("#FDECEA"))
                banner.setTextColor(android.graphics.Color.parseColor("#B3261E"))
                banner.text = "⚠ ${check.title} · tocca per i dettagli"
            }
            com.niko.liberomail.data.SenderCheck.Level.UNKNOWN -> {
                banner.setBackgroundColor(android.graphics.Color.parseColor("#F3F0EC"))
                banner.setTextColor(android.graphics.Color.parseColor("#6B5B50"))
                banner.text = "• ${check.title} · tocca per i dettagli"
            }
        }

        banner.setOnClickListener {
            val testo = check.reasons.joinToString("\n\n• ", prefix = "• ")
            val consiglio = when (check.level) {
                com.niko.liberomail.data.SenderCheck.Level.SUSPICIOUS ->
                    "\n\nNon inserire password o dati di pagamento partendo da questo messaggio, " +
                        "e non aprire gli allegati se non aspettavi nulla."
                com.niko.liberomail.data.SenderCheck.Level.UNKNOWN ->
                    "\n\nL'assenza di verifiche è comune nella posta ordinaria: " +
                        "non vuol dire che il messaggio sia falso, ma non c'è conferma."
                else ->
                    "\n\nLe verifiche confermano il dominio del mittente, " +
                        "non il contenuto del messaggio."
            }
            AlertDialog.Builder(this)
                .setTitle(check.title)
                .setMessage(testo + consiglio)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    /** Rimanda il messaggio: sparisce dalla posta e torna alla data scelta. */
    private fun showSnoozeOptions() {
        if (isSent) {
            android.widget.Toast.makeText(
                this, "Si possono rimandare solo i messaggi ricevuti",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }

        val ora = java.util.Calendar.getInstance()
        fun fra(ore: Int): Long = System.currentTimeMillis() + ore * 3_600_000L
        fun domaniAlle(h: Int): Long {
            val c = java.util.Calendar.getInstance()
            c.add(java.util.Calendar.DAY_OF_YEAR, 1)
            c.set(java.util.Calendar.HOUR_OF_DAY, h)
            c.set(java.util.Calendar.MINUTE, 0)
            return c.timeInMillis
        }
        fun fraGiorni(g: Int, h: Int): Long {
            val c = java.util.Calendar.getInstance()
            c.add(java.util.Calendar.DAY_OF_YEAR, g)
            c.set(java.util.Calendar.HOUR_OF_DAY, h)
            c.set(java.util.Calendar.MINUTE, 0)
            return c.timeInMillis
        }

        val scelte = listOf(
            "Tra 3 ore" to fra(3),
            "Stasera alle 20" to java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 20)
                set(java.util.Calendar.MINUTE, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(java.util.Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis,
            "Domani mattina alle 8" to domaniAlle(8),
            "Tra 3 giorni" to fraGiorni(3, 8),
            "La prossima settimana" to fraGiorni(7, 8)
        )

        ActionPanel.show(
            context = this,
            title = "Rimanda a dopo",
            subtitle = current?.subject ?: "",
            state = "Il messaggio esce dalla posta in arrivo e torna, da leggere, " +
                "al momento scelto.",
            actions = scelte.map { (etichetta, quando) ->
                ActionPanel.Action(etichetta) { snooze(quando, etichetta) }
            }
        )
    }

    private fun snooze(quando: Long, etichetta: String) {
        val msg = current ?: return
        binding.progress.visibility = View.VISIBLE

        lifecycleScope.launch {
            val esito = runCatching {
                withContext(Dispatchers.IO) {
                    val c = client()
                    val messageId = c.messageIdOf(folderName, uid)
                        ?: return@withContext null
                    val spostato = c.moveByMessageId(
                        folderName,
                        com.niko.liberomail.data.SnoozeStore.FOLDER,
                        messageId
                    )
                    if (spostato) messageId else null
                }
            }.getOrNull()
            binding.progress.visibility = View.GONE

            if (esito == null) {
                android.widget.Toast.makeText(
                    this@MessageActivity,
                    "Non è stato possibile rimandare il messaggio",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            com.niko.liberomail.data.SnoozeStore(this@MessageActivity).add(
                com.niko.liberomail.data.SnoozedMessage(
                    messageId = esito,
                    subject = msg.subject,
                    contact = msg.contact,
                    wakeAtMillis = quando
                )
            )
            android.widget.Toast.makeText(
                this@MessageActivity,
                "Rimandato: torna ${etichetta.lowercase()}",
                android.widget.Toast.LENGTH_LONG
            ).show()
            finish()
        }
    }

    private fun showSenderSheet() {
        val msg = current ?: return
        SenderSheet.show(
            context = this,
            message = msg,
            onDeleteThis = { deleteMessage() },
            onUnsubscribe = if (msg.isMailingList) ({ unsubscribe(msg) }) else null
        )
    }

    /** Disiscrizione dalla mailing list del messaggio aperto. */
    private fun unsubscribe(msg: EmailMessage) {
        val url = msg.unsubscribeUrl
        val policies = com.niko.liberomail.data.NewsletterPolicyStore(this)

        if (msg.oneClickUnsub && url != null) {
            binding.progress.visibility = View.VISIBLE
            lifecycleScope.launch {
                val ok = runCatching {
                    withContext(Dispatchers.IO) { client().unsubscribeOneClick(url) }
                }.getOrDefault(false)
                binding.progress.visibility = View.GONE
                if (ok) {
                    policies.setPolicy(msg.address, 
                        com.niko.liberomail.data.NewsletterPolicyStore.Policy.UNSUBSCRIBED)
                    android.widget.Toast.makeText(
                        this@MessageActivity, "Disiscrizione inviata", 
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                } else {
                    openUnsubPage(url)
                }
            }
            return
        }

        if (url != null) {
            openUnsubPage(url)
            policies.setPolicy(msg.address,
                com.niko.liberomail.data.NewsletterPolicyStore.Policy.UNSUBSCRIBED)
            return
        }

        val mailto = msg.unsubscribeMailto ?: return
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) { client().unsubscribeByMail(mailto) }
            }.isSuccess
            binding.progress.visibility = View.GONE
            if (ok) {
                policies.setPolicy(msg.address,
                    com.niko.liberomail.data.NewsletterPolicyStore.Policy.UNSUBSCRIBED)
            }
            android.widget.Toast.makeText(
                this@MessageActivity,
                if (ok) "Disiscrizione inviata" else "Disiscrizione non riuscita",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openUnsubPage(url: String) {
        try {
            startActivity(android.content.Intent(
                android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)
            ))
        } catch (_: Exception) {
        }
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setTitle("Eliminare il messaggio?")
            .setMessage("Verrà spostato nel Cestino di Libero.")
            .setPositiveButton("Elimina") { _, _ -> deleteMessage() }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun deleteMessage() {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    client().deleteMessages(folderName, listOf(uid))
                }
            }
            binding.progress.visibility = View.GONE
            result.onSuccess { ok ->
                if (ok) finish()
                else AlertDialog.Builder(this@MessageActivity)
                    .setMessage("Impossibile eliminare il messaggio.")
                    .setPositiveButton("OK", null).show()
            }.onFailure { e ->
                AlertDialog.Builder(this@MessageActivity)
                    .setMessage("Errore durante l'eliminazione: ${e.message ?: ""}")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    override fun onDestroy() {
        binding.webView.destroy()
        super.onDestroy()
    }

    companion object {
        /** Quanta parte del messaggio originale finisce nella citazione. */
        private const val MAX_QUOTE_CHARS = 40_000

        const val EXTRA_UID = "extra_uid"
        const val EXTRA_FOLDER = "extra_folder"
        const val EXTRA_IS_SENT = "extra_is_sent"
    }
}
