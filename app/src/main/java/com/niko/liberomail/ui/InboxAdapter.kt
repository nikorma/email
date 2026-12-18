package com.niko.liberomail.ui

import android.graphics.Color
import android.graphics.Typeface
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.niko.liberomail.R
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.databinding.ItemEmailBinding

class InboxAdapter(
    private val onOpen: (EmailMessage) -> Unit,
    private val onSelectionChanged: (Int) -> Unit,
    private val onSenderClick: (EmailMessage) -> Unit = {}
) : RecyclerView.Adapter<InboxAdapter.VH>() {

    private val items = mutableListOf<EmailMessage>()
    private val selected = linkedSetOf<Long>()
    var selectionMode = false
        private set

    fun submit(list: List<EmailMessage>) {
        items.clear()
        items.addAll(list)
        selected.retainAll(list.map { it.uid }.toSet())
        if (selected.isEmpty()) selectionMode = false
        notifyDataSetChanged()
    }

    fun selectedUids(): List<Long> = selected.toList()

    fun exitSelection() {
        selected.clear()
        selectionMode = false
        notifyDataSetChanged()
        onSelectionChanged(0)
    }

    fun selectAllVisible() {
        selected.clear()
        items.forEach { selected.add(it.uid) }
        selectionMode = selected.isNotEmpty()
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    private fun toggle(uid: Long) {
        if (!selected.add(uid)) selected.remove(uid)
        if (selected.isEmpty()) selectionMode = false
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemEmailBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemEmailBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: EmailMessage) {
            val ctx = binding.root.context
            val contactLabel = if (item.outgoing) "A: ${item.contact}" else item.contact
            val isSelected = selected.contains(item.uid)

            binding.tvContact.text = contactLabel
            binding.tvSubject.text = item.subject
            binding.tvDate.text = if (item.dateMillis > 0) {
                DateUtils.getRelativeTimeSpanString(
                    item.dateMillis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                )
            } else ""

            binding.tvClip.visibility =
                if (item.hasAttachments) View.VISIBLE else View.GONE

            // Non letti: testo marcato, barra blu, sfondo bianco pieno.
            // Letti: testo normale, nessuna barra, sfondo leggermente grigio.
            if (item.seen) {
                binding.tvContact.setTypeface(null, Typeface.NORMAL)
                binding.tvSubject.setTypeface(null, Typeface.NORMAL)
                binding.tvSubject.setTextColor(ContextCompat.getColor(ctx, R.color.subject_read))
                binding.stripe.visibility = View.INVISIBLE
                binding.card.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.row_read))
            } else {
                binding.tvContact.setTypeface(null, Typeface.BOLD)
                binding.tvSubject.setTypeface(null, Typeface.BOLD)
                binding.tvSubject.setTextColor(ContextCompat.getColor(ctx, R.color.subject_unread))
                binding.stripe.visibility = View.VISIBLE
                binding.card.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.row_unread))
            }

            if (isSelected) {
                binding.card.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.row_selected))
                binding.avatar.text = "✓"
                binding.avatar.backgroundTintList =
                    android.content.res.ColorStateList.valueOf(Color.parseColor("#0B57D0"))
            } else {
                binding.avatar.text = initialOf(contactLabel)
                binding.avatar.backgroundTintList =
                    android.content.res.ColorStateList.valueOf(colorFor(item.contact))
            }

            // Tocca l'iniziale per vedere e copiare l'indirizzo del mittente
            binding.avatar.setOnClickListener {
                if (selectionMode) toggle(item.uid) else onSenderClick(item)
            }

            binding.root.setOnClickListener {
                if (selectionMode) toggle(item.uid) else onOpen(item)
            }
            binding.root.setOnLongClickListener {
                if (!selectionMode) selectionMode = true
                toggle(item.uid)
                true
            }
        }
    }

    private fun initialOf(name: String): String {
        val clean = name.trim().removePrefix("A: ")
        val c = clean.firstOrNull { it.isLetterOrDigit() }
        return c?.uppercaseChar()?.toString() ?: "?"
    }

    private fun colorFor(key: String): Int {
        val idx = (Math.abs(key.hashCode())) % AVATAR_COLORS.size
        return AVATAR_COLORS[idx]
    }

    companion object {
        private val AVATAR_COLORS = intArrayOf(
            Color.parseColor("#1E88E5"), Color.parseColor("#43A047"),
            Color.parseColor("#E53935"), Color.parseColor("#8E24AA"),
            Color.parseColor("#FB8C00"), Color.parseColor("#00897B"),
            Color.parseColor("#3949AB"), Color.parseColor("#D81B60"),
            Color.parseColor("#6D4C41"), Color.parseColor("#7CB342")
        )
    }
}
