package com.vhn.connectx.net

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.vhn.connectx.model.FriendRequest
import com.vhn.connectx.model.Message

object FirebaseSyncManager {

    private const val TAG = "FirebaseSyncManager"
    private val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance()
    }

    /**
     * Save/Update User Profile to Cloud Firestore (collection "users").
     * Đảm bảo tên tài khoản Google (displayName), email, avatarUrl luôn được đồng bộ lên Cloud để bạn bè lấy đúng tên.
     */
    fun saveUserProfile(user: com.vhn.connectx.model.User) {
        val cleanEmail = user.email.trim().lowercase()
        if (cleanEmail.isBlank()) return
        val data = hashMapOf(
            "id" to user.id,
            "displayName" to user.displayName,
            "email" to cleanEmail,
            "avatarUrl" to user.avatarUrl,
            "updatedAt" to System.currentTimeMillis()
        )
        firestore.collection("users")
            .document(cleanEmail)
            .set(data, com.google.firebase.firestore.SetOptions.merge())
            .addOnSuccessListener {
                Log.i(TAG, "Saved user profile to Firestore: $cleanEmail -> ${user.displayName}")
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed saving user profile to Firestore: ${e.message}")
            }
    }

    /**
     * Lấy thông tin tài khoản Google của người dùng từ Cloud Firestore (collection "users").
     */
    fun getUserProfile(email: String, onResult: (com.vhn.connectx.model.User?) -> Unit) {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank()) {
            onResult(null)
            return
        }
        firestore.collection("users")
            .document(cleanEmail)
            .get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    val displayName = doc.getString("displayName")?.trim()?.ifBlank { null }
                        ?: cleanEmail.substringBefore("@")
                    val id = doc.getString("id") ?: "u_${cleanEmail.hashCode()}"
                    val avatarUrl = doc.getString("avatarUrl") ?: ""
                    onResult(com.vhn.connectx.model.User(id = id, displayName = displayName, email = cleanEmail, avatarUrl = avatarUrl, isOnline = true))
                } else {
                    onResult(null)
                }
            }
            .addOnFailureListener {
                onResult(null)
            }
    }

    /**
     * Send Friend Request to Cloud Firestore so the recipient receives it instantly online.
     */
    fun sendFriendRequest(req: FriendRequest, onComplete: (Boolean) -> Unit) {
        val data = hashMapOf(
            "id" to req.id,
            "senderId" to req.senderId,
            "senderName" to req.senderName,
            "senderEmail" to req.senderEmail.trim().lowercase(),
            "receiverEmail" to req.receiverEmail.trim().lowercase(),
            "receiverName" to req.receiverName,
            "timestamp" to req.timestamp,
            "status" to req.status,
            "createdTime" to System.currentTimeMillis()
        )

        firestore.collection("friend_requests")
            .document(req.id)
            .set(data)
            .addOnSuccessListener {
                Log.i(TAG, "Friend request successfully uploaded to Firestore: ${req.id}")
                onComplete(true)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to upload friend request to Firestore: ${e.message}")
                onComplete(false)
            }
    }

    /**
     * Listen in REAL-TIME for incoming friend requests AND accepted friend requests.
     */
    fun listenFriendRequests(
        myEmail: String,
        onIncomingUpdate: (List<FriendRequest>) -> Unit,
        onAcceptedUpdate: (List<FriendRequest>) -> Unit
    ): Pair<ListenerRegistration?, ListenerRegistration?> {
        val cleanEmail = myEmail.trim().lowercase()
        if (cleanEmail.isBlank()) return Pair(null, null)

        // 1. Where I am receiver:
        // - status == PENDING -> Incoming request to be accepted/declined
        // - status == ACCEPTED -> Previously accepted friendship, partner is the sender
        val incomingListener = try {
            firestore.collection("friend_requests")
                .whereEqualTo("receiverEmail", cleanEmail)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "Friend requests listen failed: ${error.message}")
                        return@addSnapshotListener
                    }

                    if (snapshot != null) {
                        val pendingList = mutableListOf<FriendRequest>()
                        val acceptedList = mutableListOf<FriendRequest>()
                        for (doc in snapshot.documents) {
                            val id = doc.getString("id") ?: doc.id
                            val senderId = doc.getString("senderId") ?: ""
                            val senderName = doc.getString("senderName") ?: ""
                            val senderEmail = doc.getString("senderEmail") ?: ""
                            val receiverEmail = doc.getString("receiverEmail") ?: ""
                            val receiverName = doc.getString("receiverName") ?: ""
                            val timestamp = doc.getString("timestamp") ?: ""
                            val status = doc.getString("status") ?: "PENDING"

                            val req = FriendRequest(
                                id = id,
                                senderId = senderId,
                                senderName = senderName,
                                senderEmail = senderEmail,
                                receiverEmail = receiverEmail,
                                timestamp = timestamp,
                                status = status,
                                receiverName = receiverName
                            )

                            if (status == "PENDING") {
                                pendingList.add(req)
                            } else if (status == "ACCEPTED") {
                                acceptedList.add(req)
                            }
                        }
                        onIncomingUpdate(pendingList)
                        if (acceptedList.isNotEmpty()) {
                            onAcceptedUpdate(acceptedList)
                        }
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register incoming friend requests listener", e)
            null
        }

        // 2. Where I am sender:
        // - status == ACCEPTED -> Partner (receiver) accepted my request!
        val acceptedListener = try {
            firestore.collection("friend_requests")
                .whereEqualTo("senderEmail", cleanEmail)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "Accepted requests listen failed: ${error.message}")
                        return@addSnapshotListener
                    }

                    if (snapshot != null) {
                        val acceptedList = mutableListOf<FriendRequest>()
                        for (doc in snapshot.documents) {
                            val id = doc.getString("id") ?: doc.id
                            val senderId = doc.getString("senderId") ?: ""
                            val senderName = doc.getString("senderName") ?: ""
                            val senderEmail = doc.getString("senderEmail") ?: ""
                            val receiverEmail = doc.getString("receiverEmail") ?: ""
                            val receiverName = doc.getString("receiverName") ?: receiverEmail.substringBefore("@")
                            val timestamp = doc.getString("timestamp") ?: ""
                            val status = doc.getString("status") ?: "PENDING"

                            if (status == "ACCEPTED") {
                                acceptedList.add(
                                    FriendRequest(
                                        id = id,
                                        senderId = senderId,
                                        senderName = senderName,
                                        senderEmail = senderEmail,
                                        receiverEmail = receiverEmail,
                                        timestamp = timestamp,
                                        status = status,
                                        receiverName = receiverName
                                    )
                                )
                            }
                        }
                        if (acceptedList.isNotEmpty()) {
                            onAcceptedUpdate(acceptedList)
                        }
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register accepted requests listener", e)
            null
        }

        return Pair(incomingListener, acceptedListener)
    }

    /**
     * Đồng bộ toàn bộ danh bạ bạn bè và lời mời kết bạn từ Cloud Firestore.
     * Đảm bảo dù gỡ cài đặt app, đổi máy hay xóa dữ liệu thì đăng nhập lại vẫn phục hồi 100% bạn bè.
     */
    fun syncCloudContactsAndFriendships(
        myEmail: String,
        onContactFound: (com.vhn.connectx.model.User) -> Unit,
        onPendingFound: (FriendRequest) -> Unit,
        onFinished: () -> Unit
    ) {
        val cleanEmail = myEmail.trim().lowercase()
        if (cleanEmail.isBlank()) {
            onFinished()
            return
        }

        var remainingTasks = 3
        val checkDone = {
            remainingTasks--
            if (remainingTasks <= 0) {
                onFinished()
            }
        }

        // 1. Đồng bộ từ subcollection contacts
        firestore.collection("users").document(cleanEmail).collection("contacts")
            .get()
            .addOnSuccessListener { snapshot ->
                for (doc in snapshot.documents) {
                    val email = doc.getString("email") ?: doc.id
                    val displayName = doc.getString("displayName") ?: email.substringBefore("@")
                    val id = doc.getString("id") ?: "u_${email.hashCode()}"
                    if (email.isNotBlank() && !email.equals(cleanEmail, ignoreCase = true)) {
                        onContactFound(com.vhn.connectx.model.User(id = id, displayName = displayName, email = email, isOnline = true))
                    }
                }
                checkDone()
            }
            .addOnFailureListener { checkDone() }

        // 2. Đồng bộ các lời mời mà tôi là người nhận (receiver)
        firestore.collection("friend_requests")
            .whereEqualTo("receiverEmail", cleanEmail)
            .get()
            .addOnSuccessListener { snapshot ->
                for (doc in snapshot.documents) {
                    val status = doc.getString("status") ?: "PENDING"
                    val senderEmail = doc.getString("senderEmail")?.trim()?.lowercase() ?: ""
                    val senderName = doc.getString("senderName") ?: senderEmail.substringBefore("@")
                    val senderId = doc.getString("senderId") ?: "u_${senderEmail.hashCode()}"
                    val id = doc.getString("id") ?: doc.id
                    val timestamp = doc.getString("timestamp") ?: ""

                    if (status == "ACCEPTED" && senderEmail.isNotBlank()) {
                        onContactFound(com.vhn.connectx.model.User(id = senderId, displayName = senderName, email = senderEmail, isOnline = true))
                    } else if (status == "PENDING" && senderEmail.isNotBlank()) {
                        val receiverName = doc.getString("receiverName") ?: ""
                        onPendingFound(
                            FriendRequest(
                                id = id,
                                senderId = senderId,
                                senderName = senderName,
                                senderEmail = senderEmail,
                                receiverEmail = cleanEmail,
                                timestamp = timestamp,
                                status = status,
                                receiverName = receiverName
                            )
                        )
                    }
                }
                checkDone()
            }
            .addOnFailureListener { checkDone() }

        // 3. Đồng bộ các lời mời mà tôi gửi đi (sender) và đã được đồng ý
        firestore.collection("friend_requests")
            .whereEqualTo("senderEmail", cleanEmail)
            .get()
            .addOnSuccessListener { snapshot ->
                for (doc in snapshot.documents) {
                    val status = doc.getString("status") ?: "PENDING"
                    val receiverEmail = doc.getString("receiverEmail")?.trim()?.lowercase() ?: ""
                    val receiverName = doc.getString("receiverName") ?: receiverEmail.substringBefore("@")

                    if (status == "ACCEPTED" && receiverEmail.isNotBlank()) {
                        onContactFound(
                            com.vhn.connectx.model.User(
                                id = "u_${receiverEmail.hashCode()}",
                                displayName = receiverName,
                                email = receiverEmail,
                                isOnline = true
                            )
                        )
                    }
                }
                checkDone()
            }
            .addOnFailureListener { checkDone() }
    }

    /**
     * Respond to Friend Request (ACCEPTED or REJECTED) on Cloud Firestore.
     */
    fun respondFriendRequest(
        reqId: String,
        status: String,
        myDisplayName: String,
        onComplete: (Boolean) -> Unit
    ) {
        val updates = hashMapOf<String, Any>(
            "status" to status,
            "receiverName" to myDisplayName
        )
        firestore.collection("friend_requests")
            .document(reqId)
            .update(updates)
            .addOnSuccessListener {
                Log.i(TAG, "Friend request $reqId marked as $status on Firestore")
                if (status == "ACCEPTED") {
                    firestore.collection("friend_requests").document(reqId).get()
                        .addOnSuccessListener { doc ->
                            val sEmail = doc.getString("senderEmail")?.trim()?.lowercase() ?: ""
                            val sName = doc.getString("senderName") ?: sEmail.substringBefore("@")
                            val rEmail = doc.getString("receiverEmail")?.trim()?.lowercase() ?: ""
                            val rName = myDisplayName.ifBlank { rEmail.substringBefore("@") }
                            if (sEmail.isNotBlank() && rEmail.isNotBlank()) {
                                saveBilateralCloudContact(sEmail, sName, rEmail, rName)
                            }
                        }
                }
                onComplete(true)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to update friend request status: ${e.message}")
                onComplete(false)
            }
    }

    private fun saveBilateralCloudContact(user1Email: String, user1Name: String, user2Email: String, user2Name: String) {
        val contactForUser1 = hashMapOf(
            "email" to user2Email,
            "displayName" to user2Name,
            "id" to "u_${user2Email.hashCode()}",
            "updatedAt" to System.currentTimeMillis()
        )
        val contactForUser2 = hashMapOf(
            "email" to user1Email,
            "displayName" to user1Name,
            "id" to "u_${user1Email.hashCode()}",
            "updatedAt" to System.currentTimeMillis()
        )

        firestore.collection("users").document(user1Email).collection("contacts").document(user2Email)
            .set(contactForUser1, com.google.firebase.firestore.SetOptions.merge())
        firestore.collection("users").document(user2Email).collection("contacts").document(user1Email)
            .set(contactForUser2, com.google.firebase.firestore.SetOptions.merge())
    }

    fun sanitizeEmailKey(email: String): String {
        return email.trim().lowercase().replace("[^a-zA-Z0-9]".toRegex(), "_")
    }

    /**
     * Send Message to Cloud Firestore for real-time delivery across any network (Wi-Fi, 4G, 5G).
     */
    fun sendMessage(convId: String, message: Message, onComplete: (Boolean) -> Unit) {
        val serverTime = if (message.serverTime > 0L) message.serverTime else System.currentTimeMillis()
        val cleanSenderEmail = message.safeSenderEmail()
        val data = hashMapOf<String, Any>(
            "id" to message.id,
            "conversationId" to convId,
            "senderId" to message.senderId,
            "senderName" to message.senderName,
            "senderEmail" to cleanSenderEmail,
            "text" to message.text,
            "timestamp" to message.timestamp,
            "mediaUrl" to (message.mediaUrl ?: ""),
            "messageType" to message.messageType,
            "callId" to (message.callId ?: ""),
            "isVideoCall" to message.isVideoCall,
            "callStatus" to (message.callStatus ?: ""),
            "callDurationSeconds" to message.callDurationSeconds,
            "serverTime" to serverTime,
            "replyToId" to (message.replyToId ?: ""),
            "replyToSender" to (message.replyToSender ?: ""),
            "replyToText" to (message.replyToText ?: ""),
            "isRecalled" to message.isRecalled,
            "reactions" to message.safeReactions(),
            "audioDurationSeconds" to message.audioDurationSeconds
        )

        val summaryText = message.previewSummary()

        // 1. Update Conversation document summary
        val convSummary = hashMapOf<String, Any>(
            "id" to convId,
            "lastMessage" to summaryText,
            "lastMessageSender" to message.senderName,
            "lastMessageSenderEmail" to cleanSenderEmail,
            "lastTimestamp" to message.timestamp,
            "lastServerTime" to serverTime,
            "lastMessageId" to message.id
        )
        firestore.collection("conversations")
            .document(convId)
            .set(convSummary, com.google.firebase.firestore.SetOptions.merge())

        // 2. Add message to subcollection
        firestore.collection("conversations")
            .document(convId)
            .collection("messages")
            .document(message.id)
            .set(data)
            .addOnSuccessListener {
                Log.i(TAG, "Message uploaded to Firestore: ${message.id}")
                onComplete(true)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed uploading message to Firestore: ${e.message}")
                onComplete(false)
            }
    }

    /**
     * Ghi nhận lịch sử cuộc gọi trực tiếp vào khung chat giữa 2 người (tương tự Zalo).
     */
    fun recordCallMessage(
        convId: String,
        callId: String,
        callerId: String,
        callerName: String,
        callerEmail: String,
        isVideo: Boolean,
        callStatus: String,
        durationSeconds: Int,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        if (convId.isBlank() || callId.isBlank()) return
        val messageId = "call_msg_$callId"
        val serverTime = System.currentTimeMillis()
        val cleanCallerEmail = callerEmail.trim().lowercase()
        val timeFormat = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())

        val summaryText = if (isVideo) {
            if (callStatus == "MISSED") "📹 Cuộc gọi video nhỡ" else "📹 Cuộc gọi video"
        } else {
            if (callStatus == "MISSED") "📞 Cuộc gọi nhỡ" else "📞 Cuộc gọi thoại"
        }

        val data = hashMapOf<String, Any>(
            "id" to messageId,
            "conversationId" to convId,
            "senderId" to callerId,
            "senderName" to callerName,
            "senderEmail" to cleanCallerEmail,
            "text" to if (isVideo) "Cuộc gọi video" else "Cuộc gọi thoại",
            "timestamp" to timeFormat,
            "mediaUrl" to "",
            "messageType" to "call",
            "callId" to callId,
            "isVideoCall" to isVideo,
            "callStatus" to callStatus,
            "callDurationSeconds" to durationSeconds,
            "serverTime" to serverTime
        )

        val convSummary = hashMapOf<String, Any>(
            "id" to convId,
            "lastMessage" to summaryText,
            "lastMessageSender" to callerName,
            "lastMessageSenderEmail" to cleanCallerEmail,
            "lastTimestamp" to timeFormat,
            "lastServerTime" to serverTime,
            "lastMessageId" to messageId
        )

        firestore.collection("conversations")
            .document(convId)
            .set(convSummary, com.google.firebase.firestore.SetOptions.merge())

        firestore.collection("conversations")
            .document(convId)
            .collection("messages")
            .document(messageId)
            .set(data, com.google.firebase.firestore.SetOptions.merge())
            .addOnSuccessListener {
                Log.i(TAG, "Call log message successfully recorded: $messageId in $convId")
                onComplete?.invoke(true)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed recording call log message: ${e.message}")
                onComplete?.invoke(false)
            }
    }

    /**
     * Listen in REAL-TIME for messages in a conversation.
     */
    fun listenMessages(
        convId: String,
        currentUserId: String,
        currentUserEmail: String = "",
        onUpdate: (List<Message>) -> Unit
    ): ListenerRegistration? {
        val cleanMyEmail = currentUserEmail.trim().lowercase()
        return try {
            firestore.collection("conversations")
                .document(convId)
                .collection("messages")
                .orderBy("serverTime", Query.Direction.ASCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "Messages snapshot listener error: ${error.message}")
                        return@addSnapshotListener
                    }

                    if (snapshot != null) {
                        val list = mutableListOf<Message>()
                        for (doc in snapshot.documents) {
                            val id = doc.getString("id") ?: doc.id
                            val conversationId = doc.getString("conversationId") ?: convId
                            val senderId = doc.getString("senderId") ?: ""
                            val senderName = doc.getString("senderName") ?: ""
                            val senderEmail = doc.getString("senderEmail")?.trim()?.lowercase()
                            val text = doc.getString("text") ?: ""
                            val timestamp = doc.getString("timestamp") ?: ""
                            val mediaUrl = doc.getString("mediaUrl").takeIf { !it.isNullOrBlank() }
                            val messageType = doc.getString("messageType") ?: "text"
                            val callId = doc.getString("callId")
                            val isVideoCall = doc.getBoolean("isVideoCall") ?: false
                            val callStatus = doc.getString("callStatus")
                            val callDurationSeconds = doc.getLong("callDurationSeconds")?.toInt() ?: 0
                            val serverTime = doc.getLong("serverTime") ?: 0L
                            val replyToId = doc.getString("replyToId")?.takeIf { it.isNotBlank() }
                            val replyToSender = doc.getString("replyToSender")?.takeIf { it.isNotBlank() }
                            val replyToText = doc.getString("replyToText")?.takeIf { it.isNotBlank() }
                            val isRecalled = doc.getBoolean("isRecalled") ?: false
                            val audioDurationSeconds = doc.getLong("audioDurationSeconds")?.toInt() ?: 0

                            val rawReactions = doc.get("reactions") as? Map<*, *>
                            val parsedReactions = mutableMapOf<String, String>()
                            rawReactions?.forEach { (k, v) ->
                                val keyStr = k as? String
                                val valStr = v as? String
                                if (!keyStr.isNullOrBlank() && !valStr.isNullOrBlank()) {
                                    parsedReactions[keyStr] = valStr
                                }
                            }

                            val cleanSenderEmail = senderEmail ?: ""
                            val isMe = (senderId.isNotBlank() && senderId == currentUserId) ||
                                (cleanMyEmail.isNotBlank() && cleanSenderEmail.isNotBlank() && cleanSenderEmail == cleanMyEmail)

                            list.add(
                                Message(
                                    id = id,
                                    conversationId = conversationId,
                                    senderId = senderId,
                                    senderName = senderName,
                                    text = text,
                                    timestamp = timestamp,
                                    isMe = isMe,
                                    mediaUrl = mediaUrl,
                                    messageType = messageType,
                                    callId = callId,
                                    isVideoCall = isVideoCall,
                                    callStatus = callStatus,
                                    callDurationSeconds = callDurationSeconds,
                                    senderEmail = cleanSenderEmail.ifBlank { null },
                                    serverTime = serverTime,
                                    replyToId = replyToId,
                                    replyToSender = replyToSender,
                                    replyToText = replyToText,
                                    isRecalled = isRecalled,
                                    reactions = parsedReactions.ifEmpty { null },
                                    audioDurationSeconds = audioDurationSeconds
                                )
                            )
                        }
                        list.sortBy { it.serverTime }
                        onUpdate(list)
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register messages listener", e)
            null
        }
    }

    fun recallMessage(
        convId: String,
        messageId: String,
        isLatestMessage: Boolean,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        if (convId.isBlank() || messageId.isBlank()) {
            onComplete?.invoke(false)
            return
        }
        val updates = hashMapOf<String, Any>(
            "isRecalled" to true,
            "text" to "Tin nhắn đã được thu hồi",
            "mediaUrl" to "",
            "reactions" to emptyMap<String, String>()
        )
        firestore.collection("conversations")
            .document(convId)
            .collection("messages")
            .document(messageId)
            .set(updates, com.google.firebase.firestore.SetOptions.merge())
            .addOnSuccessListener {
                if (isLatestMessage) {
                    firestore.collection("conversations")
                        .document(convId)
                        .set(
                            mapOf("lastMessage" to "Tin nhắn đã được thu hồi"),
                            com.google.firebase.firestore.SetOptions.merge()
                        )
                }
                onComplete?.invoke(true)
            }
            .addOnFailureListener {
                onComplete?.invoke(false)
            }
    }

    fun toggleMessageReaction(
        convId: String,
        messageId: String,
        userEmail: String,
        emoji: String,
        currentReactions: Map<String, String>,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        val key = sanitizeEmailKey(userEmail)
        if (convId.isBlank() || messageId.isBlank() || key.isBlank()) {
            onComplete?.invoke(false)
            return
        }
        val docRef = firestore.collection("conversations")
            .document(convId)
            .collection("messages")
            .document(messageId)

        val removing = currentReactions[key] == emoji
        val fieldPath = com.google.firebase.firestore.FieldPath.of("reactions", key)
        val fieldValue: Any = if (removing) com.google.firebase.firestore.FieldValue.delete() else emoji

        docRef.update(fieldPath, fieldValue)
            .addOnSuccessListener { onComplete?.invoke(true) }
            .addOnFailureListener {
                val updated = currentReactions.toMutableMap()
                if (removing) {
                    updated.remove(key)
                } else {
                    updated[key] = emoji
                }
                docRef.set(mapOf("reactions" to updated), com.google.firebase.firestore.SetOptions.merge())
                    .addOnSuccessListener { onComplete?.invoke(true) }
                    .addOnFailureListener { onComplete?.invoke(false) }
            }
    }

    fun setTypingStatus(convId: String, myEmail: String, isTyping: Boolean) {
        val key = sanitizeEmailKey(myEmail)
        if (convId.isBlank() || key.isBlank()) return
        val ts = if (isTyping) System.currentTimeMillis() else 0L
        firestore.collection("conversations")
            .document(convId)
            .set(
                mapOf("typing" to mapOf(key to ts)),
                com.google.firebase.firestore.SetOptions.merge()
            )
    }

    fun markConversationRead(convId: String, myEmail: String, readAtMs: Long = System.currentTimeMillis()) {
        val key = sanitizeEmailKey(myEmail)
        if (convId.isBlank() || key.isBlank()) return
        firestore.collection("conversations")
            .document(convId)
            .set(
                mapOf("readAt" to mapOf(key to readAtMs)),
                com.google.firebase.firestore.SetOptions.merge()
            )
    }

    fun pinMessage(convId: String, message: Message?) {
        if (convId.isBlank()) return
        val data = if (message == null) {
            mapOf(
                "pinnedMessageId" to "",
                "pinnedMessageSender" to "",
                "pinnedMessageText" to ""
            )
        } else {
            mapOf(
                "pinnedMessageId" to message.id,
                "pinnedMessageSender" to message.senderName,
                "pinnedMessageText" to message.previewSummary()
            )
        }
        firestore.collection("conversations")
            .document(convId)
            .set(data, com.google.firebase.firestore.SetOptions.merge())
    }

    fun listenConversationMeta(
        convId: String,
        partnerEmail: String,
        onMetaUpdate: (
            partnerIsTyping: Boolean,
            partnerReadAt: Long,
            pinnedId: String,
            pinnedSender: String,
            pinnedText: String
        ) -> Unit
    ): ListenerRegistration? {
        if (convId.isBlank()) return null
        val partnerKey = sanitizeEmailKey(partnerEmail)
        return try {
            firestore.collection("conversations")
                .document(convId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener
                    val typingMap = snapshot.get("typing") as? Map<*, *>
                    val typingTs = if (partnerKey.isNotBlank()) {
                        (typingMap?.get(partnerKey) as? Number)?.toLong() ?: 0L
                    } else 0L
                    val now = System.currentTimeMillis()
                    val partnerIsTyping = typingTs > 0L && (now - typingTs) in -5000L..8000L

                    val readAtMap = snapshot.get("readAt") as? Map<*, *>
                    val partnerReadAt = if (partnerKey.isNotBlank()) {
                        (readAtMap?.get(partnerKey) as? Number)?.toLong() ?: 0L
                    } else 0L

                    val pinnedId = snapshot.getString("pinnedMessageId") ?: ""
                    val pinnedSender = snapshot.getString("pinnedMessageSender") ?: ""
                    val pinnedText = snapshot.getString("pinnedMessageText") ?: ""

                    onMetaUpdate(partnerIsTyping, partnerReadAt, pinnedId, pinnedSender, pinnedText)
                }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Listen in REAL-TIME for conversation summary update with senderEmail & lastServerTime.
     */
    fun listenConversationSummaryFull(
        convId: String,
        onUpdate: (lastMsg: String, lastTime: String, senderName: String, senderEmail: String, lastServerTime: Long) -> Unit
    ): ListenerRegistration? {
        return try {
            firestore.collection("conversations")
                .document(convId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener
                    val lastMsg = snapshot.getString("lastMessage") ?: ""
                    val lastTime = snapshot.getString("lastTimestamp") ?: ""
                    val senderName = snapshot.getString("lastMessageSender") ?: ""
                    val senderEmail = snapshot.getString("lastMessageSenderEmail")?.trim()?.lowercase() ?: ""
                    val lastServerTime = snapshot.getLong("lastServerTime") ?: 0L
                    if (lastMsg.isNotBlank()) {
                        onUpdate(lastMsg, lastTime, senderName, senderEmail, lastServerTime)
                    }
                }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Listen in REAL-TIME for conversation summary update (to show in HomeActivity chats tab).
     */
    fun listenConversationSummary(
        convId: String,
        onUpdate: (lastMsg: String, lastTime: String, senderName: String) -> Unit
    ): ListenerRegistration? {
        return listenConversationSummaryFull(convId) { lastMsg, lastTime, senderName, _, _ ->
            onUpdate(lastMsg, lastTime, senderName)
        }
    }

    /**
     * Call Signaling: Khởi tạo cuộc gọi và gửi thông báo đổ chuông đến máy người nhận.
     */
    fun initiateCall(
        callId: String,
        callerEmail: String,
        callerName: String,
        calleeEmail: String,
        isVideo: Boolean,
        onComplete: (Boolean) -> Unit
    ) {
        val cleanCallerEmail = callerEmail.trim().lowercase()
        val cleanCalleeEmail = calleeEmail.trim().lowercase()

        // Huỷ các cuộc gọi cũ chưa hoàn tất giữa 2 người để tránh xung đột
        firestore.collection("active_calls")
            .whereEqualTo("calleeEmail", cleanCalleeEmail)
            .whereEqualTo("callerEmail", cleanCallerEmail)
            .whereEqualTo("status", "RINGING")
            .get()
            .addOnSuccessListener { querySnapshot ->
                for (doc in querySnapshot.documents) {
                    if (doc.id != callId) {
                        doc.reference.update("status", "CANCELLED")
                    }
                }
            }

        val callData = hashMapOf(
            "id" to callId,
            "callerEmail" to cleanCallerEmail,
            "callerName" to callerName,
            "calleeEmail" to cleanCalleeEmail,
            "isVideo" to isVideo,
            "status" to "RINGING", // "RINGING", "ACCEPTED", "DECLINED", "ENDED", "MISSED", "UNREACHABLE", "CANCELLED"
            "isRinging" to false, // Sẽ chuyển sang true khi máy người nhận thực sự nhận lệnh và bắt đầu đổ chuông
            "createdAt" to System.currentTimeMillis()
        )

        firestore.collection("active_calls")
            .document(callId)
            .set(callData)
            .addOnSuccessListener { onComplete(true) }
            .addOnFailureListener { onComplete(false) }
    }

    /**
     * Xác nhận máy người nhận đã bắt đầu đổ chuông.
     */
    fun markCallRinging(callId: String) {
        if (callId.isBlank()) return
        firestore.collection("active_calls")
            .document(callId)
            .update("isRinging", true)
            .addOnFailureListener {
                firestore.collection("active_calls")
                    .document(callId)
                    .set(mapOf("isRinging" to true), com.google.firebase.firestore.SetOptions.merge())
            }
    }

    /**
     * Lắng nghe cuộc gọi đến (Incoming Call) cho tài khoản hiện tại.
     * Tương thích hoàn toàn giữa máy thật và máy ảo, không bị chặn do lệch đồng hồ.
     */
    fun listenIncomingCall(
        myEmail: String,
        onNoRinging: (() -> Unit)? = null,
        onIncomingCall: (callId: String, callerName: String, callerEmail: String, isVideo: Boolean) -> Unit
    ): ListenerRegistration? {
        val cleanEmail = myEmail.trim().lowercase()
        if (cleanEmail.isBlank()) return null

        return try {
            firestore.collection("active_calls")
                .whereEqualTo("calleeEmail", cleanEmail)
                .whereEqualTo("status", "RINGING")
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    if (snapshot.isEmpty) {
                        onNoRinging?.invoke()
                        return@addSnapshotListener
                    }
                    val now = System.currentTimeMillis()
                    // Lọc bỏ các cuộc gọi cũ hơn 45s để tránh chuông ma hoặc xung đột cuộc gọi cũ
                    val validDocs = snapshot.documents.filter { doc ->
                        val createdAt = doc.getLong("createdAt") ?: 0L
                        (now - createdAt) < 45000L
                    }
                    if (validDocs.isEmpty()) {
                        onNoRinging?.invoke()
                        return@addSnapshotListener
                    }
                    val newest = validDocs.maxByOrNull { it.getLong("createdAt") ?: 0L }
                    if (newest != null) {
                        val callId = newest.getString("id") ?: newest.id
                        val callerName = newest.getString("callerName") ?: "Bạn bè"
                        val callerEmail = newest.getString("callerEmail") ?: ""
                        val isVideo = newest.getBoolean("isVideo") ?: true
                        onIncomingCall(callId, callerName, callerEmail, isVideo)
                    }
                }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Cập nhật trạng thái cuộc gọi (ACCEPTED, DECLINED, ENDED, MISSED, UNREACHABLE).
     */
    fun updateCallStatus(callId: String, status: String, onComplete: ((Boolean) -> Unit)? = null) {
        if (callId.isBlank()) return
        firestore.collection("active_calls")
            .document(callId)
            .update("status", status)
            .addOnSuccessListener { onComplete?.invoke(true) }
            .addOnFailureListener { onComplete?.invoke(false) }
    }

    /**
     * Lắng nghe trạng thái cuộc gọi hiện tại (Đang đổ chuông, Đã nhấc máy, hoặc Đã gác máy).
     */
    fun listenCallStatus(
        callId: String,
        onStatusChange: (status: String, isRinging: Boolean) -> Unit
    ): ListenerRegistration? {
        if (callId.isBlank()) return null
        return try {
            firestore.collection("active_calls")
                .document(callId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener
                    val status = snapshot.getString("status") ?: ""
                    val isRinging = snapshot.getBoolean("isRinging") ?: false
                    if (status.isNotBlank()) {
                        onStatusChange(status, isRinging)
                    }
                }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gửi Session Description (Offer hoặc Answer) lên Firestore cho cuộc gọi.
     */
    fun sendCallSdp(callId: String, type: String, sdpDescription: String) {
        if (callId.isBlank()) return
        val field = if (type.equals("offer", ignoreCase = true)) "offerSdp" else "answerSdp"
        firestore.collection("active_calls")
            .document(callId)
            .set(mapOf(field to sdpDescription), com.google.firebase.firestore.SetOptions.merge())
    }

    /**
     * Lắng nghe Remote Session Description (Offer hoặc Answer).
     */
    fun listenCallSdp(
        callId: String,
        targetType: String,
        onSdpReceived: (sdp: String) -> Unit
    ): ListenerRegistration? {
        if (callId.isBlank()) return null
        val field = if (targetType.equals("offer", ignoreCase = true)) "offerSdp" else "answerSdp"
        return try {
            firestore.collection("active_calls")
                .document(callId)
                .addSnapshotListener { snapshot, _ ->
                    val sdp = snapshot?.getString(field) ?: ""
                    if (sdp.isNotBlank()) {
                        onSdpReceived(sdp)
                    }
                }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gửi ICE Candidate đến subcollection của cuộc gọi.
     */
    fun sendIceCandidate(callId: String, senderRole: String, sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        if (callId.isBlank()) return
        val data = hashMapOf(
            "senderRole" to senderRole,
            "sdpMid" to sdpMid,
            "sdpMLineIndex" to sdpMLineIndex,
            "candidate" to candidate,
            "createdAt" to System.currentTimeMillis()
        )
        firestore.collection("active_calls")
            .document(callId)
            .collection("candidates")
            .add(data)
    }

    /**
     * Lắng nghe ICE Candidates từ đối phương.
     */
    fun listenRemoteIceCandidates(
        callId: String,
        targetRole: String,
        onCandidateReceived: (sdpMid: String, sdpMLineIndex: Int, candidate: String) -> Unit
    ): ListenerRegistration? {
        if (callId.isBlank()) return null
        return try {
            firestore.collection("active_calls")
                .document(callId)
                .collection("candidates")
                .whereEqualTo("senderRole", targetRole)
                .addSnapshotListener { snapshot, _ ->
                    if (snapshot == null) return@addSnapshotListener
                    for (doc in snapshot.documentChanges) {
                        if (doc.type == com.google.firebase.firestore.DocumentChange.Type.ADDED) {
                            val mid = doc.document.getString("sdpMid") ?: ""
                            val index = doc.document.getLong("sdpMLineIndex")?.toInt() ?: 0
                            val cand = doc.document.getString("candidate") ?: ""
                            if (cand.isNotBlank()) {
                                onCandidateReceived(mid, index, cand)
                            }
                        }
                    }
                }
        } catch (e: Exception) {
            null
        }
    }
}

