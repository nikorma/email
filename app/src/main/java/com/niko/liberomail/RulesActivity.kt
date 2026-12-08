package com.niko.liberomail

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.niko.liberomail.data.MailRule
import com.niko.liberomail.data.RulesStore
import com.niko.liberomail.databinding.ActivityRulesBinding
import com.niko.liberomail.databinding.DialogAddRuleBinding
import com.niko.liberomail.ui.RulesAdapter

class RulesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRulesBinding
    private lateinit var store: RulesStore
    private lateinit var adapter: RulesAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRulesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Regole"

        store = RulesStore(this)

        adapter = RulesAdapter { rule -> confirmDelete(rule) }
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.addItemDecoration(
            DividerItemDecoration(this, DividerItemDecoration.VERTICAL)
        )
        binding.recycler.adapter = adapter

        binding.btnAdd.setOnClickListener { showAddDialog() }

        refresh()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish(); return true
    }

    private fun refresh() {
        val rules = store.getRules()
        adapter.submit(rules)
        binding.tvEmpty.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showAddDialog() {
        val d = DialogAddRuleBinding.inflate(layoutInflater)

        d.radioAction.setOnCheckedChangeListener { _, checkedId ->
            d.boxForward.visibility =
                if (checkedId == d.rbForward.id) View.VISIBLE else View.GONE
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Nuova regola")
            .setView(d.root)
            .setPositiveButton("Aggiungi", null)
            .setNegativeButton("Annulla", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val sender = d.etSender.text?.toString()?.trim().orEmpty()
                val subject = d.etSubject.text?.toString()?.trim().orEmpty()
                val body = d.etBody.text?.toString()?.trim().orEmpty()
                val forward = d.etForward.text?.toString()?.trim().orEmpty()

                if (sender.isEmpty() && subject.isEmpty() && body.isEmpty()) {
                    d.etSender.error = "Compila almeno una condizione"
                    return@setOnClickListener
                }
                val action = when {
                    d.rbForward.isChecked -> MailRule.Action.FORWARD
                    d.rbMarkRead.isChecked -> MailRule.Action.MARK_READ
                    else -> MailRule.Action.TRASH
                }
                if (action == MailRule.Action.FORWARD && !forward.contains("@")) {
                    d.etForward.error = "Inserisci l'indirizzo a cui inoltrare"
                    return@setOnClickListener
                }

                store.addRule(
                    MailRule(
                        id = "",
                        sender = sender,
                        subject = subject,
                        body = body,
                        action = action,
                        forwardTo = forward
                    )
                )
                refresh()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun confirmDelete(rule: MailRule) {
        AlertDialog.Builder(this)
            .setMessage("Eliminare la regola: ${rule.describe()}?")
            .setPositiveButton("Elimina") { _, _ ->
                store.removeRule(rule.id)
                refresh()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }
}
