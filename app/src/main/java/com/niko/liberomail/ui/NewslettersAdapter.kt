package com.niko.liberomail.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.niko.liberomail.data.Newsletter
import com.niko.liberomail.databinding.ItemNewsletterBinding

class NewslettersAdapter(
    private val onUnsubscribe: (Newsletter) -> Unit,
    private val onMore: (Newsletter) -> Unit
) : RecyclerView.Adapter<NewslettersAdapter.VH>() {

    private val items = mutableListOf<Newsletter>()
    private val done = mutableSetOf<String>()

    fun submit(list: List<Newsletter>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    /** Segna un mittente come già disiscritto in questa sessione. */
    fun markDone(address: String) {
        done.add(address)
        val i = items.indexOfFirst { it.address == address }
        if (i >= 0) notifyItemChanged(i)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemNewsletterBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemNewsletterBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(n: Newsletter) {
            binding.tvName.text = n.displayName
            binding.tvAddress.text = n.address
            binding.tvCount.text = n.count.toString()

            binding.tvInfo.text = when {
                n.unread > 0 -> "${n.unread} da leggere"
                else -> "tutte lette"
            }

            val already = done.contains(n.address)
            when {
                already -> {
                    binding.btnUnsub.isEnabled = false
                    binding.btnUnsub.text = "Disiscritto ✓"
                }
                n.oneClick -> {
                    binding.btnUnsub.isEnabled = true
                    binding.btnUnsub.text = "Disiscrivi"
                }
                n.canUnsubscribe -> {
                    binding.btnUnsub.isEnabled = true
                    binding.btnUnsub.text = "Disiscrivi"
                }
                else -> {
                    binding.btnUnsub.isEnabled = false
                    binding.btnUnsub.text = "Non disponibile"
                }
            }

            binding.btnUnsub.setOnClickListener { onUnsubscribe(n) }
            binding.btnMore.setOnClickListener { onMore(n) }
            binding.root.setOnClickListener { onMore(n) }

            binding.tvOneClick.visibility = if (n.oneClick) View.VISIBLE else View.GONE
        }
    }
}
