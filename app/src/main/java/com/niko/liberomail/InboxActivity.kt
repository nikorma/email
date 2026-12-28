package com.niko.liberomail

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.animation.AnimationUtils
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.data.MailFolder
import com.niko.liberomail.data.ForwardLog
import com.niko.liberomail.data.Rules
import com.niko.liberomail.data.SortOrder
import com.niko.liberomail.databinding.ActivityInboxBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.ui.InboxAdapter
import com.niko.liberomail.util.NotificationHelper
import com.niko.liberomail.work.MailCheckWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class InboxActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInboxBinding
    private lateinit var store: CredentialStore
    private lateinit var adapter: InboxAdapter

    private var currentFolder = MailFolder.INBOX
    private var currentSort = SortOrder.DATE_DESC
    private var onlyUnread = false
    private var currentLimit = 60
    private var folders: List<MailFolder> = emptyList()
    private val fullList = mutableListOf<EmailMessage>()
    private var selectionCount = 0

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun client(): MailClient {
        val c = MailClient(store.imapHost, store.imapPort, store.email, store.password,
            store.smtpHost, store.smtpPort)
        val log = ForwardLog(this)
        val account = store.email
        c.alreadyForwarded = { uid -> log.wasForwarded(account, uid) }
        c.onForwarded = { uid -> log.markForwarded(account, uid) }
        return c
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInboxBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        store = CredentialStore(this)
        if (!store.isLoggedIn) { goToLogin(); return }

        adapter = InboxAdapter(
            onOpen = { email -> openMessage(email) },
            onSelectionChanged = { count -> onSelectionChanged(count) },
            onSenderClick = { email -> showSenderSheet(email) }
        )
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.swipeRefresh.setOnRefreshListener { loadMail(showSpinner = false) }
        binding.fabCompose.setOnClickListener {
            startActivity(Intent(this, ComposeActivity::class.java))
        }

        NotificationHelper.ensureChannel(this)
        requestNotificationPermissionIfNeeded()
        MailCheckWorker.schedule(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (adapter.selectionMode) adapter.exitSelection() else finish()
            }
        })

        binding.toolbar.setNavigationIcon(R.drawable.ic_arrow_back)
        binding.toolbar.setNavigationOnClickListener { goToHome() }

        updateTitle()
        buildQuickActions() // pulsanti rapidi animati
        buildChips()        // mostra subito una barra provvisoria
        loadFolders()       // poi la riempie con le cartelle reali
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized && !adapter.selectionMode) {
            loadMail(showSpinner = fullList.isEmpty())
        }
    }

    // ---------- Barra delle cartelle ----------

    private fun loadFolders() {
        lifecycleScope.launch {
            val list = runCatching {
                withContext(Dispatchers.IO) { client().listFolders() }
            }.getOrNull() ?: return@launch

            folders = list
            // Allinea la cartella corrente a quella reale del server
            val match = list.firstOrNull { it.fullName.equals(currentFolder.fullName, true) }
            if (match != null) currentFolder = match
            buildChips()
        }
    }

    /** Cartelle mostrate come pulsanti: in arrivo, inviata, cestino, spam, + "Altre". */
    private fun quickFolders(): List<MailFolder> {
        if (folders.isEmpty()) return listOf(MailFolder.INBOX)

        val inbox = folders.firstOrNull { it.isInbox } ?: MailFolder.INBOX

        // Alcuni server espongono doppioni vuoti di sistema (es. __liberosms/sent):
        // tra cartelle con lo stesso ruolo scegliamo quella che contiene i messaggi.
        fun bestOf(role: String) =
            folders.filter { it.displayName == role }.maxByOrNull { it.total }

        val sent = folders.filter { it.isSent }.maxByOrNull { it.total }
        val drafts = bestOf("Bozze")
        val trash = bestOf("Cestino")
        val spam = bestOf("Posta indesiderata")

        return listOfNotNull(inbox, sent, drafts, trash, spam)
    }

    private fun buildChips() {
        val row = binding.chipRow
        row.removeAllViews()

        for (f in quickFolders()) {
            row.addView(makeChip(f.labelWithCount(), f.fullName.equals(currentFolder.fullName, true)) {
                selectFolder(f)
            })
        }

        if (folders.size > quickFolders().size) {
            row.addView(makeChip("Altre cartelle…", false) { showFolderPicker() })
        }

        row.layoutAnimation =
            AnimationUtils.loadLayoutAnimation(this, R.anim.layout_anim_pop)
        row.scheduleLayoutAnimation()
    }

    /** Pulsanti circolari animati: scrivi, newsletter, domini, spazio, regole. */
    private fun buildQuickActions() {
        val row = binding.quickRow
        row.removeAllViews()

        data class Action(val icon: Int, val label: String, val run: () -> Unit)

        val actions = listOf(
            Action(R.drawable.ic_newsletter, "Newsletter") {
                startActivity(Intent(this, NewslettersActivity::class.java).apply {
                    putExtra(NewslettersActivity.EXTRA_FOLDER, currentFolder.fullName)
                    putExtra(NewslettersActivity.EXTRA_LIMIT, maxOf(currentLimit, 200))
                })
            },
            Action(R.drawable.ic_storage, "Spazio") {
                startActivity(Intent(this, StorageActivity::class.java).apply {
                    putExtra(StorageActivity.EXTRA_FOLDER, currentFolder.fullName)
                    putExtra(StorageActivity.EXTRA_IS_SENT, currentFolder.isSent)
                })
            },
            Action(R.drawable.ic_domain, "Domini") {
                startActivity(Intent(this, DomainsActivity::class.java).apply {
                    putExtra(DomainsActivity.EXTRA_FOLDER, currentFolder.fullName)
                    putExtra(DomainsActivity.EXTRA_IS_SENT, currentFolder.isSent)
                    putExtra(DomainsActivity.EXTRA_LIMIT, maxOf(currentLimit, 200))
                })
            },
            Action(R.drawable.ic_rule, "Regole") {
                startActivity(Intent(this, RulesActivity::class.java))
            },
            Action(R.drawable.ic_sort, "Ordina") { showSortDialog() }
        )

        for (a in actions) row.addView(makeQuickAction(a.icon, a.label, a.run))

        row.layoutAnimation =
            AnimationUtils.loadLayoutAnimation(this, R.anim.layout_anim_pop)
        row.scheduleLayoutAnimation()
    }

    private fun makeQuickAction(iconRes: Int, label: String, onClick: () -> Unit): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            stateListAnimator = android.animation.AnimatorInflater.loadStateListAnimator(
                context, R.animator.press_scale
            )
            setOnClickListener { onClick() }
        }

        val icon = ImageView(this).apply {
            setImageResource(iconRes)
            setBackgroundResource(R.drawable.quick_circle)
            imageTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.white)
            )
            val p = dp(12)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }

        val text = TextView(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(4)
            layoutParams = lp
        }

        container.addView(icon)
        container.addView(text)

        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(14)
        container.layoutParams = lp
        return container
    }

    private fun makeChip(text: String, selected: Boolean, onClick: () -> Unit): TextView {
        val chip = TextView(this).apply {
            this.text = text
            isSelected = selected
            setBackgroundResource(R.drawable.chip_bg)
            setTextColor(ContextCompat.getColorStateList(context, R.color.chip_text_state))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { onClick() }
        }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(8)
        chip.layoutParams = lp
        return chip
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun selectFolder(f: MailFolder) {
        if (f.fullName.equals(currentFolder.fullName, true)) return
        currentFolder = f
        currentLimit = 60
        onlyUnread = false
        adapter.exitSelection()
        fullList.clear()
        updateTitle()
        buildChips()
        loadMail(showSpinner = true)
    }

    private fun showFolderPicker() {
        if (folders.isEmpty()) {
            loadFolders()
            return
        }
        val names = folders.map { it.labelWithCount() }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tutte le cartelle")
            .setItems(names) { _, which -> selectFolder(folders[which]) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    // ---------- Messaggi ----------

    private fun loadMail(showSpinner: Boolean) {
        if (showSpinner) binding.progress.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val rules = Rules.effective(this@InboxActivity)
                    val filtro = com.niko.liberomail.data.SuspectFilter(this@InboxActivity)
                    val c = client()
                    if (filtro.anyEnabled) {
                        c.suspectCheck = { display, address ->
                            filtro.shouldTrash(display, address)
                        }
                    }
                    c.fetchMessages(
                        currentFolder.fullName, currentFolder.isSent,
                        limit = currentLimit, rules = rules
                    )
                }
            }
            binding.progress.visibility = View.GONE
            binding.swipeRefresh.isRefreshing = false

            result.onSuccess { list ->
                fullList.clear()
                fullList.addAll(list)
                applySortAndSubmit()
                updateTitle()

                if (currentFolder.isInbox && list.isNotEmpty()) {
                    val maxUid = list.maxOf { it.uid }
                    if (maxUid > store.lastNotifiedUid) store.lastNotifiedUid = maxUid
                }
            }.onFailure { e ->
                binding.tvEmpty.text = "Errore di caricamento: ${e.message ?: ""}"
                binding.tvEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun applySortAndSubmit() {
        val base = if (onlyUnread && !currentFolder.isSent) fullList.filter { !it.seen } else fullList
        val sorted = when (currentSort) {
            SortOrder.DATE_DESC -> base.sortedByDescending { it.dateMillis }
            SortOrder.DATE_ASC -> base.sortedBy { it.dateMillis }
            SortOrder.SENDER_AZ -> base.sortedBy { it.contact.lowercase() }
            SortOrder.UNREAD_FIRST ->
                base.sortedWith(compareBy<EmailMessage> { it.seen }.thenByDescending { it.dateMillis })
        }
        adapter.submit(sorted)
        if (sorted.isNotEmpty()) {
            binding.recycler.layoutAnimation = AnimationUtils.loadLayoutAnimation(
                this, R.anim.layout_anim_cascade
            )
            binding.recycler.scheduleLayoutAnimation()
        }

        binding.tvEmpty.text = when {
            onlyUnread && !currentFolder.isSent -> "Nessun messaggio non letto"
            currentFolder.isSent -> "Questa cartella è vuota.\nTocca \"Altre cartelle…\" per vedere\ndove il server tiene la posta inviata."
            else -> "Nessun messaggio"
        }
        binding.tvEmpty.visibility = if (sorted.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showSortDialog() {
        val options = SortOrder.values()
        val labels = options.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Ordina per")
            .setSingleChoiceItems(labels, options.indexOf(currentSort)) { dialog, which ->
                currentSort = options[which]
                applySortAndSubmit()
                dialog.dismiss()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun onSelectionChanged(count: Int) {
        selectionCount = count
        if (count > 0) {
            supportActionBar?.title = "$count selezionati"
            supportActionBar?.subtitle = null
            binding.toolbar.setNavigationIcon(R.drawable.ic_close)
            binding.toolbar.setNavigationOnClickListener { adapter.exitSelection() }
            binding.fabCompose.hide()
        } else {
            updateTitle()
            binding.toolbar.setNavigationIcon(R.drawable.ic_arrow_back)
            binding.toolbar.setNavigationOnClickListener { goToHome() }
            binding.fabCompose.show()
        }
        invalidateOptionsMenu()
    }

    private fun updateTitle() {
        supportActionBar?.title = currentFolder.displayName
        val unread = fullList.count { !it.seen }
        supportActionBar?.subtitle = when {
            currentFolder.isSent -> "${fullList.size} messaggi"
            unread == 0 -> "Nessuna da leggere · ${fullList.size} messaggi"
            unread == 1 -> "1 da leggere · ${fullList.size} messaggi"
            else -> "$unread da leggere · ${fullList.size} messaggi"
        }
    }

    private fun confirmDeleteSelected() {
        val uids = adapter.selectedUids()
        if (uids.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Eliminare ${uids.size} messaggi?")
            .setMessage("Verranno spostati nel Cestino.")
            .setPositiveButton("Elimina") { _, _ -> deleteSelected(uids) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun deleteSelected(uids: List<Long>) {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    client().deleteMessages(currentFolder.fullName, uids)
                }
            }
            binding.progress.visibility = View.GONE
            adapter.exitSelection()
            result.onSuccess { loadMail(showSpinner = true) }
                .onFailure { e ->
                    AlertDialog.Builder(this@InboxActivity)
                        .setMessage("Errore durante l'eliminazione: ${e.message ?: ""}")
                        .setPositiveButton("OK", null).show()
                }
        }
    }

    /** Pannello del mittente: indirizzo, copia e cosa farne. */
    private fun showSenderSheet(email: EmailMessage) {
        com.niko.liberomail.ui.SenderSheet.show(
            context = this,
            message = email,
            onDeleteThis = { deleteSelected(listOf(email.uid)) },
            onChanged = { loadMail(showSpinner = true) }
        )
    }

    /**
     * Blocca i mittenti dei messaggi selezionati: da quel momento la loro
     * posta finisce nel Cestino appena arriva.
     */
    private fun confirmBlacklistSelected() {
        val uids = adapter.selectedUids().toSet()
        if (uids.isEmpty()) return

        val indirizzi = fullList
            .filter { uids.contains(it.uid) }
            .map { it.address.ifBlank { it.contact } }
            .filter { it.isNotBlank() }
            .distinct()

        if (indirizzi.isEmpty()) {
            AlertDialog.Builder(this)
                .setMessage("Non sono riuscito a leggere gli indirizzi dei messaggi scelti.")
                .setPositiveButton("OK", null).show()
            return
        }

        val domini = indirizzi
            .map { it.substringAfterLast('@', "").trim().lowercase() }
            .filter { it.contains('.') }
            .distinct()

        val voci = mutableListOf<String>()
        val azioni = mutableListOf<() -> Unit>()

        voci.add("Blocca questi indirizzi ed elimina i messaggi")
        azioni.add { applyBlacklist(indirizzi, uids.toList(), domini = false) }

        voci.add("Blocca questi indirizzi, lascia i messaggi")
        azioni.add { applyBlacklist(indirizzi, emptyList(), domini = false) }

        val bloccabili = domini.filterNot {
            com.niko.liberomail.data.FreeMail.isFreeMail(it)
        }
        val gratuiti = domini.filter { com.niko.liberomail.data.FreeMail.isFreeMail(it) }

        if (bloccabili.isNotEmpty()) {
            val quali = bloccabili.take(3).joinToString(", ") { "@$it" } +
                if (bloccabili.size > 3) "…" else ""
            voci.add("Blocca tutto il dominio ($quali) ed elimina")
            azioni.add { applyBlacklist(bloccabili, uids.toList(), domini = true) }
        }

        if (gratuiti.isNotEmpty()) {
            voci.add("Filtro mittenti sospetti (per @${gratuiti.first()} e simili)")
            azioni.add {
                startActivity(Intent(this, SuspectsActivity::class.java))
            }
        }

        val elenco = indirizzi.take(6).joinToString("\n• ", prefix = "• ")
        val extra = if (indirizzi.size > 6) "\n… e altri ${indirizzi.size - 6}" else ""

        AlertDialog.Builder(this)
            .setTitle("Bloccare ${indirizzi.size} mittenti?")
            .setMessage(
                "$elenco$extra\n\nSe il mittente cambia ogni volta la parte prima " +
                    "della chiocciola ma il dominio resta lo stesso, conviene bloccare " +
                    "tutto il dominio. Se invece il dominio è di posta gratuita " +
                    "(outlook.com, gmail.com…) serve il filtro dei mittenti sospetti, " +
                    "perché da lì scrivono anche persone vere."
            )
            .setItems(voci.toTypedArray()) { _, which -> azioni[which]() }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun applyBlacklist(
        indirizzi: List<String>,
        daEliminare: List<Long>,
        domini: Boolean
    ) {
        val store = com.niko.liberomail.data.BlacklistStore(this)
        if (domini) indirizzi.forEach { store.addDomain(it) } else store.addAll(indirizzi)
        adapter.exitSelection()

        if (daEliminare.isEmpty()) {
            android.widget.Toast.makeText(
                this,
                if (domini) "${indirizzi.size} domini bloccati"
                else "${indirizzi.size} mittenti bloccati",
                android.widget.Toast.LENGTH_LONG
            ).show()
            loadMail(showSpinner = true)
            return
        }

        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    client().deleteMessages(currentFolder.fullName, daEliminare)
                }
            }.getOrDefault(false)
            binding.progress.visibility = View.GONE
            android.widget.Toast.makeText(
                this@InboxActivity,
                if (ok) "${indirizzi.size} ${if (domini) "domini" else "mittenti"} " +
                    "bloccati e messaggi cestinati"
                else "Blocco salvato, ma i messaggi non sono stati cestinati",
                android.widget.Toast.LENGTH_LONG
            ).show()
            loadMail(showSpinner = true)
        }
    }

    private fun openSearch() {
        startActivity(Intent(this, SearchActivity::class.java).apply {
            putExtra(SearchActivity.EXTRA_FOLDER, currentFolder.fullName)
            putExtra(SearchActivity.EXTRA_FOLDER_LABEL, currentFolder.displayName)
            putExtra(SearchActivity.EXTRA_IS_SENT, currentFolder.isSent)
        })
    }

    private fun openMessage(email: EmailMessage) {
        startActivity(Intent(this, MessageActivity::class.java).apply {
            putExtra(MessageActivity.EXTRA_UID, email.uid)
            putExtra(MessageActivity.EXTRA_FOLDER, currentFolder.fullName)
            putExtra(MessageActivity.EXTRA_IS_SENT, currentFolder.isSent)
        })
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (selectionCount > 0) {
            menuInflater.inflate(R.menu.menu_selection, menu)
        } else {
            menuInflater.inflate(R.menu.menu_inbox, menu)
            menu.findItem(R.id.action_filter_unread)?.isChecked = onlyUnread
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_search -> { openSearch(); true }
            R.id.action_folders -> { showFolderPicker(); true }
            R.id.action_sort -> { showSortDialog(); true }
            R.id.action_filter_unread -> {
                onlyUnread = !onlyUnread
                item.isChecked = onlyUnread
                applySortAndSubmit()
                true
            }
            R.id.action_refresh -> { loadFolders(); loadMail(showSpinner = true); true }
            R.id.action_load_more -> {
                currentLimit += 50
                loadMail(showSpinner = true)
                true
            }
            R.id.action_newsletters -> {
                startActivity(Intent(this, NewslettersActivity::class.java).apply {
                    putExtra(NewslettersActivity.EXTRA_FOLDER, currentFolder.fullName)
                    putExtra(NewslettersActivity.EXTRA_LIMIT, maxOf(currentLimit, 200))
                })
                true
            }
            R.id.action_domains -> {
                startActivity(Intent(this, DomainsActivity::class.java).apply {
                    putExtra(DomainsActivity.EXTRA_FOLDER, currentFolder.fullName)
                    putExtra(DomainsActivity.EXTRA_IS_SENT, currentFolder.isSent)
                    putExtra(DomainsActivity.EXTRA_LIMIT, maxOf(currentLimit, 200))
                })
                true
            }
            R.id.action_rules -> {
                startActivity(Intent(this, RulesActivity::class.java)); true
            }
            R.id.action_contacts -> {
                startActivity(Intent(this, RubricaActivity::class.java)); true
            }
            R.id.action_storage -> {
                startActivity(Intent(this, StorageActivity::class.java).apply {
                    putExtra(StorageActivity.EXTRA_FOLDER, currentFolder.fullName)
                    putExtra(StorageActivity.EXTRA_IS_SENT, currentFolder.isSent)
                })
                true
            }
            R.id.action_attachments -> {
                startActivity(Intent(this, AttachmentsActivity::class.java).apply {
                    putExtra(AttachmentsActivity.EXTRA_FOLDER, currentFolder.fullName)
                    putExtra(AttachmentsActivity.EXTRA_IS_SENT, currentFolder.isSent)
                })
                true
            }
            R.id.action_empty_trash -> { confirmEmpty("Cestino"); true }
            R.id.action_empty_spam -> { confirmEmpty("Posta indesiderata"); true }
            R.id.action_guide -> {
                startActivity(Intent(this, GuideActivity::class.java)); true
            }
            R.id.action_diag -> { showDiagnostics(); true }
            R.id.action_logout -> { logout(); true }
            R.id.action_select_all -> { adapter.selectAllVisible(); true }
            R.id.action_delete_selected -> { confirmDeleteSelected(); true }
            R.id.action_blacklist_selected -> { confirmBlacklistSelected(); true }
            R.id.action_blacklist -> {
                startActivity(Intent(this, BlacklistActivity::class.java)); true
            }
            R.id.action_suspects -> {
                startActivity(Intent(this, SuspectsActivity::class.java)); true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    /** Mostra i nomi tecnici delle cartelle sul server e quanti messaggi contengono. */
    /**
     * Svuota il Cestino o la Posta indesiderata. Tra piu cartelle con lo stesso
     * ruolo sceglie quella che contiene davvero i messaggi.
     */
    private fun confirmEmpty(role: String) {
        val target = folders.filter { it.displayName == role }.maxByOrNull { it.total }
        if (target == null) {
            // L'elenco cartelle non e' ancora pronto: lo carico e riprovo
            binding.progress.visibility = View.VISIBLE
            lifecycleScope.launch {
                val list = runCatching {
                    withContext(Dispatchers.IO) { client().listFolders() }
                }.getOrNull()
                binding.progress.visibility = View.GONE
                if (list.isNullOrEmpty()) {
                    AlertDialog.Builder(this@InboxActivity)
                        .setMessage("Non riesco a leggere le cartelle del server.")
                        .setPositiveButton("OK", null).show()
                    return@launch
                }
                folders = list
                buildChips()
                val found = list.filter { it.displayName == role }.maxByOrNull { it.total }
                if (found == null) {
                    AlertDialog.Builder(this@InboxActivity)
                        .setMessage("Nessuna cartella \"$role\" trovata su questo account.")
                        .setPositiveButton("OK", null).show()
                } else {
                    askEmpty(found)
                }
            }
            return
        }
        askEmpty(target)
    }

    private fun askEmpty(folder: MailFolder) {
        if (folder.total == 0) {
            AlertDialog.Builder(this)
                .setMessage("${folder.displayName} è già vuota.")
                .setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Svuotare ${folder.displayName}?")
            .setMessage(
                "Verranno cancellati definitivamente ${folder.total} messaggi.\n" +
                    "Questa operazione non si può annullare."
            )
            .setPositiveButton("Svuota") { _, _ -> doEmpty(folder) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun doEmpty(folder: MailFolder) {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { client().emptyFolder(folder.fullName) }
            }
            binding.progress.visibility = View.GONE

            result.onSuccess { n ->
                android.widget.Toast.makeText(
                    this@InboxActivity,
                    if (n > 0) "${folder.displayName}: $n messaggi cancellati"
                    else "${folder.displayName} era già vuota",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                loadFolders()
                if (currentFolder.fullName.equals(folder.fullName, true)) {
                    loadMail(showSpinner = true)
                }
            }.onFailure { e ->
                AlertDialog.Builder(this@InboxActivity)
                    .setMessage("Non è stato possibile svuotare la cartella: ${e.message ?: ""}")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun showDiagnostics() {
        binding.progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val list = runCatching {
                withContext(Dispatchers.IO) { client().listFolders() }
            }.getOrNull()
            binding.progress.visibility = View.GONE

            if (list.isNullOrEmpty()) {
                AlertDialog.Builder(this@InboxActivity)
                    .setMessage("Non è stato possibile leggere l'elenco delle cartelle.")
                    .setPositiveButton("OK", null).show()
                return@launch
            }
            folders = list
            buildChips()

            val text = list.joinToString("\n") { f ->
                val n = if (f.total >= 0) "${f.total} messaggi" else "conteggio non disponibile"
                "• ${f.fullName}\n   ${f.displayName} — $n"
            }
            AlertDialog.Builder(this@InboxActivity)
                .setTitle("Cartelle sul server")
                .setMessage(text)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun logout() {
        runCatching { client().disconnect() }
        val active = store.active
        if (active != null && store.accounts().size > 1) {
            // Con piu account esco solo da quello attivo
            store.removeAccount(active.id)
            goToHome()
        } else {
            MailCheckWorker.cancel(this)
            store.clear()
            goToLogin()
        }
    }

    private fun goToLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun goToHome() {
        startActivity(Intent(this, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
        })
        finish()
    }
}
