package com.schoolbustracker.icc.presentation.common

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.schoolbustracker.icc.databinding.ItemRowBinding
import com.schoolbustracker.icc.databinding.ItemSectionHeaderBinding

/** One generic list row (or section header). [key] is handed back on click. */
data class Row(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val meta: String? = null,
    val status: String? = null,
    @ColorInt val statusColor: Int? = null,
    @DrawableRes val icon: Int? = null,
    val header: Boolean = false,
    val clickable: Boolean = true,
    val key: Any? = null,
) {
    companion object {
        fun header(id: String, text: String) = Row(id = "h:$id", title = text, header = true, clickable = false)
    }
}

class RowAdapter(private val onClick: (Row) -> Unit = {}) : ListAdapter<Row, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int) = if (getItem(position).header) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == 1) HeaderVH(ItemSectionHeaderBinding.inflate(inf, parent, false))
        else RowVH(ItemRowBinding.inflate(inf, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val r = getItem(position)
        when (holder) {
            is HeaderVH -> holder.b.headerText.text = r.title
            is RowVH -> holder.bind(r)
        }
    }

    inner class RowVH(private val b: ItemRowBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(r: Row) {
            b.rowTitle.text = r.title
            b.rowSubtitle.text = r.subtitle
            b.rowSubtitle.isVisible = !r.subtitle.isNullOrBlank()
            b.rowMeta.text = r.meta
            b.rowMeta.isVisible = !r.meta.isNullOrBlank()
            b.rowIcon.isVisible = r.icon != null
            r.icon?.let { b.rowIcon.setImageResource(it) }
            b.rowStatus.isVisible = !r.status.isNullOrBlank()
            b.rowStatus.text = r.status
            val color = r.statusColor
            if (color != null) {
                b.rowStatus.setTextColor(color)
                b.rowStatus.backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 0x22))
            } else {
                b.rowStatus.backgroundTintList = null
            }
            b.rowChevron.isVisible = r.clickable
            b.root.isClickable = r.clickable
            b.root.isFocusable = r.clickable
            b.root.setOnClickListener(if (r.clickable) ({ onClick(r) }) else null)
            b.root.contentDescription = listOfNotNull(r.title, r.subtitle, r.status).joinToString(", ")
        }
    }

    class HeaderVH(val b: ItemSectionHeaderBinding) : RecyclerView.ViewHolder(b.root)

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<Row>() {
            override fun areItemsTheSame(a: Row, b: Row) = a.id == b.id
            override fun areContentsTheSame(a: Row, b: Row) = a == b
        }
    }
}
