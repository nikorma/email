package com.niko.liberomail

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.BlacklistStore
import com.niko.liberomail.data.BrandCheck
import com.niko.liberomail.data.SuspectFilter
import com.niko.liberomail.databinding.ActivityListToolBinding
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.ToolRow
import com.niko.liberomail.ui.ToolRowAdapter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Filtro dei mittenti sospetti: per i domini di posta gratuita, dove
 * bloccare tutto il dominio non si può, si guarda com'è fatto
 * l'indirizzo invece del dominio.
 */
class SuspectsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListToolBinding
    private lateinit var filtro: SuspectFilter
    private lateinit var adapter: ToolRowAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListToolBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Mittenti sospetti"

        filtro = SuspectFilter(this)

        adapter = ToolRowAdapter { row -> onRow(row.id) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.tvHint.text =
            "Da outlook.com, gmail.com e simili scrivono anche persone vere, " +
                "quindi bloccare quei domini non si può. Qui invece l'app guarda " +
                "com'è fatto l'indirizzo: tocca i due interruttori per decidere " +
                "cosa cestinare da solo. I contatti della rubrica non vengono " +
                "mai toccati."

        refresh()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.menu_suspects, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_clear_caught -> {
                filtro.clearCaught()
                refresh()
                true
            }
            R.id.action_test_address -> { showTest(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun refresh() {
        val righe = ArrayList<ToolRow>()
        val verde = android.graphics.Color.parseColor("#2E7D32")
        val grigio = android.graphics.Color.parseColor("#6B7B8F")
        val rosso = android.graphics.Color.parseColor("#C62828")
        val blu = android.graphics.Color.parseColor("#1769D0")

        righe.add(
            ToolRow(
                id = "marchi",
                title = "Cestina chi imita un marchio noto",
                sub = "Indirizzi come lidl2026@badgerplanet.com: richiamano un marchio " +
                    "ma scrivono da un dominio che con quel marchio non c'entra.",
                extra = "Tocca per " + if (filtro.blockBrandFakes) "spegnere" else "accendere",
                badge = if (filtro.blockBrandFakes) "ACCESO" else "SPENTO",
                badgeColor = if (filtro.blockBrandFakes) verde else grigio
            )
        )

        righe.add(
            ToolRow(
                id = "generati",
                title = "Cestina gli indirizzi generati a macchina",
                sub = "Indirizzi come LinhQuinalty292@outlook.com: lettere a caso con " +
                    "cifre in coda. Vale anche sui domini di posta gratuita, senza " +
                    "bloccare il dominio intero.",
                extra = "Tocca per " + if (filtro.blockGeneratedNames) "spegnere" else "accendere",
                badge = if (filtro.blockGeneratedNames) "ACCESO" else "SPENTO",
                badgeColor = if (filtro.blockGeneratedNames) verde else grigio
            )
        )

        val fidati = filtro.trusted()
        if (fidati.isNotEmpty()) {
            righe.add(
                ToolRow(
                    id = "titolo_fidati",
                    title = "Mittenti fidati",
                    sub = "Questi indirizzi passano sempre, anche se somigliano a " +
                        "quelli sospetti.",
                    badge = "${fidati.size}",
                    badgeColor = blu
                )
            )
            for (a in fidati) {
                righe.add(
                    ToolRow(
                        id = "fidato:$a",
                        title = a,
                        sub = "Mai cestinato dal filtro",
                        badge = "FIDATO",
                        badgeColor = verde
                    )
                )
            }
        }

        val presi = filtro.caught()
        if (presi.isNotEmpty()) {
            righe.add(
                ToolRow(
                    id = "titolo_presi",
                    title = "Intercettati dal filtro",
                    sub = "Finiti nel Cestino. Se uno era buono, toccalo e segnalo " +
                        "come fidato: lo ritrovi nel Cestino.",
                    badge = "${presi.size}",
                    badgeColor = rosso
                )
            )
            for (voce in presi) {
                val addr = voce.substringBefore('|')
                val quando = voce.substringAfter('|', "").toLongOrNull() ?: 0L
                val esito = BrandCheck.check(addr)
                righe.add(
                    ToolRow(
                        id = "preso:$addr",
                        title = addr,
                        sub = when {
                            esito.marchioImitato != null ->
                                "Imitava \"${esito.marchioImitato}\""
                            else -> "Indirizzo generato a macchina"
                        },
                        extra = if (quando > 0)
                            SimpleDateFormat("d MMM HH:mm", Locale.ITALIAN).format(Date(quando))
                        else null,
                        badge = "CESTINATO",
                        badgeColor = rosso
                    )
                )
            }
        }

        adapter.submit(righe)
        binding.tvSummary.text = filtro.describe()
        binding.tvEmpty.visibility = View.GONE
    }

    private fun onRow(id: String) {
        when {
            id == "marchi" -> {
                filtro.blockBrandFakes = !filtro.blockBrandFakes
                refresh()
                annuncia()
            }
            id == "generati" -> {
                filtro.blockGeneratedNames = !filtro.blockGeneratedNames
                refresh()
                annuncia()
            }
            id.startsWith("fidato:") -> {
                val a = id.removePrefix("fidato:")
                AlertDialog.Builder(this)
                    .setTitle(a)
                    .setMessage("Toglierlo dai mittenti fidati? Tornerà a essere " +
                        "valutato dal filtro.")
                    .setPositiveButton("Togli") { _, _ ->
                        filtro.untrust(a)
                        refresh()
                    }
                    .setNegativeButton("Annulla", null)
                    .show()
            }
            id.startsWith("preso:") -> {
                val a = id.removePrefix("preso:")
                ActionPanel.show(
                    context = this,
                    title = a,
                    subtitle = "Intercettato dal filtro",
                    state = "I messaggi di questo mittente sono stati spostati nel " +
                        "Cestino. Se era un mittente buono, segnalo come fidato: " +
                        "da adesso passerà sempre.",
                    actions = listOf(
                        ActionPanel.Action("Segna come fidato") {
                            filtro.trust(a)
                            refresh()
                            Toast.makeText(
                                this, "$a passerà sempre", Toast.LENGTH_LONG
                            ).show()
                        },
                        ActionPanel.Action("Blocca anche a mano") {
                            BlacklistStore(this).add(a)
                            Toast.makeText(
                                this, "$a aggiunto alla blacklist", Toast.LENGTH_SHORT
                            ).show()
                        },
                        ActionPanel.Action("Togli dall'elenco") {
                            filtro.forget(a)
                            refresh()
                        }
                    )
                )
            }
        }
    }

    private fun annuncia() {
        Toast.makeText(
            this,
            if (filtro.anyEnabled)
                "Filtro aggiornato: agisce al prossimo controllo della posta"
            else "Filtro spento",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Prova un indirizzo per vedere se il filtro lo prenderebbe. */
    private fun showTest() {
        val campo = android.widget.EditText(this).apply {
            hint = "indirizzo@esempio.com"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setPadding(50, 40, 50, 20)
        }
        AlertDialog.Builder(this)
            .setTitle("Prova un indirizzo")
            .setMessage("Ti dico se il filtro lo cestinerebbe, senza toccare niente.")
            .setView(campo)
            .setPositiveButton("Prova") { _, _ ->
                val a = campo.text?.toString()?.trim().orEmpty().lowercase()
                if (a.isBlank()) return@setPositiveButton
                val esito = BrandCheck.check(a)
                val verdetto = when {
                    filtro.isTrusted(a) -> "Passa: è nei mittenti fidati."
                    esito.marchioImitato != null && filtro.blockBrandFakes ->
                        "Verrebbe cestinato: richiama \"${esito.marchioImitato}\" " +
                            "ma scrive da ${esito.dominio}."
                    esito.nomeGenerato && filtro.blockGeneratedNames ->
                        "Verrebbe cestinato: la parte prima della chiocciola " +
                            "sembra generata a macchina."
                    esito.sospetto ->
                        "Sembra sospetto, ma l'interruttore corrispondente è spento, " +
                            "quindi passa."
                    else -> "Passa: non ha niente di strano."
                }
                AlertDialog.Builder(this)
                    .setTitle(a)
                    .setMessage(verdetto)
                    .setPositiveButton("OK", null)
                    .show()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }
}
