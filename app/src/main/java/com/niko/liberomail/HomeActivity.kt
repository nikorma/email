package com.niko.liberomail

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.GridLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.data.DailyQuip
import com.niko.liberomail.databinding.ActivityHomeBinding
import com.niko.liberomail.databinding.ItemHomeTileBinding
import com.niko.liberomail.mail.MailClient
import com.niko.liberomail.work.MailCheckWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Schermata iniziale: solo i pulsanti grandi del menu, con l'account
 * attivo in alto e la possibilità di passare da un account all'altro.
 */
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var store: CredentialStore

    private val addAccountLauncher =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { refreshAccount(); buildTiles(animate = false); loadUnread() }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Va installata prima di tutto: tiene a schermo la busta animata
        // finche' l'app non e' pronta, poi la fa uscire con una dissolvenza.
        val splash = installSplashScreen()
        splash.setOnExitAnimationListener { provider ->
            val vista = provider.view
            vista.animate()
                .alpha(0f)
                .scaleX(1.15f)
                .scaleY(1.15f)
                .setDuration(320)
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

        MailCheckWorker.schedule(this)

        refreshAccount()
        animateHeader()
        showQuip()
        buildTiles(animate = true)
        loadUnread()

        // Al primo avvio mostriamo la guida, una volta sola
        if (!GuideActivity.wasSeen(this)) {
            startActivity(Intent(this, GuideActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            refreshAccount()
            showQuip()
            loadUnread()
        }
    }

    private fun refreshAccount() {
        val a = store.active ?: return
        binding.tvAccount.text = a.email
        binding.accountAvatar.text = a.initial
        val n = store.accounts().size
        binding.tvAccountHint.text =
            if (n > 1) "$n account configurati · tocca per cambiare"
            else "Tocca per aggiungere un altro account"
    }

    /** La barra dell'account scende dall'alto all'apertura. */
    private fun animateHeader() {
        binding.accountBar.alpha = 0f
        binding.accountBar.translationY = -40f
        binding.accountBar.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(420)
            .start()
    }

    /** Frase del giorno: cambia a mezzanotte, si può nascondere o disattivare. */
    private fun showQuip() {
        if (!DailyQuip.shouldShow(this)) {
            binding.quipCard.visibility = View.GONE
            return
        }

        binding.tvQuip.text = DailyQuip.today()
        binding.quipCard.visibility = View.VISIBLE
        binding.quipCard.alpha = 0f
        binding.quipCard.translationY = -20f
        binding.quipCard.animate()
            .alpha(1f).translationY(0f).setDuration(380).start()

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
    }

    private fun hideQuip() {
        binding.quipCard.animate()
            .alpha(0f).translationY(-20f).setDuration(220)
            .withEndAction { binding.quipCard.visibility = View.GONE }
            .start()
    }

    // ---------- Riquadri del menu ----------

    private data class Tile(
        val icon: Int,
        val label: String,
        val color: Int,
        val run: () -> Unit
    )

    private fun tiles(): List<Tile> = listOf(
        Tile(R.drawable.ic_inbox_big, "Posta", R.color.libero_blue) {
            startActivity(Intent(this, InboxActivity::class.java))
        },
        Tile(R.drawable.ic_search, "Cerca", R.color.accent_clay) {
            startActivity(Intent(this, SearchActivity::class.java))
        },
        Tile(R.drawable.ic_edit, "Scrivi", R.color.accent_amber) {
            startActivity(Intent(this, ComposeActivity::class.java))
        },
        Tile(R.drawable.ic_newsletter, "Newsletter", R.color.accent_amber) {
            startActivity(Intent(this, NewslettersActivity::class.java))
        },
        Tile(R.drawable.ic_storage, "Spazio", R.color.accent_olive) {
            startActivity(Intent(this, StorageActivity::class.java))
        },
        Tile(R.drawable.ic_money, "Spese", R.color.accent_olive) {
            startActivity(Intent(this, SubscriptionsActivity::class.java))
        },
        Tile(R.drawable.ic_waiting, "In attesa", R.color.accent_clay) {
            startActivity(Intent(this, WaitingActivity::class.java))
        },
        Tile(R.drawable.ic_attachment, "Allegati", R.color.libero_blue) {
            startActivity(Intent(this, AttachmentsActivity::class.java))
        },
        Tile(R.drawable.ic_domain, "Domini", R.color.libero_blue_dark) {
            startActivity(Intent(this, DomainsActivity::class.java))
        },
        Tile(R.drawable.ic_rule, "Regole", R.color.accent_clay) {
            startActivity(Intent(this, RulesActivity::class.java))
        },
        Tile(R.drawable.ic_contacts, "Rubrica", R.color.accent_amber) {
            startActivity(Intent(this, RubricaActivity::class.java))
        },
        Tile(R.drawable.ic_account, "Account", R.color.accent_olive) {
            showAccountMenu()
        },
        Tile(R.drawable.ic_guide, "Guida", R.color.libero_blue_dark) {
            startActivity(Intent(this, GuideActivity::class.java))
        }
    )

    private fun buildTiles(animate: Boolean) {
        val grid = binding.menuGrid
        grid.removeAllViews()
        grid.columnCount = 2

        val spacing = dp(10)
        val tileHeight = dp(140)

        for (t in tiles()) {
            val tile = ItemHomeTileBinding.inflate(layoutInflater, grid, false)
            tile.tileLabel.text = t.label
            tile.tileIcon.setImageResource(t.icon)
            tile.tileIcon.backgroundTintList =
                androidx.core.content.ContextCompat.getColorStateList(this, t.color)
            tile.tileCard.setOnClickListener { t.run() }
            tile.tileCard.stateListAnimator =
                android.animation.AnimatorInflater.loadStateListAnimator(
                    this, R.animator.press_scale
                )

            val lp = GridLayout.LayoutParams().apply {
                width = 0
                height = tileHeight
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f)
                setMargins(spacing, spacing, spacing, spacing)
            }
            tile.root.layoutParams = lp
            tile.root.tag = t.label
            grid.addView(tile.root)
        }

        if (animate) {
            grid.layoutAnimation =
                AnimationUtils.loadLayoutAnimation(this, R.anim.layout_anim_cascade)
            grid.scheduleLayoutAnimation()
        }
    }

    /** Mostra sul riquadro "Posta" quante email ci sono da leggere. */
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

            if (count < 0) return@launch
            val card = binding.menuGrid.findViewWithTag<View>("Posta") ?: return@launch
            val badge = card.findViewById<android.widget.TextView>(R.id.tileBadge)
            badge.text = when (count) {
                0 -> "nessuna da leggere"
                1 -> "1 da leggere"
                else -> "$count da leggere"
            }
            badge.visibility = View.VISIBLE
        }
    }

    // ---------- Account ----------

    private fun showAccountMenu() {
        val list = store.accounts()
        val labels = list.map {
            if (it.id == store.active?.id) "● ${it.email}" else "○ ${it.email}"
        }.toMutableList()
        labels.add("+ Aggiungi un account")
        labels.add(
            if (DailyQuip.isEnabled(this)) "Disattiva la frase del giorno"
            else "Attiva la frase del giorno"
        )
        if (list.size > 1) labels.add("Rimuovi l'account attivo")

        AlertDialog.Builder(this)
            .setTitle("Account")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < list.size -> switchTo(list[which].id)
                    labels[which].startsWith("+") -> addAccount()
                    labels[which].endsWith("la frase del giorno") -> {
                        val nuovo = !DailyQuip.isEnabled(this)
                        DailyQuip.setEnabled(this, nuovo)
                        showQuip()
                        android.widget.Toast.makeText(
                            this,
                            if (nuovo) "Frase del giorno attivata"
                            else "Frase del giorno disattivata",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    else -> confirmRemoveActive()
                }
            }
            .setNegativeButton("Chiudi", null)
            .show()
    }

    private fun switchTo(id: String) {
        if (id == store.active?.id) return
        // chiude la connessione del vecchio account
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
