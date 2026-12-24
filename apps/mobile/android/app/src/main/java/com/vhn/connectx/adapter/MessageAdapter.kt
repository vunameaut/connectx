package com.vhn.connectx.adapter

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.vhn.connectx.R
import com.vhn.connectx.model.Message
import com.vhn.connectx.ui.UiAppearanceHelper
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MessageAdapter(
    initialMessages: List<Message> = emptyList(),
    private val onCallbackClicked: ((isVideo: Boolean) -> Unit)? = null,
    private val onMessageLongClick: ((Message) -> Unit)? = null,
    private val onReplyQuoteClick: ((replyToId: String) -> Unit)? = null,
    private val onVoicePlayClick: ((Message) -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val displayedMessages = mutableListOf<Message>().apply { addAll(initialMessages) }
    private var partnerReadAt: Long = 0L
    private var highlightedMessageId: String? = null
    private var playingVoiceMessageId: String? = null
    private var playingVoiceProgress: Int = 0

    companion object {
        private const val VIEW_TYPE_ME = 1
        private const val VIEW_TYPE_OTHER = 2
        private const val VIEW_TYPE_CALL_ME = 3
        private const val VIEW_TYPE_CALL_OTHER = 4

        private val imageExecutor = Executors.newFixedThreadPool(4)
        private val mainHandler = Handler(Looper.getMainLooper())
        private val okHttpClient = OkHttpClient()

        fun formatCallDurationVietnamese(seconds: Int): String {
            if (seconds <= 0) return "0 giây"
            val hours = seconds / 3600
            val minutes = (seconds % 3600) / 60
            val secs = seconds % 60
            return when {
                hours > 0 -> {
                    if (minutes > 0) "${hours} giờ ${minutes} phút"
                    else "${hours} giờ"
                }
                minutes > 0 -> {
                    if (secs > 0) "${minutes} phút ${secs} giây"
                    else "${minutes} phút"
                }
                else -> "${secs} giây"
            }
        }

        fun formatVoiceDuration(seconds: Int): String {
            val safe = seconds.coerceAtLeast(0)
            val m = safe / 60
            val s = safe % 60
            return String.format(Locale.getDefault(), "%02d:%02d", m, s)
        }

        fun formatDateDivider(serverTimeMs: Long): String {
            if (serverTimeMs <= 0L) return ""
            val msgCal = Calendar.getInstance().apply { timeInMillis = serverTimeMs }
            val today = Calendar.getInstance()
            val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
            return when {
                isSameDay(msgCal, today) -> "Hôm nay"
                isSameDay(msgCal, yesterday) -> "Hôm qua"
                else -> SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(serverTimeMs))
            }
        }

        private fun isSameDay(a: Calendar, b: Calendar): Boolean {
            return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
                a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        }

        fun loadImageAsync(imageView: ImageView, path: String) {
            imageView.setImageDrawable(null)
            imageView.tag = path

            imageExecutor.execute {
                var bitmap: Bitmap? = null
                try {
                    if (path.startsWith("data:image")) {
                        val base64Data = path.substringAfter("base64,")
                        val decodedBytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                        bitmap = BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
                    } else if (path.startsWith("content://")) {
                        val uri = Uri.parse(path)
                        imageView.context.contentResolver.openInputStream(uri)?.use { stream ->
                            bitmap = BitmapFactory.decodeStream(stream)
                        }
                    } else if (path.startsWith("/")) {
                        val file = File(path)
                        if (file.exists()) {
                            bitmap = BitmapFactory.decodeFile(file.absolutePath)
                        }
                    } else if (path.startsWith("http://") || path.startsWith("https://")) {
                        val req = Request.Builder().url(path).build()
                        val response = okHttpClient.newCall(req).execute()
                        if (response.isSuccessful) {
                            response.body?.byteStream()?.use { stream ->
                                bitmap = BitmapFactory.decodeStream(stream)
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                if (bitmap != null) {
                    mainHandler.post {
                        if (imageView.tag == path) {
                            imageView.setImageBitmap(bitmap)
                        }
                    }
                }
            }
        }

        fun showFullscreenImage(context: Context, path: String) {
            val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val density = context.resources.displayMetrics.density

            val root = FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.BLACK)
            }

            val fullImageView = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                setOnClickListener { dialog.dismiss() }
            }

            val closeBtn = TextView(context).apply {
                val size = (44 * density).toInt()
                layoutParams = FrameLayout.LayoutParams(size, size).apply {
                    gravity = Gravity.TOP or Gravity.END
                    topMargin = (24 * density).toInt()
                    marginEnd = (16 * density).toInt()
                }
                text = "✕"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_chat_header_btn)
                contentDescription = "Đóng ảnh"
                setOnClickListener { dialog.dismiss() }
            }

            root.addView(fullImageView)
            root.addView(closeBtn)
            dialog.setContentView(root)
            loadImageAsync(fullImageView, path)
            dialog.show()
        }
    }

    override fun getItemViewType(position: Int): Int {
        val msg = displayedMessages[position]
        return when {
            msg.messageType == "call" -> if (msg.isMe) VIEW_TYPE_CALL_ME else VIEW_TYPE_CALL_OTHER
            msg.isMe -> VIEW_TYPE_ME
            else -> VIEW_TYPE_OTHER
        }
    }

    class MeViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.rootMessageMe)
        val tvDateDivider: TextView = view.findViewById(R.id.tvDateDivider)
        val layoutBubble: LinearLayout = view.findViewById(R.id.layoutBubbleMe)
        val layoutReplyQuote: LinearLayout = view.findViewById(R.id.layoutReplyQuoteMe)
        val tvReplySender: TextView = view.findViewById(R.id.tvReplySenderMe)
        val tvReplyText: TextView = view.findViewById(R.id.tvReplyTextMe)
        val cardImage: CardView = view.findViewById(R.id.cardMessageImageMe)
        val ivImage: ImageView = view.findViewById(R.id.ivMessageImageMe)
        val layoutVoice: LinearLayout = view.findViewById(R.id.layoutVoiceBubbleMe)
        val btnVoicePlay: ImageView = view.findViewById(R.id.btnVoicePlayMe)
        val pbVoiceProgress: ProgressBar = view.findViewById(R.id.pbVoiceProgressMe)
        val tvVoiceDuration: TextView = view.findViewById(R.id.tvVoiceDurationMe)
        val tvText: TextView = view.findViewById(R.id.tvMessageTextMe)
        val tvTime: TextView = view.findViewById(R.id.tvMessageTimeMe)
        val ivCheck: ImageView = view.findViewById(R.id.ivMessageCheckMe)
        val tvReactionBadge: TextView = view.findViewById(R.id.tvReactionBadgeMe)
        val tvDeliveryStatus: TextView = view.findViewById(R.id.tvDeliveryStatusMe)
    }

    class OtherViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.rootMessageOther)
        val tvDateDivider: TextView = view.findViewById(R.id.tvDateDivider)
        val tvAvatar: TextView = view.findViewById(R.id.tvMessageOtherAvatar)
        val layoutBubble: LinearLayout = view.findViewById(R.id.layoutBubbleOther)
        val layoutReplyQuote: LinearLayout = view.findViewById(R.id.layoutReplyQuoteOther)
        val tvReplySender: TextView = view.findViewById(R.id.tvReplySenderOther)
        val tvReplyText: TextView = view.findViewById(R.id.tvReplyTextOther)
        val cardImage: CardView = view.findViewById(R.id.cardMessageImageOther)
        val ivImage: ImageView = view.findViewById(R.id.ivMessageImageOther)
        val layoutVoice: LinearLayout = view.findViewById(R.id.layoutVoiceBubbleOther)
        val btnVoicePlay: ImageView = view.findViewById(R.id.btnVoicePlayOther)
        val pbVoiceProgress: ProgressBar = view.findViewById(R.id.pbVoiceProgressOther)
        val tvVoiceDuration: TextView = view.findViewById(R.id.tvVoiceDurationOther)
        val tvText: TextView = view.findViewById(R.id.tvMessageTextOther)
        val tvTime: TextView = view.findViewById(R.id.tvMessageTimeOther)
        val tvReactionBadge: TextView = view.findViewById(R.id.tvReactionBadgeOther)
    }

    class CallMeViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.rootCallMe)
        val tvDateDivider: TextView = view.findViewById(R.id.tvDateDivider)
        val layoutCallCard: LinearLayout = view.findViewById(R.id.layoutCallCardMe)
        val tvTitle: TextView = view.findViewById(R.id.tvCallTitleMe)
        val ivIcon: ImageView = view.findViewById(R.id.ivCallIconMe)
        val tvDetail: TextView = view.findViewById(R.id.tvCallDetailMe)
        val btnCallBack: TextView = view.findViewById(R.id.btnCallBackMe)
        val tvTime: TextView = view.findViewById(R.id.tvCallTimeMe)
        val ivStatus: ImageView = view.findViewById(R.id.ivCallStatusMe)
    }

    class CallOtherViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.rootCallOther)
        val tvDateDivider: TextView = view.findViewById(R.id.tvDateDivider)
        val tvAvatar: TextView = view.findViewById(R.id.tvCallAvatarOther)
        val layoutCallCard: LinearLayout = view.findViewById(R.id.layoutCallCardOther)
        val tvTitle: TextView = view.findViewById(R.id.tvCallTitleOther)
        val ivIcon: ImageView = view.findViewById(R.id.ivCallIconOther)
        val tvDetail: TextView = view.findViewById(R.id.tvCallDetailOther)
        val btnCallBack: TextView = view.findViewById(R.id.btnCallBackOther)
        val tvTime: TextView = view.findViewById(R.id.tvCallTimeOther)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_CALL_ME -> CallMeViewHolder(inflater.inflate(R.layout.item_message_call_me, parent, false))
            VIEW_TYPE_CALL_OTHER -> CallOtherViewHolder(inflater.inflate(R.layout.item_message_call_other, parent, false))
            VIEW_TYPE_ME -> MeViewHolder(inflater.inflate(R.layout.item_message_me, parent, false))
            else -> OtherViewHolder(inflater.inflate(R.layout.item_message_other, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val msg = displayedMessages[position]
        val prev = if (position > 0) displayedMessages[position - 1] else null
        val context = holder.itemView.context

        val dateLabel = formatDateDivider(msg.serverTime)
        val prevDateLabel = if (prev != null) formatDateDivider(prev.serverTime) else ""
        val showDateDivider = dateLabel.isNotBlank() && (prev == null || dateLabel != prevDateLabel)

        val shouldGroupWithPrev = !showDateDivider &&
            prev != null &&
            !msg.isMe &&
            !prev.isMe &&
            ((msg.safeSenderEmail().isNotBlank() && msg.safeSenderEmail() == prev.safeSenderEmail()) ||
                (msg.safeSenderEmail().isBlank() && msg.senderId.isNotBlank() && msg.senderId == prev.senderId)) &&
            (msg.serverTime - prev.serverTime) in 0L..120_000L

        val highlightColor = ContextCompat.getColor(context, R.color.soft_blue)
        val secondaryTextColor = ContextCompat.getColor(context, R.color.text_secondary)
        val mutedColor = ContextCompat.getColor(context, R.color.text_muted)
        val redColor = ContextCompat.getColor(context, R.color.call_red)
        val primaryColor = ContextCompat.getColor(context, R.color.colorPrimary)
        val lastOutgoingIndex = displayedMessages.indexOfLast { it.isMe }
        val isSeen = partnerReadAt > 0L && msg.serverTime > 0L && partnerReadAt >= msg.serverTime

        val rootBg = if (highlightedMessageId != null && msg.id == highlightedMessageId) {
            highlightColor
        } else {
            Color.TRANSPARENT
        }

        when (holder) {
            is CallMeViewHolder -> {
                holder.root.setBackgroundColor(rootBg)
                bindDateDivider(holder.tvDateDivider, showDateDivider, dateLabel)
                holder.tvTime.text = msg.timestamp
                val isVideo = msg.isVideoCall
                holder.tvTitle.text = if (isVideo) "Cuộc gọi video đi" else "Cuộc gọi thoại đi"

                val isConnected = msg.callStatus == "CONNECTED" || msg.callDurationSeconds > 0
                if (isConnected) {
                    holder.ivIcon.setImageResource(if (isVideo) R.drawable.ic_call_video_outgoing else R.drawable.ic_call_voice_outgoing)
                    holder.ivIcon.colorFilter = null
                    holder.tvDetail.text = formatCallDurationVietnamese(msg.callDurationSeconds)
                    holder.tvDetail.setTextColor(secondaryTextColor)
                } else {
                    when (msg.callStatus) {
                        "DECLINED" -> {
                            holder.ivIcon.setImageResource(R.drawable.ic_phone_missed)
                            holder.ivIcon.setColorFilter(redColor)
                            holder.tvDetail.text = "Đối phương bận máy"
                            holder.tvDetail.setTextColor(redColor)
                        }
                        "UNREACHABLE" -> {
                            holder.ivIcon.setImageResource(R.drawable.ic_phone_missed)
                            holder.ivIcon.setColorFilter(redColor)
                            holder.tvDetail.text = "Không liên lạc được"
                            holder.tvDetail.setTextColor(redColor)
                        }
                        "CANCELLED" -> {
                            holder.ivIcon.setImageResource(if (isVideo) R.drawable.ic_videocall else R.drawable.ic_calls)
                            holder.ivIcon.setColorFilter(secondaryTextColor)
                            holder.tvDetail.text = "Đã hủy cuộc gọi"
                            holder.tvDetail.setTextColor(secondaryTextColor)
                        }
                        else -> {
                            holder.ivIcon.setImageResource(R.drawable.ic_phone_missed)
                            holder.ivIcon.setColorFilter(redColor)
                            holder.tvDetail.text = "Đối phương không trả lời"
                            holder.tvDetail.setTextColor(redColor)
                        }
                    }
                }
                holder.ivStatus.setColorFilter(if (isSeen) primaryColor else mutedColor)
                holder.btnCallBack.setOnClickListener { onCallbackClicked?.invoke(msg.isVideoCall) }
                holder.layoutCallCard.setOnLongClickListener {
                    onMessageLongClick?.invoke(msg)
                    true
                }
            }
            is CallOtherViewHolder -> {
                holder.root.setBackgroundColor(rootBg)
                bindDateDivider(holder.tvDateDivider, showDateDivider, dateLabel)
                if (shouldGroupWithPrev) {
                    holder.tvAvatar.visibility = View.INVISIBLE
                } else {
                    holder.tvAvatar.visibility = View.VISIBLE
                    UiAppearanceHelper.applyAvatarStyle(holder.tvAvatar, msg.senderName)
                }
                holder.tvTime.text = msg.timestamp
                val isVideo = msg.isVideoCall
                val isConnected = msg.callStatus == "CONNECTED" || msg.callDurationSeconds > 0
                if (isConnected) {
                    holder.tvTitle.text = if (isVideo) "Cuộc gọi video đến" else "Cuộc gọi thoại đến"
                    holder.ivIcon.setImageResource(if (isVideo) R.drawable.ic_call_video_incoming else R.drawable.ic_call_voice_incoming)
                    holder.ivIcon.colorFilter = null
                    holder.tvDetail.text = formatCallDurationVietnamese(msg.callDurationSeconds)
                    holder.tvDetail.setTextColor(secondaryTextColor)
                } else {
                    holder.tvTitle.text = if (isVideo) "Cuộc gọi video nhỡ" else "Cuộc gọi nhỡ"
                    holder.ivIcon.setImageResource(R.drawable.ic_phone_missed)
                    holder.ivIcon.setColorFilter(redColor)
                    holder.tvDetail.text = if (msg.callStatus == "DECLINED") "Đã từ chối cuộc gọi" else "Cuộc gọi nhỡ"
                    holder.tvDetail.setTextColor(redColor)
                }
                holder.btnCallBack.setOnClickListener { onCallbackClicked?.invoke(msg.isVideoCall) }
                holder.layoutCallCard.setOnLongClickListener {
                    onMessageLongClick?.invoke(msg)
                    true
                }
            }
            is MeViewHolder -> {
                holder.root.setBackgroundColor(rootBg)
                bindDateDivider(holder.tvDateDivider, showDateDivider, dateLabel)
                val density = context.resources.displayMetrics.density
                val meTextColor = ContextCompat.getColor(context, R.color.chat_bubble_me_text)
                val meTimeColor = ContextCompat.getColor(context, R.color.chat_bubble_me_time)

                bindMessageContent(
                    context = context,
                    msg = msg,
                    bubble = holder.layoutBubble,
                    normalBubbleBg = R.drawable.bg_message_me,
                    replyQuote = holder.layoutReplyQuote,
                    replySender = holder.tvReplySender,
                    replyText = holder.tvReplyText,
                    cardImage = holder.cardImage,
                    ivImage = holder.ivImage,
                    layoutVoice = holder.layoutVoice,
                    btnVoicePlay = holder.btnVoicePlay,
                    pbVoiceProgress = holder.pbVoiceProgress,
                    tvVoiceDuration = holder.tvVoiceDuration,
                    tvText = holder.tvText,
                    tvTime = holder.tvTime,
                    tvReactionBadge = holder.tvReactionBadge,
                    normalTextColor = meTextColor,
                    normalTimeColor = meTimeColor,
                    mutedColor = mutedColor,
                    density = density
                )

                holder.ivCheck.visibility = if (msg.isRecalled) View.GONE else View.VISIBLE
                holder.ivCheck.setColorFilter(if (isSeen) primaryColor else meTimeColor)

                if (position == lastOutgoingIndex) {
                    holder.tvDeliveryStatus.visibility = View.VISIBLE
                    holder.tvDeliveryStatus.text = if (isSeen) "Đã xem" else "Đã gửi"
                } else {
                    holder.tvDeliveryStatus.visibility = View.GONE
                }
            }
            is OtherViewHolder -> {
                holder.root.setBackgroundColor(rootBg)
                bindDateDivider(holder.tvDateDivider, showDateDivider, dateLabel)
                if (shouldGroupWithPrev) {
                    holder.tvAvatar.visibility = View.INVISIBLE
                } else {
                    holder.tvAvatar.visibility = View.VISIBLE
                    UiAppearanceHelper.applyAvatarStyle(holder.tvAvatar, msg.senderName)
                }

                val density = context.resources.displayMetrics.density
                val otherTextColor = ContextCompat.getColor(context, R.color.text_primary)
                bindMessageContent(
                    context = context,
                    msg = msg,
                    bubble = holder.layoutBubble,
                    normalBubbleBg = R.drawable.bg_message_other,
                    replyQuote = holder.layoutReplyQuote,
                    replySender = holder.tvReplySender,
                    replyText = holder.tvReplyText,
                    cardImage = holder.cardImage,
                    ivImage = holder.ivImage,
                    layoutVoice = holder.layoutVoice,
                    btnVoicePlay = holder.btnVoicePlay,
                    pbVoiceProgress = holder.pbVoiceProgress,
                    tvVoiceDuration = holder.tvVoiceDuration,
                    tvText = holder.tvText,
                    tvTime = holder.tvTime,
                    tvReactionBadge = holder.tvReactionBadge,
                    normalTextColor = otherTextColor,
                    normalTimeColor = mutedColor,
                    mutedColor = mutedColor,
                    density = density
                )
            }
        }
    }

    private fun bindDateDivider(tv: TextView, show: Boolean, label: String) {
        if (show && label.isNotBlank()) {
            tv.visibility = View.VISIBLE
            tv.text = label
        } else {
            tv.visibility = View.GONE
        }
    }

    private fun bindMessageContent(
        context: Context,
        msg: Message,
        bubble: LinearLayout,
        normalBubbleBg: Int,
        replyQuote: LinearLayout,
        replySender: TextView,
        replyText: TextView,
        cardImage: CardView,
        ivImage: ImageView,
        layoutVoice: LinearLayout,
        btnVoicePlay: ImageView,
        pbVoiceProgress: ProgressBar,
        tvVoiceDuration: TextView,
        tvText: TextView,
        tvTime: TextView,
        tvReactionBadge: TextView,
        normalTextColor: Int,
        normalTimeColor: Int,
        mutedColor: Int,
        density: Float
    ) {
        tvTime.text = msg.timestamp

        // Always reset bubble appearance to prevent ViewHolder recycling artifacts
        bubble.setBackgroundResource(normalBubbleBg)
        bubble.elevation = 0.5f * density

        val longClickListener = View.OnLongClickListener {
            onMessageLongClick?.invoke(msg)
            true
        }
        bubble.setOnLongClickListener(longClickListener)
        cardImage.setOnLongClickListener(longClickListener)
        layoutVoice.setOnLongClickListener(longClickListener)
        btnVoicePlay.setOnLongClickListener(longClickListener)

        if (msg.isRecalled) {
            replyQuote.visibility = View.GONE
            cardImage.visibility = View.GONE
            layoutVoice.visibility = View.GONE
            tvReactionBadge.visibility = View.GONE
            tvText.visibility = View.VISIBLE
            tvText.text = "Tin nhắn đã được thu hồi"
            tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            tvText.setTypeface(null, Typeface.ITALIC)
            tvText.setTextColor(mutedColor)
            tvTime.setTextColor(mutedColor)
            return
        }

        // Reply quote
        if (!msg.replyToId.isNullOrBlank()) {
            replyQuote.visibility = View.VISIBLE
            replySender.text = msg.replyToSender?.ifBlank { "Tin nhắn" } ?: "Tin nhắn"
            replyText.text = msg.replyToText ?: ""
            replyQuote.setOnClickListener {
                onReplyQuoteClick?.invoke(msg.replyToId)
            }
        } else {
            replyQuote.visibility = View.GONE
            replyQuote.setOnClickListener(null)
        }

        // Sticker message
        if (msg.messageType == "sticker") {
            bubble.setBackgroundColor(Color.TRANSPARENT)
            bubble.elevation = 0f
            bubble.setPadding(0, 0, 0, 0)
            replyQuote.visibility = View.GONE
            cardImage.visibility = View.GONE
            layoutVoice.visibility = View.GONE
            tvText.visibility = View.VISIBLE
            tvText.text = msg.text
            tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 46f)
            tvText.setTypeface(null, Typeface.NORMAL)
            tvText.setTextColor(normalTextColor)
            tvTime.setTextColor(mutedColor)
        } else if (msg.messageType == "voice") {
            cardImage.visibility = View.GONE
            tvText.visibility = View.GONE
            layoutVoice.visibility = View.VISIBLE
            val isPlaying = playingVoiceMessageId == msg.id
            btnVoicePlay.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            pbVoiceProgress.progress = if (isPlaying) playingVoiceProgress else 0
            tvVoiceDuration.text = formatVoiceDuration(msg.audioDurationSeconds)
            tvTime.setTextColor(normalTimeColor)
            btnVoicePlay.setOnClickListener { onVoicePlayClick?.invoke(msg) }
            layoutVoice.setOnClickListener { onVoicePlayClick?.invoke(msg) }
        } else {
            layoutVoice.visibility = View.GONE
            val imageUrl = msg.mediaUrl ?: extractImageUrl(msg.text)
            tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            tvText.setTypeface(null, Typeface.NORMAL)
            tvText.setTextColor(normalTextColor)
            tvTime.setTextColor(normalTimeColor)

            if (!imageUrl.isNullOrBlank()) {
                cardImage.visibility = View.VISIBLE
                loadImageAsync(ivImage, imageUrl)
                if (msg.text.startsWith("📷") || msg.text == imageUrl) {
                    tvText.visibility = View.GONE
                } else {
                    tvText.visibility = View.VISIBLE
                    tvText.text = msg.text
                }
                cardImage.setOnClickListener {
                    showFullscreenImage(context, imageUrl)
                }
            } else {
                cardImage.visibility = View.GONE
                cardImage.setOnClickListener(null)
                tvText.visibility = View.VISIBLE
                tvText.text = msg.text
            }
        }

        // Reactions badge
        val reactions = msg.safeReactions()
        if (reactions.isNotEmpty()) {
            val emojis = reactions.values.filter { it.isNotBlank() }.distinct().take(3).joinToString("")
            val label = if (reactions.size > 1) "$emojis ${reactions.size}" else emojis
            tvReactionBadge.text = label
            tvReactionBadge.visibility = View.VISIBLE
        } else {
            tvReactionBadge.visibility = View.GONE
        }
    }

    private fun extractImageUrl(text: String): String? {
        if (text.startsWith("📷 [Hình ảnh]: ")) {
            return text.removePrefix("📷 [Hình ảnh]: ").trim()
        }
        if (text.startsWith("http://") || text.startsWith("https://") || text.startsWith("content://") || text.startsWith("/")) {
            if (text.endsWith(".jpg") || text.endsWith(".png") || text.endsWith(".jpeg") || text.contains("cloudinary")) {
                return text
            }
        }
        return null
    }

    override fun getItemCount(): Int = displayedMessages.size

    fun getMessagesSnapshot(): List<Message> = displayedMessages.toList()

    fun addMessage(message: Message) {
        val existingIdx = displayedMessages.indexOfFirst { it.id == message.id }
        if (existingIdx >= 0) {
            displayedMessages[existingIdx] = message
            notifyItemChanged(existingIdx)
        } else {
            displayedMessages.add(message)
            notifyItemInserted(displayedMessages.size - 1)
        }
    }

    fun submitMessages(newMessages: List<Message>) {
        displayedMessages.clear()
        displayedMessages.addAll(newMessages)
        notifyDataSetChanged()
    }

    fun setMessages(newMessages: List<Message>) {
        submitMessages(newMessages)
    }

    fun setPartnerReadAt(readAtMs: Long) {
        if (partnerReadAt != readAtMs) {
            partnerReadAt = readAtMs
            notifyDataSetChanged()
        }
    }

    fun setHighlightedMessage(messageId: String?) {
        val prevId = highlightedMessageId
        highlightedMessageId = messageId
        if (prevId != null) {
            val prevIdx = displayedMessages.indexOfFirst { it.id == prevId }
            if (prevIdx >= 0) notifyItemChanged(prevIdx)
        }
        if (messageId != null) {
            val newIdx = displayedMessages.indexOfFirst { it.id == messageId }
            if (newIdx >= 0) notifyItemChanged(newIdx)
        }
    }

    fun setVoicePlaybackState(playingMessageId: String?, progressPercent: Int) {
        val prevId = playingVoiceMessageId
        playingVoiceMessageId = playingMessageId
        playingVoiceProgress = progressPercent.coerceIn(0, 100)
        if (prevId != null && prevId != playingMessageId) {
            val prevIdx = displayedMessages.indexOfFirst { it.id == prevId }
            if (prevIdx >= 0) notifyItemChanged(prevIdx)
        }
        if (playingMessageId != null) {
            val curIdx = displayedMessages.indexOfFirst { it.id == playingMessageId }
            if (curIdx >= 0) notifyItemChanged(curIdx)
        }
    }
}
