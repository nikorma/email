package com.niko.liberomail.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.niko.liberomail.databinding.ItemToolRowBinding

/** Una riga a tre testi con pastiglia, usata dalle schermate di analisi. */
data class ToolRow(
    val id: String,
    val title: String,
    val sub: String,
    val extra: String? = null,
    val badge: String? = null,
    val badgeColor: Int = Color.parseColor("#C2542C")
)

class ToolRowAdapter(
    private val onClick: (ToolRow) -> Unit
) : RecyclerView.Adapter<ToolRowAdapter.VH>() {

    private val items = mutableListOf<ToolRow>()

    fun submit(list: List<ToolRow>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemToolRowBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemToolRowBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(row: ToolRow) {
            binding.tvTitle.text = row.title
            binding.tvSub.text = row.sub

            if (row.extra.isNullOrBlank()) {
                binding.tvExtra.visibility = View.GONE
            } else {
                binding.tvExtra.text = row.extra
                binding.tvExtra.visibility = View.VISIBLE
            }

            if (row.badge.isNullOrBlank()) {
                binding.tvBadge.visibility = View.GONE
            } else {
                binding.tvBadge.text = row.badge
                binding.tvBadge.backgroundTintList =
                    android.content.res.ColorStateList.valueOf(row.badgeColor)
                binding.tvBadge.visibility = View.VISIBLE
            }

            binding.root.setOnClickListener { onClick(row) }
        }
    }
}
