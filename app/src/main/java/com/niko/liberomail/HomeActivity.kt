package com.niko.liberomail

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.EditText
import android.widget.GridLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.DailyQuip
import com.niko.liberomail.data.UserProfile
import com.niko.liberomail.databinding.ActivityHomeBinding
import com.niko.liberomail.databinding.ItemHomeTileBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.work.MailCheckWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Schermata iniziale: saluto personalizzato, riquadri grandi e barra in basso.
 * All'apertura la busta della schermata di avvio lascia il posto al saluto,
 * poi compaiono in sequenza la frase del giorno e i riquadri.
 */
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var store: CredentialStore
    private var nonLette = -1

    private val addAccountLauncher =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { refreshAccount(); buildTiles(animate = false); loadUnread() }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Va installata prima di tutto: tiene a schermo la busta animata
        // finche' l'app non e' pronta, poi la fa uscire in dissolvenza.
        val splash = installSplashScreen()
        splash.setOnExitAnimationListener { provider ->
            provider.view.animate()
                .alpha(0f)
                .scaleX(1.15f)
                .scaleY(1.15f)
                .setDuration(300)
                .withEndAction { provider.remove() }
                .start()
        }

        super.onCreate(savedInstanceState)
        store = CredentialStore(this)

        if (!store.isLoggedIn) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.accountBar.setOnClickListener { showAccountMenu() }
        binding.tvSwitch.setOnClickListener { showAccountMenu() }
        binding.btnProfile.setOnClickListener { showAccountMenu() }
        binding.btnMenu.setOnClickListener { showAccountMenu() }
        binding.btnBell.setOnClickListener {
            startActivity(Intent(this, InboxActivity::class.java))
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_rubrica -> startActivity(Intent(this, RubricaActivity::class.java))
                R.id.nav_domini -> startActivity(Intent(this, DomainsActivity::class.java))
                R.id.nav_account -> showAccountMenu()
                R.id.nav_guida -> startActivity(Intent(this, GuideActivity::class.java))
            }
            item.itemId == R.id.nav_home
        }

        MailCheckWorker.schedule(this)

        refreshAccount()
        buildTiles(animate = true)
        animateOpening()
        loadUnread()

        askNotificationPermission()

        if (!GuideActivity.wasSeen(this)) {
            startActivity(Intent(this, GuideActivity::class.java))
        } else if (UserProfile.shouldAsk(this)) {
            askName(primaVolta = true)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.bottomNav.menu.findItem(R.id.nav_home)?.isChecked = true
            refreshAccount()
            loadUnread()
        }
    }

    // ---------- Apertura animata ----------

    /** Saluto, frase del giorno e riquadri entrano uno dopo l'altro. */
    private fun animateOpening() {
        val mostraFrase = DailyQuip.shouldShow(this)

        binding.headerBar.alpha = 0f
        binding.headerBar.translationY = -30f
        binding.headerBar.animate()
            .alpha(1f).translationY(0f).setDuration(340).start()

        binding.accountBar.alpha = 0f
        binding.accountBar.translationY = -50f
        binding.accountBar.animate()
            .alpha(1f).translationY(0f).setStartDelay(120).setDuration(420).start()

        if (mostraFrase) {
            binding.tvQuip.text = DailyQuip.today()
            binding.quipCard.visibility = View.VISIBLE
            binding.quipCard.alpha = 0f
            binding.quipCard.translationY = 26f
            binding.quipCard.scaleX = 0.96f
            binding.quipCard.scaleY = 0.96f
            binding.quipCard.animate()
                .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(360).setDuration(460).start()

            binding.btnQuipClose.setOnClickListener {
                DailyQuip.hideForToday(this)
                hideQuip()
            }
            binding.btnQuipOff.setOnClickListener {
                DailyQuip.setEnabled(this, false)
                hideQuip()
                android.widget.Toast.makeText(
                    this,
                    "Frase del giorno disattivata. Puoi riattivarla dal menu Account.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        } else {
            binding.quipCard.visibility = View.GONE
        }

        binding.menuGrid.postDelayed({
            binding.menuGrid.layoutAnimation =
                AnimationUtils.loadLayoutAnimation(this, R.anim.layout_anim_pop)
            binding.menuGrid.scheduleLayoutAnimation()
        }, if (mostraFrase) 520L else 240L)
    }

    private fun hideQuip() {
        binding.quipCard.animate()
            .alpha(0f).translationY(-20f).setDuration(220)
            .withEndAction { binding.quipCard.visibility = View.GONE }
            .start()
    }

    private fun refreshAccount() {
        val a = store.active ?: return
        binding.tvGreeting.text = UserProfile.greeting(this)
        binding.tvAccount.text = a.email
        val nome = UserProfile.name(this)
        binding.accountAvatar.text =
            if (nome.isNotBlank()) nome.first().uppercaseChar().toString() else a.initial
    }

    // ---------- Permesso notifiche ----------

    private val permessoNotifiche =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { concesso ->
            if (!concesso) {
                android.widget.Toast.makeText(
                    this,
                    "Senza questo permesso l'app non può avvisarti delle email nuove. " +
                        "Puoi concederlo dal riquadro Notifiche.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }

    /**
     * Da Android 13 gli avvisi vanno autorizzati dall'utente: senza questo
     * permesso le notifiche delle email nuove non compaiono affatto.
     */
    private fun askNotificationPermission() {
        com.niko.liberomail.util.NotificationHelper.ensureChannel(this)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return

        val concesso = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (concesso) return

        if (NotificationPrompt.alreadyAsked(this)) return
        NotificationPrompt.markAsked(this)

        AlertDialog.Builder(this)
            .setTitle("Vuoi essere avvisato delle email nuove?")
            .setMessage(
                "Per mostrarti un avviso quando arriva un messaggio, Android chiede " +
                    "il tuo permesso. Senza, l'app controlla comunque la posta ma " +
                    "resta muta."
            )
            .setPositiveButton("Sì, avvisami") { _, _ ->
                permessoNotifiche.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            .setNegativeButton("Non ora", null)
            .show()
    }

    /** Ricorda se il permesso è già stato chiesto una volta. */
    private object NotificationPrompt {
        fun alreadyAsked(c: android.content.Context) =
            c.getSharedPreferences("notif_prompt", android.content.Context.MODE_PRIVATE)
                .getBoolean("asked", false)

        fun markAsked(c: android.content.Context) =
            c.getSharedPreferences("notif_prompt", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("asked", true).apply()
    }

    // ---------- Nome utente ----------

    private fun askName(primaVolta: Boolean) {
        val campo = EditText(this).apply {
            hint = "Il tuo nome"
            setText(UserProfile.name(this@HomeActivity))
            inputType = android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setPadding(50, 40, 50, 20)
        }
        AlertDialog.Builder(this)
            .setTitle(if (primaVolta) "Come ti chiami?" else "Cambia nome")
            .setMessage("Serve solo per il saluto all'apertura. Resta sul telefono.")
            .setView(campo)
            .setPositiveButton("Salva") { _, _ ->
                UserProfile.setName(this, campo.text?.toString().orEmpty())
                refreshAccount()
            }
            .setNegativeButton(if (primaVolta) "Non ora" else "Annulla") { _, _ ->
                UserProfile.markAsked(this)
            }
            .show()
    }

    // ---------- Riquadri ----------

    private data class Tile(
        val icon: Int,
        val label: String,
        val sub: String,
        val color: Int,
        val run: () -> Unit
    )

    private fun tiles(): List<Tile> = listOf(
        Tile(R.drawable.ic_inbox_big, "Posta", "Leggi i messaggi", R.color.libero_blue) {
            startActivity(Intent(this, InboxActivity::class.java))
        },
        Tile(R.drawable.ic_edit, "Scrivi", "Nuova email", R.color.blue_light) {
            startActivity(Intent(this, ComposeActivity::class.java))
        },
        Tile(R.drawable.ic_search, "Cerca", "Trova messaggi", R.color.libero_blue_dark) {
            startActivity(Intent(this, SearchActivity::class.java))
        },
        Tile(R.drawable.ic_waiting, "In attesa", "Senza risposta", R.color.accent_amber) {
            startActivity(Intent(this, WaitingActivity::class.java))
        },
        Tile(R.drawable.ic_attachment, "Allegati", "File e documenti", R.color.accent_olive) {
            startActivity(Intent(this, AttachmentsActivity::class.java))
        },
        Tile(R.drawable.ic_money, "Spese", "Costi ricorrenti", R.color.libero_blue) {
            startActivity(Intent(this, SubscriptionsActivity::class.java))
        },
        Tile(R.drawable.ic_newsletter, "Newsletter", "Iscrizioni", R.color.blue_light) {
            startActivity(Intent(this, NewslettersActivity::class.java))
        },
        Tile(R.drawable.ic_storage, "Spazio", "Quanto occupi", R.color.libero_blue_dark) {
            startActivity(Intent(this, StorageActivity::class.java))
        },
        Tile(R.drawable.ic_block, "Bloccati", "Blacklist", R.color.badge_red) {
            startActivity(Intent(this, BlacklistActivity::class.java))
        },
        Tile(R.drawable.ic_rule, "Regole", "Filtri e automazioni", R.color.accent_olive) {
            startActivity(Intent(this, RulesActivity::class.java))
        },
        Tile(R.drawable.ic_bell, "Notifiche", "Avvisi nuove email", R.color.accent_amber) {
            startActivity(Intent(this, NotificationsActivity::class.java))
        }
    )

    private fun buildTiles(animate: Boolean) {
        val grid = binding.menuGrid
        grid.removeAllViews()
        grid.columnCount = 3

        val margine = dp(5)
        val altezza = dp(118)

        for (t in tiles()) {
            val tile = ItemHomeTileBinding.inflate(layoutInflater, grid, false)
            tile.tileLabel.text = t.label
            tile.tileBadge.text = t.sub
            tile.tileIcon.setImageResource(t.icon)
            tile.tileIcon.backgroundTintList = ContextCompat.getColorStateList(this, t.color)
            tile.tileIcon.imageTintList =
                ContextCompat.getColorStateList(this, R.color.white)
            tile.tileCard.setOnClickListener { t.run() }
            tile.tileCard.stateListAnimator =
                android.animation.AnimatorInflater.loadStateListAnimator(
                    this, R.animator.press_scale
                )

            val lp = GridLayout.LayoutParams().apply {
                width = 0
                height = altezza
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f)
                setMargins(margine, margine, margine, margine)
            }
            tile.root.layoutParams = lp
            tile.root.tag = t.label
            grid.addView(tile.root)
        }

        if (animate) {
            grid.layoutAnimation =
                AnimationUtils.loadLayoutAnimation(this, R.anim.layout_anim_pop)
            grid.scheduleLayoutAnimation()
        }
        applyUnreadBadge()
    }

    /** Numero di email da leggere sul riquadro Posta e sulla campanella. */
    private fun loadUnread() {
        lifecycleScope.launch {
            val count = runCatching {
                withContext(Dispatchers.IO) {
                    MailClient(
                        store.imapHost, store.imapPort, store.email, store.password,
                        store.smtpHost, store.smtpPort
                    ).listFolders().firstOrNull { it.isInbox }?.unread ?: -1
                }
            }.getOrDefault(-1)

            nonLette = count
            applyUnreadBadge()
        }
    }

    private fun applyUnreadBadge() {
        if (!::binding.isInitialized) return
        val testo = when {
            nonLette <= 0 -> null
            nonLette > 99 -> "99+"
            else -> nonLette.toString()
        }

        binding.bellBadge.text = testo ?: ""
        binding.bellBadge.visibility = if (testo == null) View.GONE else View.VISIBLE

        val card = binding.menuGrid.findViewWithTag<View>("Posta") ?: return
        val badge = card.findViewById<android.widget.TextView>(R.id.tileBadgeCount)
        val sub = card.findViewById<android.widget.TextView>(R.id.tileBadge)
        badge.text = testo ?: ""
        badge.visibility = if (testo == null) View.GONE else View.VISIBLE
        sub.text = when {
            nonLette < 0 -> "Leggi i messaggi"
            nonLette == 0 -> "Tutto letto"
            nonLette == 1 -> "1 da leggere"
            else -> "$nonLette da leggere"
        }
    }

    // ---------- Account ----------

    private fun showAccountMenu() {
        val list = store.accounts()
        val labels = list.map {
            if (it.id == store.active?.id) "● ${it.email}" else "○ ${it.email}"
        }.toMutableList()
        labels.add("+ Aggiungi un account")
        labels.add("Cambia il nome del saluto")
        labels.add(
            if (DailyQuip.isEnabled(this)) "Disattiva la frase del giorno"
            else "Attiva la frase del giorno"
        )
        labels.add("Mittenti bloccati")
        labels.add("Stato delle notifiche")
        if (list.size > 1) labels.add("Rimuovi l'account attivo")

        AlertDialog.Builder(this)
            .setTitle("Account e impostazioni")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < list.size -> switchTo(list[which].id)
                    labels[which].startsWith("+") -> addAccount()
                    labels[which] == "Cambia il nome del saluto" -> askName(primaVolta = false)
                    labels[which].endsWith("la frase del giorno") -> {
                        val nuovo = !DailyQuip.isEnabled(this)
                        DailyQuip.setEnabled(this, nuovo)
                        if (nuovo) animateOpening() else hideQuip()
                        android.widget.Toast.makeText(
                            this,
                            if (nuovo) "Frase del giorno attivata"
                            else "Frase del giorno disattivata",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    labels[which] == "Mittenti bloccati" ->
                        startActivity(Intent(this, BlacklistActivity::class.java))
                    labels[which] == "Stato delle notifiche" ->
                        startActivity(Intent(this, NotificationsActivity::class.java))
                    else -> confirmRemoveActive()
                }
            }
            .setNegativeButton("Chiudi", null)
            .show()
    }

    private fun switchTo(id: String) {
        if (id == store.active?.id) return
        runCatching {
            MailClient(
                store.imapHost, store.imapPort, store.email, store.password,
                store.smtpHost, store.smtpPort
            ).disconnect()
        }
        store.setActive(id)
        refreshAccount()
        loadUnread()
    }

    private fun addAccount() {
        addAccountLauncher.launch(Intent(this, LoginActivity::class.java).apply {
            putExtra(LoginActivity.EXTRA_ADD_ACCOUNT, true)
        })
    }

    private fun confirmRemoveActive() {
        val a = store.active ?: return
        AlertDialog.Builder(this)
            .setTitle("Rimuovere ${a.email}?")
            .setMessage("L'account verrà tolto dall'app. I messaggi sul server non vengono toccati.")
            .setPositiveButton("Rimuovi") { _, _ ->
                runCatching {
                    MailClient(
                        store.imapHost, store.imapPort, store.email, store.password,
                        store.smtpHost, store.smtpPort
                    ).disconnect()
                }
                store.removeAccount(a.id)
                if (!store.isLoggedIn) {
                    startActivity(Intent(this, LoginActivity::class.java))
                    finish()
                } else {
                    refreshAccount()
                    loadUnread()
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
