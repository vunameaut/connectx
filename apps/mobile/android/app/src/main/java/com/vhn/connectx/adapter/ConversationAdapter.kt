package com.vhn.connectx.adapter

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.vhn.connectx.R
import com.vhn.connectx.model.Conversation
import com.vhn.connectx.ui.UiAppearanceHelper

class ConversationAdapter(
    private var items: List<Conversation>,
    private val onClick: (Conversation) -> Unit
) : RecyclerView.Adapter<ConversationAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvAvatar: TextView = view.findViewById(R.id.tvConvAvatar)
        val tvTitle: TextView = view.findViewById(R.id.tvConvTitle)
        val tvTime: TextView = view.findViewById(R.id.tvConvTime)
        val tvLastMessage: TextView = view.findViewById(R.id.tvConvLastMessage)
        val tvUnreadBadge: TextView = view.findViewById(R.id.tvConvUnreadBadge)
        val ivVerifiedBadge: ImageView = view.findViewById(R.id.ivVerifiedBadge)
        val viewOnlineDot: View = view.findViewById(R.id.viewOnlineDot)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_conversation, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val context = holder.itemView.context

        UiAppearanceHelper.applyAvatarStyle(holder.tvAvatar, item.title, item.avatarInitial)
        holder.tvTitle.text = item.title
        holder.tvTime.text = item.timestamp
        holder.tvLastMessage.text = item.lastMessage

        holder.ivVerifiedBadge.visibility = if (!item.isGroup) View.VISIBLE else View.GONE
        holder.viewOnlineDot.visibility = if (!item.isGroup) View.VISIBLE else View.GONE

        if (item.unreadCount > 0) {
            holder.tvUnreadBadge.visibility = View.VISIBLE
            holder.tvUnreadBadge.text = item.unreadCount.toString()
            holder.tvLastMessage.setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            holder.tvLastMessage.setTypeface(null, Typeface.BOLD)
            holder.tvTime.setTextColor(ContextCompat.getColor(context, R.color.colorPrimary))
        } else {
            holder.tvUnreadBadge.visibility = View.GONE
            holder.tvLastMessage.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            holder.tvLastMessage.setTypeface(null, Typeface.NORMAL)
            holder.tvTime.setTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }

        holder.itemView.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    fun setConversations(newItems: List<Conversation>) {
        items = newItems
        notifyDataSetChanged()
    }
}
