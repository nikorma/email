package com.niko.liberomail.ui

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.niko.liberomail.R
import com.niko.liberomail.databinding.DialogActionsBinding

/**
 * Pannello con titolo, sottotitolo e un elenco di azioni toccabili.
 *
 * Costruito a mano perché un AlertDialog con messaggio e lista insieme
 * mostra solo il messaggio e nasconde le voci.
 */
object ActionPanel {

    data class Action(val label: String, val run: () -> Unit)

    fun show(
        context: Context,
        title: String,
        subtitle: String? = null,
        state: String? = null,
        actions: List<Action>
    ) {
        val binding = DialogActionsBinding.inflate(LayoutInflater.from(context))
        binding.tvTitle.text = title

        if (subtitle.isNullOrBlank()) {
            binding.tvSubtitle.visibility = View.GONE
        } else {
            binding.tvSubtitle.text = subtitle
        }

        if (state.isNullOrBlank()) {
            binding.tvState.visibility = View.GONE
        } else {
            binding.tvState.text = state
            binding.tvState.visibility = View.VISIBLE
        }

        val dialog = AlertDialog.Builder(context)
            .setView(binding.root)
            .setNegativeButton("Chiudi", null)
            .create()

        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        for (a in actions) {
            val row = TextView(context).apply {
                text = a.label
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setPadding(dp(4), dp(16), dp(4), dp(16))
                isClickable = true
                isFocusable = true
                val outValue = android.util.TypedValue()
                context.theme.resolveAttribute(
                    android.R.attr.selectableItemBackground, outValue, true
                )
                setBackgroundResource(outValue.resourceId)
                setOnClickListener {
                    dialog.dismiss()
                    a.run()
                }
            }
            row.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            binding.actionList.addView(row)

            val sep = View(context).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.divider))
            }
            sep.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1
            )
            binding.actionList.addView(sep)
        }

        dialog.show()
    }
}
