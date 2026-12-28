package com.niko.liberomail

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.BlacklistStore
import com.niko.liberomail.databinding.ActivityListToolBinding
import com.niko.liberomail.ui.ActionPanel
import com.niko.liberomail.ui.ToolRow
import com.niko.liberomail.ui.ToolRowAdapter

/** Mittenti bloccati: la loro posta va nel Cestino appena arriva. */
class BlacklistActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListToolBinding
    private lateinit var store: BlacklistStore
    private lateinit var adapter: ToolRowAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListToolBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Mittenti bloccati"

        store = BlacklistStore(this)

        adapter = ToolRowAdapter { row -> showActions(row.id) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter

        binding.tvHint.text =
            "La posta di questi mittenti finisce nel Cestino appena arriva. " +
                "Le voci che iniziano con @ bloccano un dominio intero, quindi " +
                "valgono anche per indirizzi nuovi dello stesso dominio. " +
                "Tocca una voce per toglierla."

        refresh()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.menu_blacklist, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_add_blocked -> { showAddDialog(); true }
            R.id.action_clear_blocked -> { confirmClear(); true }
            R.id.action_open_suspects -> {
                startActivity(android.content.Intent(this, SuspectsActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun refresh() {
        val list = store.addresses()
        adapter.submit(
            list.map { addr ->
                val dominio = addr.startsWith("@")
                ToolRow(
                    id = addr,
                    title = addr,
                    sub = if (dominio)
                        "Tutti gli indirizzi di questo dominio vanno nel Cestino"
                    else "La posta da questo mittente va nel Cestino",
                    badge = if (dominio) "DOMINIO" else "INDIRIZZO",
                    badgeColor = if (dominio)
                        android.graphics.Color.parseColor("#C62828")
                    else android.graphics.Color.parseColor("#1769D0")
                )
            }
        )
        val domini = list.count { it.startsWith("@") }
        val singoli = list.size - domini
        binding.tvSummary.text = when {
            list.isEmpty() -> "Nessun mittente bloccato"
            domini == 0 && singoli == 1 -> "1 indirizzo bloccato"
            domini == 0 -> "$singoli indirizzi bloccati"
            singoli == 0 && domini == 1 -> "1 dominio bloccato"
            singoli == 0 -> "$domini domini bloccati"
            else -> "$singoli indirizzi e $domini domini bloccati"
        }
        binding.tvEmpty.text =
            "Nessun mittente bloccato.\nPuoi aggiungerli selezionando le email nella posta."
        binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showActions(address: String) {
        ActionPanel.show(
            context = this,
            title = address,
            subtitle = if (address.startsWith("@")) "Dominio bloccato" else "Mittente bloccato",
            state = if (address.startsWith("@"))
                "Qualunque indirizzo che finisce con $address viene spostato nel " +
                    "Cestino al primo controllo della posta, anche se la parte prima " +
                    "della chiocciola cambia ogni volta."
            else "I messaggi da questo indirizzo vengono spostati nel Cestino " +
                "al primo controllo della posta.",
            actions = listOf(
                ActionPanel.Action("Togli dalla blacklist") {
                    store.remove(address)
                    refresh()
                    Toast.makeText(
                        this, "$address sbloccato", Toast.LENGTH_SHORT
                    ).show()
                },
                ActionPanel.Action("Copia indirizzo") {
                    val cm = getSystemService(CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("Indirizzo", address)
                    )
                    Toast.makeText(this, "Indirizzo copiato", Toast.LENGTH_SHORT).show()
                }
            )
        )
    }

    private fun showAddDialog() {
        val campo = EditText(this).apply {
            hint = "indirizzo@esempio.it"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setPadding(50, 40, 50, 20)
        }
        AlertDialog.Builder(this)
            .setTitle("Blocca un mittente")
            .setMessage(
                "Scrivi un indirizzo intero per bloccare solo quello, " +
                    "oppure solo il dominio (per esempio badgerplanet.com) per " +
                    "bloccare qualunque indirizzo che arriva da lì."
            )
            .setView(campo)
            .setPositiveButton("Blocca") { _, _ ->
                val v = campo.text?.toString()?.trim().orEmpty()
                if (v.isBlank()) return@setPositiveButton
                if (!v.contains("@") && v.contains('.')) {
                    store.addDomain(v)
                } else {
                    store.add(v)
                }
                refresh()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun confirmClear() {
        if (store.addresses().isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Svuotare la blacklist?")
            .setMessage("Tutti i mittenti torneranno a consegnare in posta in arrivo.")
            .setPositiveButton("Svuota") { _, _ ->
                store.clear()
                refresh()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }
}
