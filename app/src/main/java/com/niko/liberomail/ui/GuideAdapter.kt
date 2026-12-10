package com.niko.liberomail.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.niko.liberomail.databinding.ItemGuideBinding
import com.niko.liberomail.databinding.ItemGuideHeaderBinding

/** Una voce della guida: titolo di sezione oppure passo numerato. */
sealed class GuideItem {
    data class Section(val title: String) : GuideItem()
    data class Step(
        val number: Int,
        val title: String,
        val text: String,
        val actionLabel: String? = null,
        val action: (() -> Unit)? = null
    ) : GuideItem()
}

class GuideAdapter(private val items: List<GuideItem>) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    override fun getItemViewType(position: Int): Int =
        if (items[position] is GuideItem.Section) TYPE_SECTION else TYPE_STEP

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_SECTION) {
            SectionVH(ItemGuideHeaderBinding.inflate(inflater, parent, false))
        } else {
            StepVH(ItemGuideBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is GuideItem.Section -> (holder as SectionVH).bind(item)
            is GuideItem.Step -> (holder as StepVH).bind(item)
        }
    }

    override fun getItemCount(): Int = items.size

    class SectionVH(private val binding: ItemGuideHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(s: GuideItem.Section) {
            binding.tvSection.text = s.title.uppercase()
        }
    }

    class StepVH(private val binding: ItemGuideBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(s: GuideItem.Step) {
            binding.tvStep.text = s.number.toString()
            binding.tvTitle.text = s.title
            binding.tvText.text = s.text

            if (s.actionLabel != null && s.action != null) {
                binding.btnGo.visibility = View.VISIBLE
                binding.btnGo.text = s.actionLabel
                binding.btnGo.setOnClickListener { s.action.invoke() }
            } else {
                binding.btnGo.visibility = View.GONE
                binding.btnGo.setOnClickListener(null)
            }
        }
    }

    companion object {
        private const val TYPE_SECTION = 0
        private const val TYPE_STEP = 1
    }
}
