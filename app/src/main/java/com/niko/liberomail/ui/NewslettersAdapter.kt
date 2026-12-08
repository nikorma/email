package com.niko.liberomail.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.niko.liberomail.data.Newsletter
import com.niko.liberomail.data.NewsletterPolicyStore
import com.niko.liberomail.databinding.ItemNewsletterBinding

class NewslettersAdapter(
    private val policyOf: (String) -> NewsletterPolicyStore.Policy,
    private val onUnsubscribe: (Newsletter) -> Unit,
    private val onMore: (Newsletter) -> Unit,
    private val onSelectionChanged: (Int) -> Unit
) : RecyclerView.Adapter<NewslettersAdapter.VH>() {

    private val items = mutableListOf<Newsletter>()
    private val selected = linkedSetOf<String>()
    private val done = mutableSetOf<String>()

    fun submit(list: List<Newsletter>) {
        items.clear()
        items.addAll(list)
        selected.retainAll(list.map { it.address }.toSet())
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    fun markDone(address: String) {
        done.add(address)
        val i = items.indexOfFirst { it.address == address }
        if (i >= 0) notifyItemChanged(i)
    }

    fun selectedItems(): List<Newsletter> = items.filter { selected.contains(it.address) }

    fun selectAllUnsubscribable() {
        selected.clear()
        items.filter { it.canUnsubscribe && !done.contains(it.address) }
            .forEach { selected.add(it.address) }
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    fun clearSelection() {
        selected.clear()
        notifyDataSetChanged()
        onSelectionChanged(0)
    }

    private fun toggle(address: String) {
        if (!selected.add(address)) selected.remove(address)
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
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

            val policy = policyOf(n.address)
            val base = if (n.unread > 0) "${n.unread} da leggere" else "tutte lette"
            binding.tvInfo.text = when (policy) {
                NewsletterPolicyStore.Policy.UNDECIDED -> "$base · da decidere"
                NewsletterPolicyStore.Policy.KEEP -> "$base · la tieni"
                NewsletterPolicyStore.Policy.TRASH -> "$base · cestinata sempre"
                NewsletterPolicyStore.Policy.UNSUBSCRIBED -> "$base · disiscritto"
            }

            val already = done.contains(n.address) ||
                policy == NewsletterPolicyStore.Policy.UNSUBSCRIBED
            when {
                already -> {
                    binding.btnUnsub.isEnabled = false
                    binding.btnUnsub.text = "Disiscritto ✓"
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

            binding.checkSelect.setOnCheckedChangeListener(null)
            binding.checkSelect.isChecked = selected.contains(n.address)
            binding.checkSelect.isEnabled = n.canUnsubscribe && !already
            binding.checkSelect.setOnCheckedChangeListener { _, _ -> toggle(n.address) }

            binding.btnUnsub.setOnClickListener { onUnsubscribe(n) }
            binding.btnMore.setOnClickListener { onMore(n) }
            binding.root.setOnClickListener { onMore(n) }

            binding.tvOneClick.visibility = if (n.oneClick) View.VISIBLE else View.GONE
        }
    }
}
