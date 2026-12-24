package com.vhn.connectx.model

data class User(
    val id: String,
    val displayName: String,
    val email: String,
    val avatarUrl: String = "",
    val isOnline: Boolean = true
)

data class FriendRequest(
    val id: String,
    val senderId: String,
    val senderName: String,
    val senderEmail: String,
    val receiverEmail: String,
    val timestamp: String,
    val status: String = "PENDING", // "PENDING", "ACCEPTED", "REJECTED"
    val receiverName: String = ""
)

data class Conversation(
    val id: String,
    val title: String,
    val lastMessage: String,
    val timestamp: String,
    val unreadCount: Int = 0,
    val isGroup: Boolean = false,
    val avatarInitial: String = title.take(1).uppercase(),
    val lastServerTime: Long = 0L,
    val lastSenderEmail: String? = null
)

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestamp: String,
    val isMe: Boolean,
    val mediaUrl: String? = null,
    val messageType: String = "text", // "text", "image", "video", "call", "file", "voice", "sticker"
    val callId: String? = null,
    val isVideoCall: Boolean = false,
    val callStatus: String? = null, // "CONNECTED", "MISSED", "DECLINED", "UNREACHABLE", "CANCELLED", "ENDED"
    val callDurationSeconds: Int = 0,
    val senderEmail: String? = null,
    val serverTime: Long = System.currentTimeMillis(),
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    val isRecalled: Boolean = false,
    val reactions: Map<String, String>? = null,
    val audioDurationSeconds: Int = 0
) {
    fun safeReactions(): Map<String, String> = reactions ?: emptyMap()

    fun safeSenderEmail(): String = (senderEmail ?: "").trim().lowercase()

    fun previewSummary(): String {
        if (isRecalled) return "Tin nhắn đã được thu hồi"
        return when (messageType) {
            "image" -> "📷 Hình ảnh"
            "voice" -> "🎤 Tin nhắn thoại"
            "call" -> if (isVideoCall) "📹 Cuộc gọi video" else "📞 Cuộc gọi thoại"
            "sticker" -> text.ifBlank { "Nhãn dán" }
            else -> text
        }
    }
}

data class CallHistoryItem(
    val id: String,
    val contactName: String,
    val timestamp: String,
    val isVideo: Boolean = false,
    val isIncoming: Boolean = true,
    val status: String = "CONNECTED", // "CONNECTED", "MISSED", "UNREACHABLE", "DECLINED", "CANCELLED"
    val durationSeconds: Int = 0,
    val contactEmail: String = ""
)

data class GroupedCallHistory(
    val contactName: String,
    val contactEmail: String,
    val calls: MutableList<CallHistoryItem> = mutableListOf()
) {
    val latestCall: CallHistoryItem get() = calls.first()
    val totalCount: Int get() = calls.size
    val hasMissedCall: Boolean get() = calls.any { it.status == "MISSED" || it.status == "UNREACHABLE" }
}

