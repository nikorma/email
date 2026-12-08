package com.niko.liberomail.ui

import android.graphics.Color
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.niko.liberomail.StorageActivity
import com.niko.liberomail.data.EmailMessage
import com.niko.liberomail.databinding.ItemLargestBinding

class LargestAdapter(
    private val onClick: (EmailMessage) -> Unit
) : RecyclerView.Adapter<LargestAdapter.VH>() {

    private val items = mutableListOf<EmailMessage>()

    fun submit(list: List<EmailMessage>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemLargestBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(private val binding: ItemLargestBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(m: EmailMessage) {
            binding.tvSubject.text = m.subject
            binding.tvContact.text = m.contact
            binding.tvDate.text = if (m.dateMillis > 0) {
                DateUtils.getRelativeTimeSpanString(
                    m.dateMillis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                )
            } else ""
            binding.tvSize.text = StorageActivity.formatBytes(m.sizeBytes.toLong())

            // Colore della pastiglia in base al peso
            val mb = m.sizeBytes / 1_048_576.0
            val color = when {
                mb >= 5 -> Color.parseColor("#C62828")
                mb >= 1 -> Color.parseColor("#EF6C00")
                else -> Color.parseColor("#2E7D32")
            }
            binding.tvSize.backgroundTintList =
                android.content.res.ColorStateList.valueOf(color)

            binding.root.setOnClickListener { onClick(m) }
        }
    }
}
