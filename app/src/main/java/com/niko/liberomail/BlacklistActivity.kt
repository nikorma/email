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
                "Tocca un indirizzo per toglierlo dall'elenco."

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
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun refresh() {
        val list = store.addresses()
        adapter.submit(
            list.map { addr ->
                ToolRow(
                    id = addr,
                    title = addr,
                    sub = "La posta da questo mittente va nel Cestino",
                    badge = "Bloccato"
                )
            }
        )
        binding.tvSummary.text = when (list.size) {
            0 -> "Nessun mittente bloccato"
            1 -> "1 mittente bloccato"
            else -> "${list.size} mittenti bloccati"
        }
        binding.tvEmpty.text =
            "Nessun mittente bloccato.\nPuoi aggiungerli selezionando le email nella posta."
        binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showActions(address: String) {
        ActionPanel.show(
            context = this,
            title = address,
            subtitle = "Mittente bloccato",
            state = "I messaggi da questo indirizzo vengono spostati nel Cestino " +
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
            .setMessage("Puoi inserire un indirizzo intero o solo una parte, " +
                "per esempio un dominio come offerte.it")
            .setView(campo)
            .setPositiveButton("Blocca") { _, _ ->
                val v = campo.text?.toString()?.trim().orEmpty()
                if (v.isNotBlank()) {
                    store.add(v)
                    refresh()
                }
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
