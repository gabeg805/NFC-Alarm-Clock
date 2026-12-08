package com.nfcalarmclock.log

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.nfcalarmclock.R

/**
 * One entry of the logs screen.
 *
 * @param key Unique key, to remember which entries are expanded.
 * @param title Status, time and what ran.
 * @param body Text shown when collapsed.
 * @param expandedBody Text shown when expanded, or null if the same as the body.
 * @param copyText Plain text, to copy and share.
 */
data class NacLogsItem(
	val key: String,
	val title: CharSequence,
	val body: CharSequence,
	val expandedBody: CharSequence?,
	val copyText: String
)

/**
 * Adapter of the logs screen. Tap an entry to expand it, long press to copy it.
 */
class NacLogsAdapter(
	private val onCopy: (NacLogsItem) -> Unit
) : RecyclerView.Adapter<NacLogsAdapter.ViewHolder>()
{

	/**
	 * View holder.
	 */
	class ViewHolder(view: View) : RecyclerView.ViewHolder(view)
	{
		val title: TextView = view.findViewById(R.id.log_entry_title)
		val body: TextView = view.findViewById(R.id.log_entry_body)
	}

	/**
	 * Entries.
	 */
	private var items: List<NacLogsItem> = emptyList()

	/**
	 * Keys of the expanded entries.
	 */
	private val expanded = mutableSetOf<String>()

	/**
	 * Show new entries.
	 */
	@Suppress("NotifyDataSetChanged")
	fun submit(newItems: List<NacLogsItem>)
	{
		items = newItems
		notifyDataSetChanged()
	}

	override fun getItemCount(): Int = items.size

	override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder
	{
		val view = LayoutInflater.from(parent.context).inflate(R.layout.item_log_entry, parent, false)

		return ViewHolder(view)
	}

	override fun onBindViewHolder(holder: ViewHolder, position: Int)
	{
		val item = items[position]
		val isExpanded = item.key in expanded

		holder.title.text = item.title
		holder.body.text = if (isExpanded) item.expandedBody ?: item.body else item.body
		holder.body.visibility = if (holder.body.text.isNullOrEmpty()) View.GONE else View.VISIBLE

		// Expand or collapse
		holder.itemView.setOnClickListener {

			if (item.expandedBody == null)
			{
				return@setOnClickListener
			}

			if (!expanded.remove(item.key))
			{
				expanded.add(item.key)
			}

			val index = holder.bindingAdapterPosition

			if (index != RecyclerView.NO_POSITION)
			{
				notifyItemChanged(index)
			}

		}

		// Copy
		holder.itemView.setOnLongClickListener {
			onCopy(item)
			true
		}
	}

}
