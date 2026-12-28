package com.niko.liberomail

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.niko.liberomail.data.CheckLog
import com.niko.liberomail.data.CredentialStore
import com.niko.liberomail.databinding.ActivityListToolBinding
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.ToolRow
import com.niko.liberomail.ui.ToolRowAdapter
import com.niko.liberomail.util.NotificationHelper
import com.niko.liberomail.work.MailCheckWorker

/**
 * Stato delle notifiche: dice riga per riga che cosa manca perché gli
 * avvisi arrivino, e porta direttamente all'impostazione da cambiare.
 */
class NotificationsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListToolBinding
    private lateinit var adapter: ToolRowAdapter

    private val permesso =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    private val impostazioni =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListToolBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Notifiche"

        adapter = ToolRowAdapter { row -> onRow(row.id) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.tvHint.text =
            "Tocca una riga rossa per sistemarla. Android controlla la posta ogni " +
                "15 minuti circa e, quando il telefono dorme, anche più di rado: " +
                "è il massimo consentito alle app che non restano sempre accese."

        NotificationHelper.ensureChannel(this)
        MailCheckWorker.schedule(this)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.menu_notifications, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_check_now -> { checkNow(); true }
            R.id.action_test_notification -> { testNotification(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    // ---------- Stato ----------

    private fun permessoConcesso(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun risparmioEnergiaAttivo(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return !pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun controlloProgrammato(): Boolean = try {
        WorkManager.getInstance(this)
            .getWorkInfosForUniqueWork(MailCheckWorker.UNIQUE_NAME)
            .get()
            .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
    } catch (_: Exception) {
        false
    }

    private fun refresh() {
        val righe = ArrayList<ToolRow>()
        val rosso = android.graphics.Color.parseColor("#C62828")
        val verde = android.graphics.Color.parseColor("#2E7D32")
        val giallo = android.graphics.Color.parseColor("#EF6C00")

        val permesso = permessoConcesso()
        righe.add(
            ToolRow(
                id = "permesso",
                title = "Permesso di avvisare",
                sub = if (permesso) "Concesso"
                else "Negato: senza questo l'app non può mostrare nessun avviso",
                extra = if (permesso) null else "Tocca per concederlo",
                badge = if (permesso) "OK" else "DA FARE",
                badgeColor = if (permesso) verde else rosso
            )
        )

        val attive = NotificationHelper.notificationsAllowed(this)
        val canale = NotificationHelper.emailChannelOn(this)
        righe.add(
            ToolRow(
                id = "canale",
                title = "Avvisi nelle impostazioni del telefono",
                sub = when {
                    !attive -> "Le notifiche dell'app sono spente nelle impostazioni di Android"
                    !canale -> "Il canale \"Nuove email\" è stato silenziato"
                    else -> "Attivi, con suono e avviso in primo piano"
                },
                extra = if (attive && canale) null else "Tocca per aprire le impostazioni",
                badge = if (attive && canale) "OK" else "DA FARE",
                badgeColor = if (attive && canale) verde else rosso
            )
        )

        val risparmio = risparmioEnergiaAttivo()
        righe.add(
            ToolRow(
                id = "batteria",
                title = "Risparmio energia",
                sub = if (risparmio)
                    "Attivo su questa app: Android può bloccare i controlli quando " +
                        "il telefono è fermo. È la causa più comune di avvisi che non arrivano."
                else "Nessuna restrizione: i controlli possono partire anche a schermo spento",
                extra = if (risparmio) "Tocca per togliere la restrizione" else null,
                badge = if (risparmio) "DA FARE" else "OK",
                badgeColor = if (risparmio) giallo else verde
            )
        )

        val programmato = controlloProgrammato()
        righe.add(
            ToolRow(
                id = "programmato",
                title = "Controllo automatico",
                sub = if (programmato) "Programmato ogni 15 minuti"
                else "Non risulta programmato",
                extra = if (programmato) null else "Tocca per riattivarlo",
                badge = if (programmato) "OK" else "DA FARE",
                badgeColor = if (programmato) verde else rosso
            )
        )

        val errore = CheckLog.lastError(this)
        righe.add(
            ToolRow(
                id = "ultimo",
                title = "Ultimo controllo",
                sub = CheckLog.lastWhen(this) +
                    (CheckLog.lastOutcome(this).let { if (it.isBlank()) "" else " · $it" }),
                extra = if (errore.isBlank()) null else "Errore: $errore",
                badge = if (CheckLog.lastWhenMillis(this) > 0) "${CheckLog.lastNew(this)} nuovi"
                else "mai",
                badgeColor = if (errore.isBlank()) verde else rosso
            )
        )

        righe.add(
            ToolRow(
                id = "conteggio",
                title = "Da quando è installata",
                sub = "${CheckLog.totalRuns(this)} controlli eseguiti, " +
                    "${CheckLog.totalNotified(this)} avvisi inviati",
                badge = "INFO",
                badgeColor = android.graphics.Color.parseColor("#1769D0")
            )
        )

        adapter.submit(righe)

        val daFare = righe.count { it.badge == "DA FARE" }
        binding.tvSummary.text = when {
            daFare == 0 -> "Tutto a posto: gli avvisi dovrebbero arrivare"
            daFare == 1 -> "1 cosa da sistemare"
            else -> "$daFare cose da sistemare"
        }
        binding.tvEmpty.visibility = View.GONE
    }

    // ---------- Azioni ----------

    private fun onRow(id: String) {
        when (id) {
            "permesso" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permessoConcesso()) {
                    permesso.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openAppNotificationSettings()
                }
            }
            "canale" -> openAppNotificationSettings()
            "batteria" -> askIgnoreBatteryOptimizations()
            "programmato" -> {
                MailCheckWorker.schedule(this)
                Toast.makeText(this, "Controllo automatico riattivato", Toast.LENGTH_SHORT).show()
                refresh()
            }
            "ultimo" -> checkNow()
            else -> showHelp()
        }
    }

    private fun openAppNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", packageName, null))
        }
        try {
            impostazioni.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Impostazioni non raggiungibili", Toast.LENGTH_SHORT).show()
        }
    }

    private fun askIgnoreBatteryOptimizations() {
        AlertDialog.Builder(this)
            .setTitle("Togliere il risparmio energia?")
            .setMessage(
                "Android ferma le app in background per risparmiare batteria, e così " +
                    "i controlli della posta saltano. Togliendo la restrizione a questa " +
                    "app i controlli partono anche a schermo spento.\n\n" +
                    "Nella schermata che si apre scegli \"Consenti\" oppure " +
                    "\"Nessuna restrizione\"."
            )
            .setPositiveButton("Apri") { _, _ ->
                val diretto = try {
                    @Suppress("BatteryLife")
                    impostazioni.launch(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:$packageName"))
                    )
                    true
                } catch (_: Exception) {
                    false
                }
                if (!diretto) {
                    try {
                        impostazioni.launch(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        )
                    } catch (_: Exception) {
                        Toast.makeText(
                            this,
                            "Aprila a mano: Impostazioni → App → Mail → Batteria",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun checkNow() {
        if (!CredentialStore(this).isLoggedIn) {
            Toast.makeText(this, "Nessun account collegato", Toast.LENGTH_SHORT).show()
            return
        }
        MailCheckWorker.runNow(this)
        Toast.makeText(
            this, "Controllo avviato: fra qualche secondo tira giù per aggiornare",
            Toast.LENGTH_LONG
        ).show()
        binding.recycler.postDelayed({ refresh() }, 6000)
    }

    private fun testNotification() {
        val ok = NotificationHelper.notifyTest(this)
        if (!ok || !permessoConcesso()) {
            Toast.makeText(
                this, "Avviso non inviato: manca il permesso", Toast.LENGTH_LONG
            ).show()
            onRow("permesso")
        }
    }

    private fun showHelp() {
        ActionPanel.show(
            context = this,
            title = "Perché gli avvisi possono tardare",
            subtitle = "Come funziona il controllo",
            state = "Android non permette alle app di posta non ufficiali di restare " +
                "collegate al server in permanenza. L'app chiede quindi al sistema di " +
                "svegliarla ogni 15 minuti; se il telefono è fermo da ore, il sistema " +
                "raggruppa questi risvegli e il controllo può arrivare più tardi. " +
                "Togliere il risparmio energia all'app è ciò che riduce di più il ritardo.",
            actions = listOf(
                ActionPanel.Action("Controlla adesso") { checkNow() },
                ActionPanel.Action("Manda un avviso di prova") { testNotification() }
            )
        )
    }
}
