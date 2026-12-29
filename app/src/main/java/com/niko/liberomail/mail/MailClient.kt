package com.niko.liberomail.mail

import android.util.Base64
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.data.MailFolder
import com.niko.liberomail.data.MailRule
import com.niko.liberomail.data.Newsletter
import com.niko.liberomail.data.AttachmentInfo
import com.niko.liberomail.data.AttachmentRef
import com.niko.liberomail.data.PendingReply
import com.niko.liberomail.data.SearchCriteria
import com.niko.liberomail.data.Subscription
import com.niko.liberomail.data.SenderCheck
import java.util.Date
import java.util.Properties
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.Store
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeUtility

/**
 * Connessione IMAP/SMTP. Metodi bloccanti: chiamare da un dispatcher IO.
 * Le operazioni IMAP riusano un'unica connessione condivisa (vedi ConnectionPool),
 * perché i server limitano gli accessi ravvicinati.
 */
class MailClient(
    private val host: String,
    private val port: Int,
    private val user: String,
    private val password: String,
    private val smtpHost: String = "smtp.libero.it",
    private val smtpPort: Int = 465
) {

    /**
     * Sulla 993 si usa SSL diretto (imaps); sulla 143 il collegamento parte in
     * chiaro e viene protetto con STARTTLS, come richiedono TIM e altri gestori.
     */
    private val imapProtocol: String
        get() = if (port == 143) "imap" else "imaps"

    private fun session(): Session {
        val proto = imapProtocol
        val props = Properties().apply {
            put("mail.store.protocol", proto)
            put("mail.$proto.host", host)
            put("mail.$proto.port", port.toString())
            if (proto == "imaps") {
                put("mail.imaps.ssl.enable", "true")
            } else {
                put("mail.imap.starttls.enable", "true")
                put("mail.imap.starttls.required", "true")
            }
            put("mail.$proto.connectiontimeout", "30000")
            put("mail.$proto.timeout", "30000")
            put("mail.$proto.writetimeout", "30000")
            put("mail.$proto.ssl.protocols", "TLSv1.2 TLSv1.3")
        }
        return Session.getInstance(props)
    }

    private fun <T> withStore(block: (Store) -> T): T =
        ConnectionPool.use(host, port, user, password, session(), imapProtocol, block)

    fun testConnection() {
        ConnectionPool.reset()
        withStore { }
    }

    /** Chiude la connessione condivisa (logout o cambio account). */
    fun disconnect() = ConnectionPool.reset()

    /** Elenco delle cartelle del server (Posta in arrivo per prima). */
    fun listFolders(): List<MailFolder> = withStore { store ->
        val found = LinkedHashMap<String, MailFolder>()

        fun consider(f: Folder) {
            try {
                if (!f.exists()) return
                if ((f.type and Folder.HOLDS_MESSAGES) == 0) return
                val full = f.fullName
                if (full.isBlank()) return
                val lower = full.lowercase()
                if (found.containsKey(lower)) return
                val isInbox = full.equals("INBOX", true)
                val isSent = SENT_HINTS.any { lower.contains(it) }

                // Conteggi via STATUS: non serve aprire la cartella
                var total = -1
                var unread = -1
                try { total = f.messageCount } catch (_: Exception) {}
                try { unread = f.unreadMessageCount } catch (_: Exception) {}

                found[lower] = MailFolder(
                    full, displayNameFor(full, f.name), isSent, isInbox, total, unread
                )
            } catch (_: Exception) {
            }
        }

        try { store.defaultFolder.list("*").forEach { consider(it) } } catch (_: Exception) {}
        try { store.defaultFolder.list().forEach { consider(it) } } catch (_: Exception) {}
        try {
            store.personalNamespaces.forEach { ns ->
                consider(ns)
                try { ns.list("*").forEach { consider(it) } } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        for (name in KNOWN_FOLDERS) {
            try { consider(store.getFolder(name)) } catch (_: Exception) {}
        }

        val result = found.values.toMutableList()
        if (result.none { it.isInbox }) result.add(MailFolder.INBOX)

        // Posta in arrivo per prima, poi le cartelle inviate (quella con più
        // messaggi per prima: alcuni server ne espongono una vuota di sistema)
        result.sortedWith(
            compareByDescending<MailFolder> { it.isInbox }
                .thenByDescending { it.isSent }
                .thenByDescending { if (it.isSent) it.total else Int.MIN_VALUE }
                .thenBy { it.displayName.lowercase() }
        )
    }

    private fun displayNameFor(full: String, name: String): String {
        val l = full.lowercase()
        return when {
            l == "inbox" -> "Posta in arrivo"
            SENT_HINTS.any { l.contains(it) } -> "Posta inviata"
            l.contains("draft") || l.contains("bozze") -> "Bozze"
            l.contains("trash") || l.contains("cestino") || l.contains("deleted") ||
                l.contains("eliminat") -> "Cestino"
            l.contains("junk") || l.contains("spam") || l.contains("indesiderat") -> "Posta indesiderata"
            else -> name.ifBlank { full }
        }
    }

    /**
     * Ultimi [limit] messaggi della cartella. Se [rules] non è vuota e la cartella è
     * INBOX, i messaggi che corrispondono a una regola vanno nel Cestino e non compaiono.
     */
    fun fetchMessages(
        folderName: String,
        isSent: Boolean,
        limit: Int = 60,
        rules: List<MailRule> = emptyList()
    ): List<EmailMessage> = withStore { store ->
        val applyRules = folderName.equals("INBOX", true) &&
            (rules.isNotEmpty() || suspectCheck != null)
        val mode = if (applyRules) Folder.READ_WRITE else Folder.READ_ONLY
        val folder = store.getFolder(folderName)

        if (!folder.exists()) {
            emptyList()
        } else {
            folder.open(mode)
            try {
                val total = folder.messageCount
                if (total == 0) {
                    emptyList()
                } else {
                    val start = (total - limit + 1).coerceAtLeast(1)
                    val messages = folder.getMessages(start, total)

                    val fp = javax.mail.FetchProfile().apply {
                        add(javax.mail.FetchProfile.Item.ENVELOPE)
                        add(javax.mail.FetchProfile.Item.FLAGS)
                        // struttura del messaggio: serve per la graffetta
                        add(javax.mail.FetchProfile.Item.CONTENT_INFO)
                        add(javax.mail.UIDFolder.FetchProfileItem.UID)
                    }
                    folder.fetch(messages, fp)

                    val uidFolder = folder as javax.mail.UIDFolder
                    val result = ArrayList<EmailMessage>(messages.size)
                    val toTrash = ArrayList<Message>()

                    for (msg in messages) {
                        val display = if (isSent) formatRecipient(msg) else formatFrom(msg)
                        val subject = decode(msg.subject) ?: "(senza oggetto)"

                        if (applyRules) {
                            val address = fromRawAddress(msg)
                            val ruleUid = uidFolder.getUID(msg)

                            // Filtro dei mittenti sospetti: vale quando bloccare
                            // il dominio non si può, perché è di posta gratuita
                            val sospetto = try {
                                suspectCheck?.invoke(display, address) == true
                            } catch (_: Exception) {
                                false
                            }
                            if (sospetto) {
                                toTrash.add(msg)
                                continue
                            }

                            if (rules.isNotEmpty()) {
                                val outcome =
                                    runRules(msg, rules, display, address, subject, ruleUid)
                                if (outcome == RuleOutcome.TRASH) {
                                    toTrash.add(msg)
                                    continue
                                }
                            }
                        }

                        result.add(
                            EmailMessage(
                                uid = uidFolder.getUID(msg),
                                contact = display,
                                address = if (isSent) rawRecipient(msg) else fromRawAddress(msg),
                                subject = subject,
                                dateMillis = (msg.receivedDate ?: msg.sentDate)?.time ?: 0L,
                                seen = msg.isSet(Flags.Flag.SEEN),
                                outgoing = isSent,
                                hasAttachments = hasAttachment(msg)
                            )
                        )
                    }

                    if (toTrash.isNotEmpty()) moveToTrash(store, folder, toTrash.toTypedArray())

                    result.sortedByDescending { it.dateMillis }
                }
            } finally {
                try { folder.close(applyRules) } catch (_: Exception) {}
            }
        }
    }

    /**
     * Ricerca sul server. A differenza del semplice scorrimento della lista,
     * interroga l'intera cartella e permette criteri che i programmi di posta
     * di solito non offrono: dimensione minima e presenza di allegati.
     */
    fun search(
        folderName: String,
        isSent: Boolean,
        criteria: SearchCriteria,
        max: Int = 200
    ): List<EmailMessage> = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            emptyList()
        } else {
            folder.open(Folder.READ_ONLY)
            try {
                val termini = ArrayList<javax.mail.search.SearchTerm>()

                if (criteria.text.isNotBlank()) {
                    termini.add(
                        javax.mail.search.OrTerm(
                            arrayOf(
                                javax.mail.search.SubjectTerm(criteria.text),
                                javax.mail.search.FromStringTerm(criteria.text),
                                javax.mail.search.BodyTerm(criteria.text)
                            )
                        )
                    )
                }
                if (criteria.from.isNotBlank()) {
                    termini.add(javax.mail.search.FromStringTerm(criteria.from))
                }
                if (criteria.subject.isNotBlank()) {
                    termini.add(javax.mail.search.SubjectTerm(criteria.subject))
                }
                if (criteria.unreadOnly) {
                    termini.add(
                        javax.mail.search.FlagTerm(Flags(Flags.Flag.SEEN), false)
                    )
                }
                if (criteria.minSizeMb > 0) {
                    termini.add(
                        javax.mail.search.SizeTerm(
                            javax.mail.search.ComparisonTerm.GT,
                            criteria.minSizeMb * 1_048_576
                        )
                    )
                }
                if (criteria.lastDays > 0) {
                    val da = java.util.Calendar.getInstance().apply {
                        add(java.util.Calendar.DAY_OF_YEAR, -criteria.lastDays)
                    }.time
                    termini.add(
                        javax.mail.search.ReceivedDateTerm(
                            javax.mail.search.ComparisonTerm.GE, da
                        )
                    )
                }

                val trovati: Array<Message> = when {
                    termini.isEmpty() -> folder.messages
                    termini.size == 1 -> folder.search(termini[0])
                    else -> folder.search(javax.mail.search.AndTerm(termini.toTypedArray()))
                }

                if (trovati.isEmpty()) {
                    emptyList()
                } else {
                    // I piu recenti per primi, poi ci fermiamo al tetto
                    val selezionati = trovati.takeLast(max.coerceAtMost(trovati.size))

                    val fp = javax.mail.FetchProfile().apply {
                        add(javax.mail.FetchProfile.Item.ENVELOPE)
                        add(javax.mail.FetchProfile.Item.FLAGS)
                        add(javax.mail.FetchProfile.Item.SIZE)
                        add(javax.mail.UIDFolder.FetchProfileItem.UID)
                    }
                    folder.fetch(selezionati.toTypedArray(), fp)

                    val uidFolder = folder as javax.mail.UIDFolder
                    selezionati.mapNotNull { msg ->
                        try {
                            if (criteria.withAttachments && !hasAttachment(msg)) return@mapNotNull null
                            EmailMessage(
                                uid = uidFolder.getUID(msg),
                                contact = if (isSent) formatRecipient(msg) else formatFrom(msg),
                                address = if (isSent) rawRecipient(msg) else fromRawAddress(msg),
                                subject = decode(msg.subject) ?: "(senza oggetto)",
                                dateMillis = (msg.receivedDate ?: msg.sentDate)?.time ?: 0L,
                                seen = msg.isSet(Flags.Flag.SEEN),
                                outgoing = isSent,
                                sizeBytes = try { msg.size } catch (_: Exception) { -1 }
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }.sortedByDescending { it.dateMillis }
                }
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    /**
     * Vero se il messaggio ha allegati veri e propri. Si legge la struttura
     * del messaggio, senza scaricarne il contenuto.
     */
    private fun hasAttachment(msg: Message): Boolean {
        return try {
            if (!msg.isMimeType("multipart/*")) return false
            val trovati = ArrayList<AttachmentRef>()
            walkAttachments(msg, "", trovati)
            trovati.any { !it.inlineImage }
        } catch (_: Exception) {
            false
        } catch (_: OutOfMemoryError) {
            false
        }
    }

    fun fetchBody(folderName: String, isSent: Boolean, uid: Long): EmailMessage? = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            null
        } else {
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as javax.mail.UIDFolder
                val msg = uidFolder.getMessageByUID(uid)
                if (msg == null) {
                    null
                } else {
                    val msgSize = try { msg.size } catch (_: Exception) { -1 }
                    val (html, isHtml) = extractRenderableBody(msg, msgSize)
                    val check = checkSender(msg, html)
                    if (!isSent) msg.setFlag(Flags.Flag.SEEN, true)

                    val unsubRaw = try {
                        msg.getHeader("List-Unsubscribe")?.firstOrNull()
                    } catch (_: Exception) { null }
                    val unsubPost = try {
                        msg.getHeader("List-Unsubscribe-Post")?.firstOrNull()?.lowercase()
                    } catch (_: Exception) { null }
                    val unsubUrl = unsubRaw?.let { extractUnsubUrl(it) }

                    val toList = addressList(msg, Message.RecipientType.TO)
                    val ccList = addressList(msg, Message.RecipientType.CC)
                    val replyToAddr = try {
                        (msg.replyTo?.firstOrNull() as? InternetAddress)?.address ?: ""
                    } catch (_: Exception) { "" }

                    EmailMessage(
                        uid = uid,
                        contact = if (isSent) formatRecipient(msg) else formatFrom(msg),
                        address = if (isSent) rawRecipient(msg) else fromRawAddress(msg),
                        subject = decode(msg.subject) ?: "(senza oggetto)",
                        dateMillis = (msg.receivedDate ?: msg.sentDate)?.time ?: 0L,
                        seen = true,
                        outgoing = isSent,
                        body = html,
                        isHtml = isHtml,
                        toRecipients = toList,
                        ccRecipients = ccList,
                        replyTo = replyToAddr,
                        unsubscribeUrl = unsubUrl,
                        unsubscribeMailto = unsubRaw?.let { extractUnsubMailto(it) },
                        oneClickUnsub = unsubUrl != null &&
                            (unsubPost?.contains("one-click") == true),
                        senderCheck = check
                    )
                }
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    /**
     * Svuota una cartella: cancella definitivamente tutti i messaggi che contiene.
     * Usato per Cestino e Posta indesiderata, dove lo spostamento nel Cestino
     * non avrebbe senso. Restituisce quanti ne sono stati rimossi.
     */
    fun emptyFolder(folderName: String): Int = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            0
        } else {
            folder.open(Folder.READ_WRITE)
            try {
                val messages = folder.messages
                if (messages.isEmpty()) {
                    0
                } else {
                    for (m in messages) {
                        try { m.setFlag(Flags.Flag.DELETED, true) } catch (_: Exception) {}
                    }
                    folder.expunge()
                    messages.size
                }
            } finally {
                try { folder.close(true) } catch (_: Exception) {}
            }
        }
    }

    fun deleteMessages(folderName: String, uids: List<Long>): Boolean {
        if (uids.isEmpty()) return true
        return withStore { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) {
                false
            } else {
                folder.open(Folder.READ_WRITE)
                try {
                    val uidFolder = folder as javax.mail.UIDFolder
                    val toDelete = uids.mapNotNull { uidFolder.getMessageByUID(it) }.toTypedArray()
                    if (toDelete.isEmpty()) {
                        false
                    } else {
                        val isTrash = TRASH_CANDIDATES.any { folderName.equals(it, true) }
                        if (!isTrash) moveToTrash(store, folder, toDelete)
                        else for (m in toDelete) m.setFlag(Flags.Flag.DELETED, true)
                        folder.expunge()
                        true
                    }
                } finally {
                    try { folder.close(true) } catch (_: Exception) {}
                }
            }
        }
    }

    /** Sposta i messaggi indicati in un'altra cartella. */
    fun moveMessages(fromFolder: String, toFolder: String, uids: List<Long>): Boolean {
        if (uids.isEmpty()) return true
        if (fromFolder.equals(toFolder, true)) return true
        return withStore { store ->
            val source = store.getFolder(fromFolder)
            if (!source.exists()) {
                false
            } else {
                val target = store.getFolder(toFolder)
                if (!target.exists()) {
                    try { target.create(Folder.HOLDS_MESSAGES) } catch (_: Exception) {}
                }
                source.open(Folder.READ_WRITE)
                try {
                    val uidFolder = source as javax.mail.UIDFolder
                    val msgs = uids.mapNotNull { uidFolder.getMessageByUID(it) }.toTypedArray()
                    if (msgs.isEmpty()) {
                        false
                    } else {
                        source.copyMessages(msgs, target)
                        for (m in msgs) m.setFlag(Flags.Flag.DELETED, true)
                        source.expunge()
                        true
                    }
                } finally {
                    try { source.close(true) } catch (_: Exception) {}
                }
            }
        }
    }

    /**
     * Cerca le newsletter: messaggi che espongono l'intestazione standard
     * List-Unsubscribe, raggruppati per mittente.
     */
    fun scanNewsletters(folderName: String, limit: Int = 200): List<Newsletter> =
        withStore { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) {
                emptyList()
            } else {
                folder.open(Folder.READ_ONLY)
                try {
                    val total = folder.messageCount
                    if (total == 0) {
                        emptyList()
                    } else {
                        val start = (total - limit + 1).coerceAtLeast(1)
                        val messages = folder.getMessages(start, total)

                        val fp = javax.mail.FetchProfile().apply {
                            add(javax.mail.FetchProfile.Item.ENVELOPE)
                            add(javax.mail.FetchProfile.Item.FLAGS)
                            add(javax.mail.UIDFolder.FetchProfileItem.UID)
                            add("List-Unsubscribe")
                            add("List-Unsubscribe-Post")
                        }
                        folder.fetch(messages, fp)

                        val uidFolder = folder as javax.mail.UIDFolder
                        val groups = LinkedHashMap<String, MutableList<Message>>()
                        val headers = HashMap<String, String>()
                        val postHeaders = HashMap<String, String>()

                        for (msg in messages) {
                            val raw = try {
                                msg.getHeader("List-Unsubscribe")?.firstOrNull()
                            } catch (_: Exception) { null } ?: continue

                            val addr = fromRawAddress(msg).lowercase()
                            if (addr.isBlank()) continue

                            groups.getOrPut(addr) { mutableListOf() }.add(msg)
                            if (!headers.containsKey(addr)) {
                                headers[addr] = raw
                                val post = try {
                                    msg.getHeader("List-Unsubscribe-Post")?.firstOrNull()
                                } catch (_: Exception) { null }
                                if (post != null) postHeaders[addr] = post
                            }
                        }

                        groups.map { (addr, msgs) ->
                            val raw = headers[addr] ?: ""
                            val url = extractUnsubUrl(raw)
                            val mailto = extractUnsubMailto(raw)
                            val post = postHeaders[addr]?.lowercase() ?: ""
                            Newsletter(
                                address = addr,
                                displayName = formatFrom(msgs.first()),
                                count = msgs.size,
                                unread = msgs.count { !it.isSet(Flags.Flag.SEEN) },
                                unsubscribeUrl = url,
                                unsubscribeMailto = mailto,
                                oneClick = url != null && post.contains("one-click"),
                                uids = msgs.map { uidFolder.getUID(it) }
                            )
                        }.sortedWith(
                            compareByDescending<Newsletter> { it.count }.thenBy { it.displayName }
                        )
                    }
                } finally {
                    try { folder.close(false) } catch (_: Exception) {}
                }
            }
        }

    /** Estrae il link https dall'intestazione List-Unsubscribe. */
    private fun extractUnsubUrl(raw: String): String? =
        Regex("<\\s*(https?://[^>]+)>", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.get(1)?.trim()

    /** Estrae l'indirizzo mailto dall'intestazione List-Unsubscribe. */
    private fun extractUnsubMailto(raw: String): String? =
        Regex("<\\s*mailto:([^>]+)>", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.get(1)?.trim()

    /**
     * Disiscrizione "con un clic" (RFC 8058): invia una POST al link indicato
     * dal mittente. Restituisce true se il server risponde positivamente.
     */
    fun unsubscribeOneClick(url: String): Boolean {
        return try {
            val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 20000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("User-Agent", "Mail-App/1.0")
            }
            conn.outputStream.use { it.write("List-Unsubscribe=One-Click".toByteArray()) }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        } catch (_: Exception) {
            false
        }
    }

    /** Disiscrizione via email: invia il messaggio richiesto dal mittente. */
    fun unsubscribeByMail(mailto: String) {
        val address = mailto.substringBefore('?').trim()
        val subject = Regex("subject=([^&]+)", RegexOption.IGNORE_CASE)
            .find(mailto)?.groupValues?.get(1)
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            ?: "unsubscribe"
        sendEmail(address, subject, "unsubscribe")
    }

    /**
     * Spazio occupato sulla casella, se il server lo espone (estensione IMAP QUOTA).
     * Restituisce (usatoKB, limiteKB) oppure null.
     */
    fun getQuota(): Pair<Long, Long>? = withStore { store ->
        try {
            val imap = store as com.sun.mail.imap.IMAPStore
            val quotas = imap.getQuota("INBOX") ?: imap.getQuota("")
            for (q in quotas) {
                val res = q.resources ?: continue
                for (r in res) {
                    if (r.name.equals("STORAGE", true)) {
                        return@withStore r.usage to r.limit
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    /** I messaggi piu pesanti di una cartella, dal piu grande. */
    fun fetchLargest(folderName: String, isSent: Boolean, top: Int = 50): List<EmailMessage> =
        withStore { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) {
                emptyList()
            } else {
                folder.open(Folder.READ_ONLY)
                try {
                    val messages = folder.messages
                    if (messages.isEmpty()) {
                        emptyList()
                    } else {
                        val fp = javax.mail.FetchProfile().apply {
                            add(javax.mail.FetchProfile.Item.ENVELOPE)
                            add(javax.mail.FetchProfile.Item.FLAGS)
                            add(javax.mail.FetchProfile.Item.SIZE)
                            add(javax.mail.UIDFolder.FetchProfileItem.UID)
                        }
                        folder.fetch(messages, fp)

                        val uidFolder = folder as javax.mail.UIDFolder
                        messages.mapNotNull { msg ->
                            try {
                                val size = msg.size
                                EmailMessage(
                                    uid = uidFolder.getUID(msg),
                                    contact = if (isSent) formatRecipient(msg) else formatFrom(msg),
                                    address = if (isSent) rawRecipient(msg) else fromRawAddress(msg),
                                    subject = decode(msg.subject) ?: "(senza oggetto)",
                                    dateMillis = (msg.receivedDate ?: msg.sentDate)?.time ?: 0L,
                                    seen = msg.isSet(Flags.Flag.SEEN),
                                    outgoing = isSent,
                                    sizeBytes = size
                                )
                            } catch (_: Exception) {
                                null
                            }
                        }.sortedByDescending { it.sizeBytes }.take(top)
                    }
                } finally {
                    try { folder.close(false) } catch (_: Exception) {}
                }
            }
        }

    /** Somma delle dimensioni dei messaggi di una cartella, in byte. */
    fun folderSizeBytes(folderName: String): Long = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            0L
        } else {
            folder.open(Folder.READ_ONLY)
            try {
                val messages = folder.messages
                if (messages.isEmpty()) {
                    0L
                } else {
                    val fp = javax.mail.FetchProfile().apply {
                        add(javax.mail.FetchProfile.Item.SIZE)
                    }
                    folder.fetch(messages, fp)
                    var total = 0L
                    for (m in messages) {
                        total += try { m.size.coerceAtLeast(0) } catch (_: Exception) { 0 }
                    }
                    total
                }
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    enum class RuleOutcome { NONE, TRASH }

    /** Richiamato dopo un inoltro riuscito, per non ripeterlo. */
    var onForwarded: ((Long) -> Unit)? = null

    /** Vero se il messaggio e' gia' stato inoltrato in passato. */
    /**
     * Controllo extra sul mittente: se restituisce true il messaggio va nel
     * Cestino. Lo imposta chi chiama, in base al filtro mittenti sospetti.
     */
    var suspectCheck: ((String, String) -> Boolean)? = null

    var alreadyForwarded: ((Long) -> Boolean)? = null

    private fun runRules(
        msg: Message,
        rules: List<MailRule>,
        display: String,
        address: String,
        subject: String,
        uid: Long
    ): RuleOutcome {
        var bodyText: String? = null
        fun bodyOnDemand(): String {
            if (bodyText == null) {
                bodyText = try { findBody(msg).first } catch (_: Exception) { "" }
            }
            return bodyText ?: ""
        }

        var outcome = RuleOutcome.NONE
        for (rule in rules) {
            val matched = if (rule.needsBody) {
                // Prima le condizioni leggere: il corpo si scarica solo se servono
                val light = MailRule(id = rule.id, sender = rule.sender, subject = rule.subject)
                if (light.hasConditions && !light.matches(display, address, subject)) continue
                rule.matches(display, address, subject, bodyOnDemand())
            } else {
                rule.matches(display, address, subject)
            }
            if (!matched) continue

            when (rule.action) {
                MailRule.Action.TRASH -> outcome = RuleOutcome.TRASH
                MailRule.Action.MARK_READ ->
                    try { msg.setFlag(Flags.Flag.SEEN, true) } catch (_: Exception) {}
                MailRule.Action.FORWARD -> {
                    if (rule.forwardTo.isNotBlank() && alreadyForwarded?.invoke(uid) != true) {
                        val ok = try {
                            forwardMessage(msg, rule.forwardTo)
                        } catch (_: Exception) {
                            false
                        }
                        if (ok) onForwarded?.invoke(uid)
                    }
                }
            }
        }
        return outcome
    }

    /** Inoltra un messaggio allegando l'originale, cosi non si perde nulla. */
    fun forwardMessage(original: Message, to: String): Boolean {
        val useSsl = smtpPort == 465
        val props = Properties().apply {
            if (useSsl) {
                put("mail.transport.protocol", "smtps")
                put("mail.smtps.host", smtpHost)
                put("mail.smtps.port", smtpPort.toString())
                put("mail.smtps.auth", "true")
                put("mail.smtps.ssl.enable", "true")
                put("mail.smtps.ssl.protocols", "TLSv1.2 TLSv1.3")
                put("mail.smtps.connectiontimeout", "30000")
                put("mail.smtps.timeout", "30000")
            } else {
                put("mail.transport.protocol", "smtp")
                put("mail.smtp.host", smtpHost)
                put("mail.smtp.port", smtpPort.toString())
                put("mail.smtp.auth", "true")
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3")
                put("mail.smtp.connectiontimeout", "30000")
                put("mail.smtp.timeout", "30000")
            }
        }
        val session = Session.getInstance(props)
        val fwd = MimeMessage(session)
        fwd.setFrom(InternetAddress(user))
        fwd.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to, false))
        val subj = decode(original.subject) ?: "(senza oggetto)"
        fwd.subject = MimeUtility.encodeText("Fwd: " + subj, "UTF-8", null)
        fwd.sentDate = Date()

        val multipart = javax.mail.internet.MimeMultipart()

        val intro = javax.mail.internet.MimeBodyPart()
        val from = try { formatFrom(original) } catch (_: Exception) { "" }
        intro.setText(
            "Messaggio inoltrato automaticamente dall'app.\n\n" +
                "Da: " + from + "\nOggetto: " + subj + "\n",
            "UTF-8"
        )
        multipart.addBodyPart(intro)

        val attached = javax.mail.internet.MimeBodyPart()
        attached.setContent(original, "message/rfc822")
        attached.fileName = "messaggio-originale.eml"
        multipart.addBodyPart(attached)

        fwd.setContent(multipart)

        val transport = session.getTransport(if (useSsl) "smtps" else "smtp")
        return try {
            transport.connect(smtpHost, smtpPort, user, password)
            transport.sendMessage(fwd, fwd.allRecipients)
            true
        } finally {
            try { transport.close() } catch (_: Exception) {}
        }
    }

    // ---------- Spese ricorrenti ----------

    /**
     * Ricostruisce le spese ricorrenti leggendo le ricevute: cerca parole
     * tipiche (ricevuta, fattura, rinnovo, addebito...) e un importo
     * nell'oggetto, poi raggruppa per mittente.
     */
    fun findSubscriptions(folderName: String, limit: Int = 400): List<Subscription> =
        withStore { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) {
                emptyList()
            } else {
                folder.open(Folder.READ_ONLY)
                try {
                    val total = folder.messageCount
                    if (total == 0) {
                        emptyList()
                    } else {
                        val start = (total - limit + 1).coerceAtLeast(1)
                        val messages = folder.getMessages(start, total)
                        val fp = javax.mail.FetchProfile().apply {
                            add(javax.mail.FetchProfile.Item.ENVELOPE)
                            add(javax.mail.UIDFolder.FetchProfileItem.UID)
                        }
                        folder.fetch(messages, fp)

                        data class Riga(val addr: String, val nome: String,
                                        val data: Long, val importo: Double?)

                        val righe = ArrayList<Riga>()
                        for (msg in messages) {
                            try {
                                val oggetto = decode(msg.subject) ?: continue
                                val basso = oggetto.lowercase()
                                if (PAROLE_SPESA.none { basso.contains(it) }) continue

                                val addr = fromRawAddress(msg).lowercase()
                                if (addr.isBlank()) continue

                                righe.add(
                                    Riga(
                                        addr,
                                        formatFrom(msg),
                                        (msg.receivedDate ?: msg.sentDate)?.time ?: 0L,
                                        estraiImporto(oggetto)
                                    )
                                )
                            } catch (_: Exception) {
                            }
                        }

                        righe.groupBy { it.addr }
                            .filter { it.value.size >= 2 }
                            .map { (addr, lista) ->
                                val ordinate = lista.sortedBy { it.data }
                                Subscription(
                                    merchant = ordinate.last().nome,
                                    address = addr,
                                    count = ordinate.size,
                                    lastDateMillis = ordinate.last().data,
                                    amounts = ordinate.mapNotNull { it.importo }
                                )
                            }
                            .sortedWith(
                                compareByDescending<Subscription> { it.amounts.isNotEmpty() }
                                    .thenByDescending { it.count }
                            )
                    }
                } finally {
                    try { folder.close(false) } catch (_: Exception) {}
                }
            }
        }

    /** Primo messaggio del gruppo, per stimare la cadenza. */
    fun firstDateOf(folderName: String, address: String, limit: Int = 400): Long =
        withStore { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) {
                0L
            } else {
                folder.open(Folder.READ_ONLY)
                try {
                    val total = folder.messageCount
                    val start = (total - limit + 1).coerceAtLeast(1)
                    if (total == 0) 0L else {
                        val messages = folder.getMessages(start, total)
                        val fp = javax.mail.FetchProfile().apply {
                            add(javax.mail.FetchProfile.Item.ENVELOPE)
                        }
                        folder.fetch(messages, fp)
                        messages.mapNotNull { m ->
                            try {
                                if (fromRawAddress(m).equals(address, true))
                                    (m.receivedDate ?: m.sentDate)?.time
                                else null
                            } catch (_: Exception) { null }
                        }.minOrNull() ?: 0L
                    }
                } finally {
                    try { folder.close(false) } catch (_: Exception) {}
                }
            }
        }

    /** Cerca un importo in euro dentro al testo. */
    private fun estraiImporto(testo: String): Double? {
        return try {
            val r = Regex("(?:€|eur)\\s*([0-9]{1,6}(?:[.,][0-9]{3})*(?:[.,][0-9]{1,2})?)" +
                "|([0-9]{1,6}(?:[.,][0-9]{3})*(?:[.,][0-9]{1,2})?)\\s*(?:€|eur)",
                RegexOption.IGNORE_CASE)
            val m = r.find(testo) ?: return null
            val grezzo = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
            if (grezzo.isBlank()) return null
            val normalizzato = if (grezzo.count { it == ',' } == 1 && grezzo.substringAfterLast(',').length <= 2) {
                grezzo.replace(".", "").replace(',', '.')
            } else {
                grezzo.replace(",", "")
            }
            normalizzato.toDoubleOrNull()
        } catch (_: Exception) {
            null
        }
    }

    // ---------- In attesa di risposta ----------

    /**
     * Email inviate a cui nessuno ha risposto dopo [afterDays] giorni.
     * Il confronto avviene sull'oggetto e sul destinatario.
     */
    fun findPendingReplies(
        sentFolder: String,
        inboxFolder: String = "INBOX",
        afterDays: Int = 5,
        limit: Int = 150
    ): List<PendingReply> = withStore { store ->
        val inviata = store.getFolder(sentFolder)
        val arrivo = store.getFolder(inboxFolder)
        if (!inviata.exists() || !arrivo.exists()) {
            emptyList()
        } else {
            data class Risposta(val mittente: String, val oggetto: String, val data: Long)
            val risposte = ArrayList<Risposta>()

            arrivo.open(Folder.READ_ONLY)
            try {
                val total = arrivo.messageCount
                val start = (total - 400 + 1).coerceAtLeast(1)
                if (total > 0) {
                    val messages = arrivo.getMessages(start, total)
                    arrivo.fetch(messages, javax.mail.FetchProfile().apply {
                        add(javax.mail.FetchProfile.Item.ENVELOPE)
                    })
                    for (m in messages) {
                        try {
                            risposte.add(
                                Risposta(
                                    fromRawAddress(m).lowercase(),
                                    normalizzaOggetto(decode(m.subject) ?: ""),
                                    (m.receivedDate ?: m.sentDate)?.time ?: 0L
                                )
                            )
                        } catch (_: Exception) {
                        }
                    }
                }
            } finally {
                try { arrivo.close(false) } catch (_: Exception) {}
            }

            inviata.open(Folder.READ_ONLY)
            try {
                val total = inviata.messageCount
                if (total == 0) {
                    emptyList()
                } else {
                    val start = (total - limit + 1).coerceAtLeast(1)
                    val messages = inviata.getMessages(start, total)
                    inviata.fetch(messages, javax.mail.FetchProfile().apply {
                        add(javax.mail.FetchProfile.Item.ENVELOPE)
                        add(javax.mail.UIDFolder.FetchProfileItem.UID)
                    })
                    val uidFolder = inviata as javax.mail.UIDFolder
                    val limite = System.currentTimeMillis() - afterDays * 86_400_000L

                    messages.mapNotNull { m ->
                        try {
                            val inviatoIl = (m.receivedDate ?: m.sentDate)?.time ?: 0L
                            if (inviatoIl <= 0 || inviatoIl > limite) return@mapNotNull null

                            val dest = rawRecipient(m).lowercase()
                            if (dest.isBlank()) return@mapNotNull null

                            val oggetto = decode(m.subject) ?: "(senza oggetto)"
                            val chiave = normalizzaOggetto(oggetto)

                            val rispostaTrovata = risposte.any { r ->
                                r.data > inviatoIl &&
                                    r.mittente == dest &&
                                    (chiave.isNotBlank() && r.oggetto == chiave)
                            }
                            if (rispostaTrovata) return@mapNotNull null

                            PendingReply(uidFolder.getUID(m), dest, oggetto, inviatoIl)
                        } catch (_: Exception) {
                            null
                        }
                    }.sortedBy { it.sentMillis }
                }
            } finally {
                try { inviata.close(false) } catch (_: Exception) {}
            }
        }
    }

    /** Toglie Re:, Fwd: e spazi per confrontare gli oggetti. */
    private fun normalizzaOggetto(oggetto: String): String {
        var o = oggetto.trim().lowercase()
        var cambiato = true
        while (cambiato) {
            cambiato = false
            for (p in listOf("re:", "r:", "fwd:", "fw:", "i:")) {
                if (o.startsWith(p)) {
                    o = o.removePrefix(p).trim(); cambiato = true
                }
            }
        }
        return o
    }

    // ---------- Rimanda a dopo ----------

    /** Identificativo univoco del messaggio, che resta valido dopo lo spostamento. */
    fun messageIdOf(folderName: String, uid: Long): String? = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) null
        else {
            folder.open(Folder.READ_ONLY)
            try {
                val m = (folder as javax.mail.UIDFolder).getMessageByUID(uid)
                m?.getHeader("Message-ID")?.firstOrNull()?.trim()
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    /** Sposta un messaggio cercandolo per identificativo, non per numero. */
    fun moveByMessageId(fromFolder: String, toFolder: String, messageId: String): Boolean =
        withStore { store ->
            val sorgente = store.getFolder(fromFolder)
            if (!sorgente.exists()) {
                false
            } else {
                val destinazione = store.getFolder(toFolder)
                if (!destinazione.exists()) {
                    try { destinazione.create(Folder.HOLDS_MESSAGES) } catch (_: Exception) {}
                }
                sorgente.open(Folder.READ_WRITE)
                try {
                    val trovati = sorgente.search(
                        javax.mail.search.HeaderTerm("Message-ID", messageId)
                    )
                    if (trovati.isEmpty()) {
                        false
                    } else {
                        sorgente.copyMessages(trovati, destinazione)
                        for (m in trovati) {
                            m.setFlag(Flags.Flag.DELETED, true)
                        }
                        sorgente.expunge()
                        true
                    }
                } finally {
                    try { sorgente.close(true) } catch (_: Exception) {}
                }
            }
        }

    /** Riporta un messaggio in arrivo e lo segna da leggere. */
    fun restoreAsUnread(folderName: String, messageId: String): Boolean = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) false
        else {
            folder.open(Folder.READ_WRITE)
            try {
                val trovati = folder.search(
                    javax.mail.search.HeaderTerm("Message-ID", messageId)
                )
                for (m in trovati) {
                    try { m.setFlag(Flags.Flag.SEEN, false) } catch (_: Exception) {}
                }
                trovati.isNotEmpty()
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    // ---------- Allegati ----------

    /**
     * Percorre tutte le parti del messaggio, anche annidate, e raccoglie
     * gli allegati veri. Le immagini incorporate nel testo (quelle con
     * Content-ID, tipiche delle firme e delle newsletter) restano fuori:
     * si vedono gia' dentro al messaggio.
     */
    private fun walkAttachments(
        part: Part,
        path: String,
        out: MutableList<AttachmentRef>,
        depth: Int = 0
    ) {
        if (depth > 10 || out.size > 80) return

        val nome = try { decode(part.fileName) } catch (_: Exception) { null }
        val tipo = try {
            (part.contentType ?: "").substringBefore(';').trim().lowercase()
        } catch (_: Exception) { "" }

        // Un messaggio allegato (.eml) e' un allegato, non si entra dentro
        if (tipo.startsWith("message/")) {
            if (path.isNotEmpty()) {
                out.add(
                    AttachmentRef(
                        partPath = path,
                        fileName = nome ?: "messaggio-allegato.eml",
                        mimeType = tipo,
                        sizeBytes = try { part.size } catch (_: Exception) { -1 }
                    )
                )
            }
            return
        }

        if (tipo.startsWith("multipart/") || tipo.isBlank() && path.isEmpty()) {
            val mp = try { part.content as? Multipart } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) { null }

            if (mp != null) {
                val count = try { mp.count } catch (_: Exception) { 0 }
                for (i in 0 until count) {
                    val figlio = try { mp.getBodyPart(i) } catch (_: Exception) {
                        null
                    } ?: continue
                    val figlioPath = if (path.isEmpty()) "${i + 1}" else "$path.${i + 1}"
                    walkAttachments(figlio, figlioPath, out, depth + 1)
                }
                return
            }
            if (tipo.startsWith("multipart/")) return
        }

        if (path.isEmpty()) return

        val disp = try { part.disposition } catch (_: Exception) { null }
        val attaccato = disp != null && disp.equals(Part.ATTACHMENT, true)
        val inline = disp != null && disp.equals(Part.INLINE, true)
        val cid = try {
            part.getHeader("Content-ID")?.firstOrNull()
        } catch (_: Exception) { null }

        // Il testo del messaggio non è un allegato, a meno che non sia
        // dichiarato tale o abbia un nome file suo (es. "note.txt")
        val eTesto = tipo == "text/plain" || tipo == "text/html" ||
            tipo == "text/x-amp-html"
        if (eTesto && !attaccato && nome.isNullOrBlank()) return

        // Immagine incorporata nel corpo: la mostriamo in fondo, segnata
        // come "nel testo", invece di nasconderla del tutto
        val immagineNelTesto = !attaccato && tipo.startsWith("image/") &&
            (inline || !cid.isNullOrBlank())

        val size = try { part.size } catch (_: Exception) { -1 }

        out.add(
            AttachmentRef(
                partPath = path,
                fileName = nome?.takeIf { it.isNotBlank() } ?: nomeDaTipo(tipo, path),
                mimeType = tipo.ifBlank { "application/octet-stream" },
                sizeBytes = size,
                inlineImage = immagineNelTesto
            )
        )
    }

    /** Nome di comodo quando il mittente non ne ha messo uno. */
    private fun nomeDaTipo(tipo: String, path: String): String {
        val ext = when {
            tipo.endsWith("/pdf") -> "pdf"
            tipo == "image/jpeg" -> "jpg"
            tipo == "image/png" -> "png"
            tipo == "image/gif" -> "gif"
            tipo == "image/webp" -> "webp"
            tipo == "image/heic" -> "heic"
            tipo == "text/calendar" -> "ics"
            tipo == "text/csv" -> "csv"
            tipo == "text/plain" -> "txt"
            tipo == "text/html" -> "html"
            tipo.endsWith("/zip") -> "zip"
            tipo.contains("wordprocessingml") -> "docx"
            tipo.contains("spreadsheetml") -> "xlsx"
            tipo.contains("presentationml") -> "pptx"
            tipo == "application/msword" -> "doc"
            tipo == "application/vnd.ms-excel" -> "xls"
            tipo.startsWith("audio/") -> tipo.substringAfter('/')
            tipo.startsWith("video/") -> tipo.substringAfter('/')
            else -> "dat"
        }
        return "allegato-$path.$ext"
    }

    /**
     * Struttura del messaggio in chiaro: serve quando un allegato non
     * compare e bisogna capire com'e' fatta la email.
     */
    fun describeParts(folderName: String, uid: Long): String = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            "Cartella non trovata: $folderName"
        } else {
            folder.open(Folder.READ_ONLY)
            try {
                val msg = (folder as javax.mail.UIDFolder).getMessageByUID(uid)
                    ?: return@withStore "Messaggio non trovato (uid $uid)"
                val sb = StringBuilder()
                sb.append("Cartella: ").append(folderName).append("\n")
                sb.append("UID: ").append(uid).append("\n")
                sb.append("Tipo: ").append(
                    try { msg.contentType } catch (_: Exception) { "?" }
                ).append("\n")
                sb.append("Dimensione: ").append(
                    try { msg.size } catch (_: Exception) { -1 }
                ).append(" byte\n\n")
                describeInto(msg, "", sb, 0)

                val trovati = ArrayList<AttachmentRef>()
                try { walkAttachments(msg, "", trovati) } catch (_: Exception) {}
                sb.append("\nAllegati riconosciuti: ").append(trovati.size).append("\n")
                for (a in trovati) {
                    sb.append(" • ").append(a.partPath).append(" ")
                        .append(a.fileName)
                        .append(if (a.inlineImage) " (nel testo)" else "")
                        .append("\n")
                }
                sb.toString()
            } catch (e: Exception) {
                "Errore nella lettura: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    private fun describeInto(part: Part, path: String, sb: StringBuilder, depth: Int) {
        if (depth > 10) return
        val tipo = try {
            (part.contentType ?: "").substringBefore(';').trim()
        } catch (_: Exception) { "?" }
        val disp = try { part.disposition } catch (_: Exception) { null }
        val nome = try { decode(part.fileName) } catch (_: Exception) { null }
        val size = try { part.size } catch (_: Exception) { -1 }
        val cid = try {
            part.getHeader("Content-ID")?.firstOrNull()
        } catch (_: Exception) { null }

        if (path.isNotEmpty()) {
            sb.append("  ".repeat(depth - 1)).append("[").append(path).append("] ")
                .append(tipo)
                .append(" disp=").append(disp ?: "-")
                .append(" nome=").append(nome ?: "-")
                .append(" size=").append(size)
            if (!cid.isNullOrBlank()) sb.append(" cid=sì")
            sb.append("\n")
        }

        if (tipo.lowercase().startsWith("multipart/")) {
            val mp = try { part.content as? Multipart } catch (_: Exception) { null }
            if (mp == null) {
                sb.append("  ".repeat(depth)).append("(contenuto non leggibile)\n")
                return
            }
            val count = try { mp.count } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                val figlio = try { mp.getBodyPart(i) } catch (_: Exception) { null } ?: continue
                val figlioPath = if (path.isEmpty()) "${i + 1}" else "$path.${i + 1}"
                describeInto(figlio, figlioPath, sb, depth + 1)
            }
        }
    }

    /** Ritrova una parte dal suo percorso, es. "1.3". */
    private fun partAt(msg: Message, path: String): Part? {
        var corrente: Part = msg
        for (seg in path.split('.')) {
            val idx = seg.toIntOrNull() ?: return null
            val mp = try { corrente.content as? Multipart } catch (_: Exception) {
                null
            } ?: return null
            if (idx - 1 !in 0 until mp.count) return null
            corrente = mp.getBodyPart(idx - 1)
        }
        return corrente
    }

    /** Gli allegati di un singolo messaggio, per la schermata di lettura. */
    fun listAttachmentsOf(folderName: String, uid: Long): List<AttachmentRef> =
        withStore { store ->
            val folder = store.getFolder(folderName)
            if (!folder.exists()) {
                emptyList()
            } else {
                folder.open(Folder.READ_ONLY)
                try {
                    val msg = (folder as javax.mail.UIDFolder).getMessageByUID(uid)
                        ?: return@withStore emptyList()
                    val out = ArrayList<AttachmentRef>()
                    try {
                        walkAttachments(msg, "", out)
                    } catch (_: Exception) {
                    } catch (_: OutOfMemoryError) {
                    }
                    // Prima gli allegati veri, in fondo le immagini del testo
                    out.sortedBy { if (it.inlineImage) 1 else 0 }
                } finally {
                    try { folder.close(false) } catch (_: Exception) {}
                }
            }
        }

    /** Scarica una parte nel file indicato. Restituisce i byte scritti. */
    fun saveAttachmentPart(
        folderName: String,
        uid: Long,
        partPath: String,
        destination: java.io.File
    ): Long = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            0L
        } else {
            folder.open(Folder.READ_ONLY)
            try {
                val msg = (folder as javax.mail.UIDFolder).getMessageByUID(uid)
                    ?: return@withStore 0L
                val part = partAt(msg, partPath) ?: return@withStore 0L
                var scritti = 0L
                part.inputStream.use { input ->
                    destination.outputStream().use { output ->
                        scritti = input.copyTo(output, 64 * 1024)
                    }
                }
                scritti
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    /**
     * Elenco degli allegati di tutta la cartella, per l'archivio.
     * Si legge la struttura dei messaggi (BODYSTRUCTURE), non il contenuto.
     */
    fun listAttachments(
        folderName: String,
        isSent: Boolean,
        limit: Int = 250
    ): List<AttachmentInfo> = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            emptyList()
        } else {
            folder.open(Folder.READ_ONLY)
            try {
                val total = folder.messageCount
                if (total == 0) {
                    emptyList()
                } else {
                    val start = (total - limit + 1).coerceAtLeast(1)
                    val messages = folder.getMessages(start, total)
                    folder.fetch(messages, javax.mail.FetchProfile().apply {
                        add(javax.mail.FetchProfile.Item.ENVELOPE)
                        add(javax.mail.FetchProfile.Item.CONTENT_INFO)
                        add(javax.mail.FetchProfile.Item.SIZE)
                        add(javax.mail.UIDFolder.FetchProfileItem.UID)
                    })

                    val uidFolder = folder as javax.mail.UIDFolder
                    val risultato = ArrayList<AttachmentInfo>()

                    for (msg in messages) {
                        try {
                            if (!msg.isMimeType("multipart/*")) continue

                            val parti = ArrayList<AttachmentRef>()
                            walkAttachments(msg, "", parti)
                            if (parti.isEmpty()) continue

                            val uid = uidFolder.getUID(msg)
                            val oggetto = decode(msg.subject) ?: "(senza oggetto)"
                            val contatto = if (isSent) formatRecipient(msg) else formatFrom(msg)
                            val data = (msg.receivedDate ?: msg.sentDate)?.time ?: 0L

                            for (a in parti.filter { !it.inlineImage }) {
                                risultato.add(
                                    AttachmentInfo(
                                        uid = uid,
                                        fileName = a.fileName,
                                        mimeType = a.mimeType,
                                        sizeBytes = a.sizeBytes,
                                        subject = oggetto,
                                        contact = contatto,
                                        dateMillis = data,
                                        partPath = a.partPath
                                    )
                                )
                            }
                        } catch (_: Exception) {
                        } catch (_: OutOfMemoryError) {
                        }
                    }
                    risultato.sortedByDescending { it.sizeBytes }
                }
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    /** Salva un allegato cercandolo per nome. Resta per compatibilita'. */
    fun saveAttachment(
        folderName: String,
        uid: Long,
        fileName: String,
        destination: java.io.File
    ): Long = withStore { store ->
        val folder = store.getFolder(folderName)
        if (!folder.exists()) {
            0L
        } else {
            folder.open(Folder.READ_ONLY)
            try {
                val msg = (folder as javax.mail.UIDFolder).getMessageByUID(uid)
                    ?: return@withStore 0L
                val parti = ArrayList<AttachmentRef>()
                walkAttachments(msg, "", parti)
                val trovata = parti.firstOrNull { it.fileName == fileName }
                    ?: return@withStore 0L
                val part = partAt(msg, trovata.partPath) ?: return@withStore 0L
                var scritti = 0L
                part.inputStream.use { input ->
                    destination.outputStream().use { output ->
                        scritti = input.copyTo(output, 64 * 1024)
                    }
                }
                scritti
            } finally {
                try { folder.close(false) } catch (_: Exception) {}
            }
        }
    }

    fun fetchNewerThan(
        sinceUid: Long,
        limit: Int = 30,
        rules: List<MailRule> = emptyList()
    ): List<EmailMessage> =
        fetchMessages("INBOX", isSent = false, limit = limit, rules = rules)
            .filter { it.uid > sinceUid }

    /**
     * Invia un'email via SMTP. [to] può contenere più indirizzi separati da virgola.
     * [attachments] sono file già presenti sul telefono: vengono allegati
     * mantenendo nome ed estensione.
     */
    fun sendEmail(
        to: String,
        subject: String,
        body: String,
        cc: String = "",
        attachments: List<java.io.File> = emptyList()
    ) {
        val useSsl = smtpPort == 465
        val props = Properties().apply {
            if (useSsl) {
                put("mail.transport.protocol", "smtps")
                put("mail.smtps.host", smtpHost)
                put("mail.smtps.port", smtpPort.toString())
                put("mail.smtps.auth", "true")
                put("mail.smtps.ssl.enable", "true")
                put("mail.smtps.ssl.protocols", "TLSv1.2 TLSv1.3")
                put("mail.smtps.connectiontimeout", "30000")
                put("mail.smtps.timeout", "30000")
            } else {
                put("mail.transport.protocol", "smtp")
                put("mail.smtp.host", smtpHost)
                put("mail.smtp.port", smtpPort.toString())
                put("mail.smtp.auth", "true")
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3")
                put("mail.smtp.connectiontimeout", "30000")
                put("mail.smtp.timeout", "30000")
            }
        }
        val session = Session.getInstance(props)
        val msg = MimeMessage(session)
        msg.setFrom(InternetAddress(user))
        msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to, false))
        if (cc.isNotBlank()) {
            msg.setRecipients(Message.RecipientType.CC, InternetAddress.parse(cc, false))
        }
        msg.subject = MimeUtility.encodeText(subject, "UTF-8", null)

        if (attachments.isEmpty()) {
            msg.setText(body, "UTF-8")
        } else {
            val multipart = javax.mail.internet.MimeMultipart("mixed")

            val testo = javax.mail.internet.MimeBodyPart()
            testo.setText(body, "UTF-8")
            multipart.addBodyPart(testo)

            for (file in attachments) {
                if (!file.exists()) continue
                val parte = javax.mail.internet.MimeBodyPart()
                parte.dataHandler = javax.activation.DataHandler(SorgenteFile(file))
                parte.fileName = MimeUtility.encodeText(file.name, "UTF-8", null)
                parte.disposition = Part.ATTACHMENT
                multipart.addBodyPart(parte)
            }

            msg.setContent(multipart)
        }

        msg.sentDate = Date()

        val transport = session.getTransport(if (useSsl) "smtps" else "smtp")
        try {
            transport.connect(smtpHost, smtpPort, user, password)
            transport.sendMessage(msg, msg.allRecipients)
        } finally {
            try { transport.close() } catch (_: Exception) {}
        }
    }

    /**
     * Sorgente dati per un file del telefono da allegare. Scritta a mano
     * perché la porta Android di JavaMail non porta con sé la lettura
     * dei file di sistema.
     */
    private class SorgenteFile(
        private val file: java.io.File
    ) : javax.activation.DataSource {

        override fun getInputStream(): java.io.InputStream = file.inputStream()

        override fun getOutputStream(): java.io.OutputStream =
            throw UnsupportedOperationException("sola lettura")

        override fun getName(): String = file.name

        override fun getContentType(): String {
            val ext = file.extension.lowercase()
            val dalSistema = try {
                android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            } catch (_: Throwable) { null }
            return dalSistema ?: when (ext) {
                "pdf" -> "application/pdf"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "txt" -> "text/plain"
                "csv" -> "text/csv"
                "zip" -> "application/zip"
                "doc" -> "application/msword"
                "docx" ->
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "xls" -> "application/vnd.ms-excel"
                "xlsx" ->
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                "ppt" -> "application/vnd.ms-powerpoint"
                "pptx" ->
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "mp3" -> "audio/mpeg"
                "mp4" -> "video/mp4"
                else -> "application/octet-stream"
            }
        }
    }

    // ---------- Helper ----------

    private fun moveToTrash(store: Store, source: Folder, msgs: Array<Message>) {
        if (msgs.isEmpty()) return
        val trash = findTrashFolder(store)
        if (trash != null && trash.fullName != source.fullName) {
            try { source.copyMessages(msgs, trash) } catch (_: Exception) {}
        }
        for (m in msgs) m.setFlag(Flags.Flag.DELETED, true)
    }

    /**
     * Cerca il Cestino reale: i nomi variano per maiuscole e alcuni server
     * espongono doppioni vuoti di sistema, quindi tra i candidati scegliamo
     * quello che contiene piu messaggi.
     */
    private fun findTrashFolder(store: Store): Folder? {
        val candidates = ArrayList<Folder>()
        try {
            for (f in store.defaultFolder.list("*")) {
                try {
                    if ((f.type and Folder.HOLDS_MESSAGES) == 0) continue
                    val lower = f.fullName.lowercase()
                    if (TRASH_HINTS.any { lower.contains(it) }) candidates.add(f)
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        if (candidates.isNotEmpty()) {
            return candidates.maxByOrNull { f ->
                try { f.messageCount } catch (_: Exception) { -1 }
            }
        }
        return findFolder(store, TRASH_CANDIDATES)
    }

    private fun findFolder(store: Store, candidates: List<String>): Folder? {
        for (name in candidates) {
            try {
                val f = store.getFolder(name)
                if (f.exists()) return f
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun formatFrom(msg: Message): String {
        val froms = msg.from ?: return "(mittente sconosciuto)"
        return addressLabel(froms.firstOrNull()) ?: "(mittente sconosciuto)"
    }

    private fun formatRecipient(msg: Message): String {
        val to = try { msg.getRecipients(Message.RecipientType.TO) } catch (_: Exception) { null }
        return addressLabel(to?.firstOrNull()) ?: "(destinatario sconosciuto)"
    }

    /**
     * Legge gli esiti di SPF, DKIM e DMARC lasciati dal server e confronta
     * nome visualizzato, indirizzo reale e link del messaggio.
     */
    private fun checkSender(msg: Message, html: String): SenderCheck {
        val motivi = ArrayList<String>()
        var sospetto = false
        var verificato = false

        val intestazioni = buildString {
            for (nome in listOf("Authentication-Results", "ARC-Authentication-Results", "Received-SPF")) {
                try {
                    msg.getHeader(nome)?.forEach { append(it.lowercase()).append(' ') }
                } catch (_: Exception) {
                }
            }
        }

        val dmarcPass = intestazioni.contains("dmarc=pass")
        val dmarcFail = intestazioni.contains("dmarc=fail")
        val spfPass = intestazioni.contains("spf=pass")
        val spfFail = intestazioni.contains("spf=fail") || intestazioni.contains("spf=softfail")
        val dkimPass = intestazioni.contains("dkim=pass")
        val dkimFail = intestazioni.contains("dkim=fail")

        if (dmarcFail) {
            sospetto = true
            motivi.add("Il dominio non ha superato il controllo DMARC: il mittente potrebbe essere falsificato.")
        }
        if (spfFail) {
            sospetto = true
            motivi.add("Controllo SPF non superato: il server che ha spedito non risulta autorizzato per quel dominio.")
        }
        if (dkimFail) {
            sospetto = true
            motivi.add("Firma DKIM non valida: il messaggio potrebbe essere stato alterato.")
        }
        if (!sospetto && (dmarcPass || (spfPass && dkimPass))) {
            verificato = true
            motivi.add("Verifiche superate: " + listOfNotNull(
                if (spfPass) "SPF" else null,
                if (dkimPass) "DKIM" else null,
                if (dmarcPass) "DMARC" else null
            ).joinToString(", ") + ".")
        }

        // Nome visualizzato che contiene un indirizzo diverso da quello vero
        val vero = fromRawAddress(msg).lowercase()
        val mostrato = try {
            (msg.from?.firstOrNull() as? InternetAddress)?.personal?.lowercase() ?: ""
        } catch (_: Exception) { "" }

        if (mostrato.contains("@") && vero.isNotBlank()) {
            val dominioMostrato = mostrato.substringAfterLast('@').trim(' ', '>', '"', ')')
            val dominioVero = vero.substringAfterLast('@')
            if (dominioMostrato.isNotBlank() && dominioMostrato != dominioVero) {
                sospetto = true
                verificato = false
                motivi.add("Il nome mostra \"$dominioMostrato\" ma l'indirizzo reale è $vero.")
            }
        }

        // Marchio noto imitato da un dominio che non c'entra niente
        if (vero.isNotBlank()) {
            val esito = com.niko.liberomail.data.BrandCheck.check(vero, fromRawAddress(msg))
            if (esito.marchioImitato != null) {
                sospetto = true
                verificato = false
                motivi.add(
                    "L'indirizzo richiama \"${esito.marchioImitato}\" ma scrive da " +
                        "${esito.dominio}, che non è un dominio di quel marchio."
                )
            } else if (esito.nomeGenerato) {
                motivi.add(
                    "La parte prima della chiocciola sembra generata a macchina: " +
                        "tipico degli invii in massa dallo stesso dominio."
                )
            }
        }

        // Risposta diretta verso un dominio diverso
        val rispondiA = try {
            (msg.replyTo?.firstOrNull() as? InternetAddress)?.address?.lowercase() ?: ""
        } catch (_: Exception) { "" }
        if (rispondiA.isNotBlank() && vero.isNotBlank()) {
            val d1 = rispondiA.substringAfterLast('@')
            val d2 = vero.substringAfterLast('@')
            if (d1 != d2) {
                motivi.add("Le risposte andrebbero a $rispondiA, dominio diverso dal mittente.")
            }
        }

        // Link il cui testo mostra un sito diverso dalla destinazione
        val ingannevoli = linkIngannevoli(html)
        if (ingannevoli.isNotEmpty()) {
            sospetto = true
            verificato = false
            motivi.add("Alcuni link mostrano un indirizzo diverso da dove portano davvero: " +
                ingannevoli.take(2).joinToString("; ") + ".")
        }

        val livello = when {
            sospetto -> SenderCheck.Level.SUSPICIOUS
            verificato -> SenderCheck.Level.VERIFIED
            else -> SenderCheck.Level.UNKNOWN
        }
        if (motivi.isEmpty()) {
            motivi.add("Il server non ha lasciato esiti di verifica per questo messaggio.")
        }
        return SenderCheck(livello, motivi)
    }

    /** Link in cui il testo visibile e' un sito diverso da quello di destinazione. */
    private fun linkIngannevoli(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        val risultato = ArrayList<String>()
        try {
            val regex = Regex(
                "<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            for (m in regex.findAll(html.take(200_000))) {
                val href = m.groupValues[1].trim()
                val testo = m.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                if (!testo.contains('.') || testo.contains(' ')) continue
                if (!href.startsWith("http", true)) continue

                val dominioTesto = dominioDa(testo) ?: continue
                val dominioHref = dominioDa(href) ?: continue
                if (dominioTesto != dominioHref) {
                    risultato.add("\"$dominioTesto\" porta a $dominioHref")
                    if (risultato.size >= 3) break
                }
            }
        } catch (_: Exception) {
        } catch (_: OutOfMemoryError) {
        }
        return risultato
    }

    /** Dominio di secondo livello di un indirizzo web, per confronti semplici. */
    private fun dominioDa(valore: String): String? {
        return try {
            var v = valore.trim().lowercase()
            v = v.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            v = v.substringBefore('/').substringBefore('?').substringBefore(':')
            if (!v.contains('.')) return null
            val parti = v.split('.')
            if (parti.size < 2) null else parti.takeLast(2).joinToString(".")
        } catch (_: Exception) {
            null
        }
    }

    /** Tutti gli indirizzi di un campo (A: o Cc:), separati da virgola. */
    private fun addressList(msg: Message, type: Message.RecipientType): String {
        return try {
            (msg.getRecipients(type) ?: return "")
                .mapNotNull { (it as? InternetAddress)?.address }
                .joinToString(", ")
        } catch (_: Exception) {
            ""
        }
    }

    private fun rawRecipient(msg: Message): String {
        val to = try { msg.getRecipients(Message.RecipientType.TO) } catch (_: Exception) { null }
        val a = to?.firstOrNull() ?: return ""
        return if (a is InternetAddress) a.address ?: "" else a.toString()
    }

    private fun fromRawAddress(msg: Message): String {
        val a = (msg.from ?: return "").firstOrNull() ?: return ""
        return if (a is InternetAddress) a.address ?: "" else a.toString()
    }

    private fun addressLabel(addr: javax.mail.Address?): String? {
        if (addr == null) return null
        return if (addr is InternetAddress) {
            addr.personal?.let { decode(it) } ?: addr.address
        } else {
            decode(addr.toString())
        }
    }

    private fun decode(value: String?): String? {
        if (value == null) return null
        return try { MimeUtility.decodeText(value) } catch (_: Exception) { value }
    }

    /**
     * Prepara il corpo da mostrare. Le immagini incorporate vengono convertite
     * in testo e finiscono dentro la pagina: su messaggi molto pesanti questo
     * esauriva la memoria e bloccava l'app, quindi qui ci sono dei limiti.
     */
    private fun extractRenderableBody(part: Part, messageSize: Int = -1): Pair<String, Boolean> {
        val (rawText, isHtml) = findBody(part)
        if (rawText.isBlank()) return "(messaggio senza testo)" to false

        var text = rawText
        var troncato = false
        if (text.length > MAX_BODY_CHARS) {
            text = text.substring(0, MAX_BODY_CHARS)
            troncato = true
        }

        var html = if (isHtml) text
        else "<pre style=\"white-space:pre-wrap;word-wrap:break-word\">${escapeHtml(text)}</pre>"

        // Le immagini si incorporano solo se il messaggio non e' enorme e solo
        // finche' restano entro il tetto complessivo.
        val tropoGrande = messageSize in 1 until Int.MAX_VALUE && messageSize > MAX_MESSAGE_FOR_IMAGES
        var immaginiSaltate = 0

        if (!tropoGrande && html.contains("cid:", ignoreCase = true)) {
            val cidImages = HashMap<String, String>()
            immaginiSaltate = collectInlineImages(part, cidImages)
            try {
                for ((cid, dataUri) in cidImages) {
                    if (!html.contains("cid:$cid", ignoreCase = true)) continue
                    html = html.replace("cid:$cid", dataUri, ignoreCase = true)
                }
            } catch (_: OutOfMemoryError) {
                // Meglio il messaggio senza immagini che l'app che si chiude
                immaginiSaltate += cidImages.size
            }
        } else if (tropoGrande) {
            immaginiSaltate = -1
        }

        val avvisi = buildList {
            if (troncato) add("Messaggio molto lungo: ne vedi la prima parte.")
            if (immaginiSaltate == -1) add("Messaggio molto pesante: immagini non caricate.")
            else if (immaginiSaltate > 0) add("$immaginiSaltate immagini troppo pesanti non caricate.")
        }

        if (avvisi.isNotEmpty()) {
            val nota = avvisi.joinToString(" ")
            html = "<div style=\"background:#FFF3CD;color:#664D03;padding:10px;" +
                "border-radius:8px;margin-bottom:12px;font-size:13px\">" +
                escapeHtml(nota) + "</div>" + html
        }

        return html to true
    }

    private fun findBody(part: Part): Pair<String, Boolean> {
        try {
            if (part.isMimeType("text/plain")) return readText(part) to false
            if (part.isMimeType("text/html")) return readText(part) to true
            if (part.isMimeType("multipart/*")) {
                val mp = part.content as? Multipart ?: return "" to false
                var htmlFallback: String? = null
                var plainFallback: String? = null
                for (i in 0 until mp.count) {
                    val bp = mp.getBodyPart(i)
                    val disp = bp.disposition
                    if (disp != null && disp.equals(Part.ATTACHMENT, true)) continue
                    val (t, isHtml) = findBody(bp)
                    if (t.isBlank()) continue
                    if (isHtml && htmlFallback == null) htmlFallback = t
                    if (!isHtml && plainFallback == null) plainFallback = t
                }
                if (htmlFallback != null) return htmlFallback to true
                if (plainFallback != null) return plainFallback to false
            }
        } catch (_: Exception) {
        } catch (_: OutOfMemoryError) {
        }
        return "" to false
    }

    /** Legge una parte di testo fermandosi al tetto, per non riempire la memoria. */
    private fun readText(part: Part): String {
        return try {
            val content = part.content
            val s = content?.toString() ?: ""
            if (s.length > MAX_BODY_CHARS) s.substring(0, MAX_BODY_CHARS) else s
        } catch (_: Exception) {
            ""
        } catch (_: OutOfMemoryError) {
            ""
        }
    }

    /**
     * Raccoglie le immagini incorporate. Restituisce quante ne ha saltate
     * perche' troppo pesanti o perche' si e' raggiunto il tetto complessivo.
     */
    private fun collectInlineImages(part: Part, out: HashMap<String, String>): Int {
        var saltate = 0
        var totale = 0L

        fun scan(p: Part) {
            try {
                if (p.isMimeType("multipart/*")) {
                    val mp = p.content as? Multipart ?: return
                    for (i in 0 until mp.count) scan(mp.getBodyPart(i))
                    return
                }
                val contentType = p.contentType?.lowercase() ?: ""
                if (!contentType.startsWith("image/")) return

                val cidHeader = p.getHeader("Content-ID")?.firstOrNull()
                    ?: p.getHeader("Content-Id")?.firstOrNull() ?: return

                val size = try { p.size } catch (_: Exception) { -1 }
                if (size > MAX_INLINE_IMAGE || totale > MAX_INLINE_TOTAL) {
                    saltate++
                    return
                }

                val cid = cidHeader.trim().removePrefix("<").removeSuffix(">")
                val mime = contentType.substringBefore(';').trim()
                val bytes = p.inputStream.use { it.readBytes() }

                if (bytes.size > MAX_INLINE_IMAGE || totale + bytes.size > MAX_INLINE_TOTAL) {
                    saltate++
                    return
                }
                totale += bytes.size
                out[cid] = "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            } catch (_: Exception) {
                saltate++
            } catch (_: OutOfMemoryError) {
                saltate++
            }
        }

        scan(part)
        return saltate
    }

    private fun escapeHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    companion object {
        /** Parole che indicano una ricevuta o un pagamento. */
        private val PAROLE_SPESA = listOf(
            "ricevuta", "fattura", "pagamento", "abbonamento", "rinnovo",
            "addebito", "bolletta", "scadenza", "invoice", "receipt",
            "payment", "subscription", "renewal", "order confirmation",
            "conferma ordine", "ti sei abbonato", "importo"
        )

        /** Oltre questa lunghezza il testo viene troncato. */
        private const val MAX_BODY_CHARS = 600_000

        /** Immagine incorporata piu grande che accettiamo (circa 1,5 MB). */
        private const val MAX_INLINE_IMAGE = 1_500_000

        /** Tetto complessivo delle immagini incorporate in un messaggio. */
        private const val MAX_INLINE_TOTAL = 4_000_000L

        /** Oltre questa dimensione il messaggio si apre senza immagini. */
        private const val MAX_MESSAGE_FOR_IMAGES = 12_000_000

        private val TRASH_CANDIDATES = listOf(
            "Cestino", "Trash", "INBOX.Trash", "Deleted", "Posta eliminata", "Deleted Messages"
        )

        // Libero usa "outbox" per la posta inviata, non "sent"
        private val SENT_HINTS = listOf("sent", "inviat", "outbox", "gesendet", "enviad")

        private val TRASH_HINTS = listOf("trash", "cestino", "eliminat", "deleted")

        private val KNOWN_FOLDERS = listOf(
            "INBOX",
            "Posta inviata", "Posta Inviata", "Sent", "Sent Messages", "Sent Items",
            "INBOX.Sent", "INBOX.Posta inviata", "Inviata", "Inviate",
            "Bozze", "Drafts", "INBOX.Drafts",
            "Cestino", "Trash", "INBOX.Trash", "Posta eliminata",
            "Spam", "Junk", "Posta indesiderata", "INBOX.Spam"
        )
    }
}
