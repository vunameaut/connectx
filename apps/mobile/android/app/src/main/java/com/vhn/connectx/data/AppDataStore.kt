package com.vhn.connectx.data

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.vhn.connectx.model.CallHistoryItem
import com.vhn.connectx.model.Conversation
import com.vhn.connectx.model.FriendRequest
import com.vhn.connectx.model.Message
import com.vhn.connectx.model.User

class AppDataStore(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("connectx_app_data", Context.MODE_PRIVATE)
    private val gson = Gson()

    companion object {
        private const val KEY_CONTACTS = "key_contacts"
        private const val KEY_FRIEND_REQUESTS = "key_friend_requests"
        private const val KEY_CONVERSATIONS = "key_conversations"
        private const val KEY_MESSAGES_PREFIX = "key_messages_"
        private const val KEY_CALL_HISTORY = "key_call_history"
        private const val KEY_THEME_MODE = "key_theme_mode"
        private const val KEY_SERVER_API_HOST = "key_server_api_host"
        private const val KEY_NICKNAMES = "key_contact_nicknames"
        private const val KEY_MUTED_CHATS = "key_muted_chats"
        private const val KEY_CHAT_CLEARED_AT_PREFIX = "key_chat_cleared_at_"
        private const val KEY_HIDDEN_MSG_IDS_PREFIX = "key_hidden_msgs_"
        private const val KEY_CHAT_READ_AT_PREFIX = "key_chat_read_at_"
        const val KEY_FONT_SCALE_MODE = "key_font_scale_mode"
        const val FONT_MODE_NORMAL = 0
        const val FONT_MODE_LARGE = 1
        const val FONT_MODE_EXTRA_LARGE = 2

        @Volatile
        private var instance: AppDataStore? = null

        fun getInstance(context: Context): AppDataStore {
            return instance ?: synchronized(this) {
                instance ?: AppDataStore(context.applicationContext).also { instance = it }
            }
        }
    }

    // --- CONTACTS ---
    fun getContacts(): MutableList<User> {
        val json = prefs.getString(KEY_CONTACTS, null) ?: return mutableListOf()
        val type = object : TypeToken<MutableList<User>>() {}.type
        return try {
            gson.fromJson(json, type) ?: mutableListOf()
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun addContact(user: User): Boolean {
        val list = getContacts()
        val existingIndex = list.indexOfFirst { it.email.equals(user.email, ignoreCase = true) || it.id == user.id }
        if (existingIndex >= 0) {
            val existing = list[existingIndex]
            val isCurrentSuspect = existing.displayName.isBlank() ||
                    existing.displayName.equals(existing.email.substringBefore("@"), ignoreCase = true)
            val isNewBetter = user.displayName.isNotBlank() &&
                    !user.displayName.equals(user.email.substringBefore("@"), ignoreCase = true)

            if ((isCurrentSuspect && isNewBetter) ||
                (user.displayName.isNotBlank() && user.displayName != existing.displayName)) {
                list[existingIndex] = existing.copy(
                    displayName = user.displayName,
                    avatarUrl = user.avatarUrl.ifBlank { existing.avatarUrl }
                )
                saveContacts(list)
                return true
            }
            return false // Already exists with valid name
        }
        list.add(0, user)
        saveContacts(list)
        return true
    }

    fun updateContactDisplayName(email: String, newName: String) {
        if (email.isBlank() || newName.isBlank()) return
        val list = getContacts()
        val index = list.indexOfFirst { it.email.equals(email, ignoreCase = true) }
        if (index >= 0) {
            val contact = list[index]
            list[index] = contact.copy(displayName = newName)
            saveContacts(list)
        }
    }

    fun removeContact(userId: String) {
        val list = getContacts()
        list.removeAll { it.id == userId }
        saveContacts(list)
    }

    fun clearAllTestData() {
        val editor = prefs.edit()
        editor.remove(KEY_CONTACTS)
        editor.remove(KEY_FRIEND_REQUESTS)
        editor.remove(KEY_CONVERSATIONS)
        editor.remove(KEY_CALL_HISTORY)
        // Clear all conversation messages
        val allKeys = prefs.all.keys
        for (key in allKeys) {
            if (key.startsWith(KEY_MESSAGES_PREFIX) ||
                key.startsWith(KEY_CHAT_CLEARED_AT_PREFIX) ||
                key.startsWith(KEY_HIDDEN_MSG_IDS_PREFIX) ||
                key.startsWith(KEY_CHAT_READ_AT_PREFIX)) {
                editor.remove(key)
            }
        }
        editor.apply()
    }

    fun saveContacts(list: List<User>) {
        prefs.edit().putString(KEY_CONTACTS, gson.toJson(list)).apply()
    }

    // --- FRIEND REQUESTS ---
    fun getFriendRequests(): MutableList<FriendRequest> {
        val json = prefs.getString(KEY_FRIEND_REQUESTS, null) ?: return mutableListOf()
        val type = object : TypeToken<MutableList<FriendRequest>>() {}.type
        return try {
            gson.fromJson(json, type) ?: mutableListOf()
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun saveFriendRequests(list: List<FriendRequest>) {
        prefs.edit().putString(KEY_FRIEND_REQUESTS, gson.toJson(list)).apply()
    }

    fun sendFriendRequest(req: FriendRequest): Boolean {
        val list = getFriendRequests()
        val exists = list.any {
            it.senderEmail.equals(req.senderEmail, ignoreCase = true) &&
            it.receiverEmail.equals(req.receiverEmail, ignoreCase = true) &&
            it.status == "PENDING"
        }
        if (exists) return false
        list.add(0, req)
        saveFriendRequests(list)
        return true
    }

    fun acceptFriendRequest(requestId: String, myUser: User): User? {
        val list = getFriendRequests()
        val index = list.indexOfFirst { it.id == requestId }
        if (index == -1) return null

        val req = list[index]
        val updated = req.copy(status = "ACCEPTED")
        list[index] = updated
        saveFriendRequests(list)

        // Determine the other party's user object
        val otherUser = if (req.senderEmail.equals(myUser.email, ignoreCase = true)) {
            val nameCandidate = req.receiverName.ifBlank { req.receiverEmail.substringBefore("@") }
            val safeName = if (nameCandidate.equals(myUser.displayName, ignoreCase = true)) {
                req.receiverEmail.substringBefore("@")
            } else {
                nameCandidate
            }
            User(
                id = "u_${req.receiverEmail.hashCode()}",
                displayName = safeName,
                email = req.receiverEmail,
                isOnline = true
            )
        } else {
            val nameCandidate = req.senderName.ifBlank { req.senderEmail.substringBefore("@") }
            val safeName = if (nameCandidate.equals(myUser.displayName, ignoreCase = true)) {
                req.senderEmail.substringBefore("@")
            } else {
                nameCandidate
            }
            User(
                id = req.senderId.ifBlank { "u_${req.senderEmail.hashCode()}" },
                displayName = safeName,
                email = req.senderEmail,
                isOnline = true
            )
        }

        // Add to contacts
        addContact(otherUser)

        // Automatically create or update welcoming conversation
        val convId = getDirectConvId(myUser.email, otherUser.email)
        val existing = getConversations().find { it.id == convId }
        if (existing == null) {
            updateConversation(
                convId = convId,
                title = otherUser.displayName,
                lastMessage = "Đã trở thành bạn bè! Hãy gửi lời chào.",
                timestamp = "Vừa xong",
                lastServerTime = System.currentTimeMillis()
            )
        } else {
            updateConversationTitle(convId, otherUser.displayName)
        }

        return otherUser
    }

    fun rejectFriendRequest(requestId: String): Boolean {
        val list = getFriendRequests()
        val index = list.indexOfFirst { it.id == requestId }
        if (index == -1) return false
        val req = list[index]
        list[index] = req.copy(status = "REJECTED")
        saveFriendRequests(list)
        return true
    }

    fun getPendingRequestsFor(userEmail: String): List<FriendRequest> {
        return getFriendRequests().filter {
            it.receiverEmail.equals(userEmail, ignoreCase = true) && it.status == "PENDING"
        }
    }

    // Direct Conversation ID helper (alphabetic sort to guarantee both participants use the exact same ID)
    fun getDirectConvId(email1: String, email2: String): String {
        val e1 = email1.trim().lowercase().replace("[^a-zA-Z0-9]".toRegex(), "_")
        val e2 = email2.trim().lowercase().replace("[^a-zA-Z0-9]".toRegex(), "_")
        return if (e1 <= e2) "conv_${e1}__${e2}" else "conv_${e2}__${e1}"
    }

    // --- CONVERSATIONS ---
    fun getConversations(): MutableList<Conversation> {
        val json = prefs.getString(KEY_CONVERSATIONS, null) ?: return mutableListOf()
        val type = object : TypeToken<MutableList<Conversation>>() {}.type
        val list: MutableList<Conversation> = try {
            gson.fromJson(json, type) ?: mutableListOf()
        } catch (e: Exception) {
            mutableListOf()
        }
        return list.sortedByDescending { it.lastServerTime }.toMutableList()
    }

    fun updateConversation(
        convId: String,
        title: String,
        lastMessage: String,
        timestamp: String,
        unreadCount: Int? = null,
        lastServerTime: Long? = null,
        lastSenderEmail: String? = null
    ) {
        val list = getConversations()
        val existingIndex = list.indexOfFirst { it.id == convId }
        val existing = if (existingIndex >= 0) list[existingIndex] else null
        val finalTitle = if (title.isNotBlank()) {
            title
        } else if (existing != null && existing.title.isNotBlank()) {
            existing.title
        } else {
            "Trò chuyện"
        }

        val updated = Conversation(
            id = convId,
            title = finalTitle,
            lastMessage = lastMessage,
            timestamp = timestamp,
            unreadCount = unreadCount ?: (existing?.unreadCount ?: 0),
            isGroup = existing?.isGroup ?: false,
            avatarInitial = finalTitle.ifBlank { "U" }.take(1).uppercase(),
            lastServerTime = lastServerTime ?: (existing?.lastServerTime ?: 0L),
            lastSenderEmail = lastSenderEmail ?: existing?.lastSenderEmail
        )
        if (existingIndex >= 0) {
            list.removeAt(existingIndex)
        }
        list.add(0, updated)
        val sorted = list.sortedByDescending { it.lastServerTime }
        prefs.edit().putString(KEY_CONVERSATIONS, gson.toJson(sorted)).apply()
    }

    fun updateConversationTitle(convId: String, newTitle: String) {
        if (newTitle.isBlank()) return
        val list = getConversations()
        val index = list.indexOfFirst { it.id == convId }
        if (index >= 0) {
            val conv = list[index]
            list[index] = conv.copy(
                title = newTitle,
                avatarInitial = newTitle.take(1).uppercase()
            )
            prefs.edit().putString(KEY_CONVERSATIONS, gson.toJson(list)).apply()
        }
    }

    fun removeConversation(convId: String) {
        val list = getConversations()
        list.removeAll { it.id == convId }
        prefs.edit()
            .putString(KEY_CONVERSATIONS, gson.toJson(list))
            .remove(KEY_MESSAGES_PREFIX + convId)
            .remove(KEY_CHAT_READ_AT_PREFIX + convId)
            .apply()
    }

    // --- CHAT STATE (CLEARED / HIDDEN / READ) ---
    fun getChatClearedAt(convId: String): Long {
        return prefs.getLong(KEY_CHAT_CLEARED_AT_PREFIX + convId, 0L)
    }

    fun setChatClearedAt(convId: String, timestampMs: Long) {
        prefs.edit().putLong(KEY_CHAT_CLEARED_AT_PREFIX + convId, timestampMs).apply()
    }

    fun getHiddenMessageIds(convId: String): Set<String> {
        return prefs.getStringSet(KEY_HIDDEN_MSG_IDS_PREFIX + convId, null)?.toSet() ?: emptySet()
    }

    fun hideMessageLocally(convId: String, messageId: String) {
        val hidden = prefs.getStringSet(KEY_HIDDEN_MSG_IDS_PREFIX + convId, null)?.toMutableSet() ?: mutableSetOf()
        hidden.add(messageId)
        val list = getMessages(convId).filterNot { it.id == messageId }
        prefs.edit()
            .putStringSet(KEY_HIDDEN_MSG_IDS_PREFIX + convId, hidden)
            .putString(KEY_MESSAGES_PREFIX + convId, gson.toJson(list))
            .apply()

        val lastVisible = list.maxByOrNull { it.serverTime }
        if (lastVisible != null) {
            val convList = getConversations()
            val conv = convList.find { it.id == convId }
            if (conv != null) {
                updateConversation(
                    convId = convId,
                    title = conv.title,
                    lastMessage = lastVisible.previewSummary(),
                    timestamp = lastVisible.timestamp,
                    unreadCount = conv.unreadCount,
                    lastServerTime = lastVisible.serverTime,
                    lastSenderEmail = lastVisible.safeSenderEmail().ifBlank { null }
                )
            }
        }
    }

    fun getChatLastReadAt(convId: String): Long {
        return prefs.getLong(KEY_CHAT_READ_AT_PREFIX + convId, 0L)
    }

    fun markConversationRead(convId: String, readTimeMs: Long = System.currentTimeMillis()) {
        val existingRead = getChatLastReadAt(convId)
        val finalRead = maxOf(existingRead, readTimeMs)
        val editor = prefs.edit().putLong(KEY_CHAT_READ_AT_PREFIX + convId, finalRead)
        val list = getConversations()
        val index = list.indexOfFirst { it.id == convId }
        if (index >= 0) {
            list[index] = list[index].copy(unreadCount = 0)
            editor.putString(KEY_CONVERSATIONS, gson.toJson(list))
        }
        editor.apply()
    }

    // --- MESSAGES ---
    fun getMessages(convId: String): MutableList<Message> {
        val json = prefs.getString(KEY_MESSAGES_PREFIX + convId, null) ?: return mutableListOf()
        val type = object : TypeToken<MutableList<Message>>() {}.type
        return try {
            gson.fromJson(json, type) ?: mutableListOf()
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun addMessage(convId: String, message: Message) {
        val list = getMessages(convId)
        val existingIndex = list.indexOfFirst { it.id == message.id }
        if (existingIndex >= 0) {
            list[existingIndex] = message
        } else {
            list.add(message)
        }
        val sortedList = list.sortedBy { it.serverTime }
        prefs.edit().putString(KEY_MESSAGES_PREFIX + convId, gson.toJson(sortedList)).apply()

        // Preserve existing conversation title so sending an outgoing message does NOT overwrite the title with my own name!
        val convList = getConversations()
        val convIndex = convList.indexOfFirst { it.id == convId }
        val existingConv = if (convIndex >= 0) convList[convIndex] else null
        val existingTitle = existingConv?.title ?: ""
        val titleToUse = if (existingTitle.isNotBlank()) {
            existingTitle
        } else if (!message.isMe && message.senderName.isNotBlank()) {
            message.senderName
        } else {
            ""
        }

        if (existingConv == null || message.serverTime >= existingConv.lastServerTime) {
            updateConversation(
                convId = convId,
                title = titleToUse,
                lastMessage = message.previewSummary(),
                timestamp = message.timestamp,
                lastServerTime = message.serverTime,
                lastSenderEmail = message.safeSenderEmail().ifBlank { null }
            )
        }
    }

    fun updateMessage(convId: String, updated: Message) {
        val list = getMessages(convId)
        val index = list.indexOfFirst { it.id == updated.id }
        if (index >= 0) {
            list[index] = updated
        } else {
            list.add(updated)
        }
        val sortedList = list.sortedBy { it.serverTime }
        prefs.edit().putString(KEY_MESSAGES_PREFIX + convId, gson.toJson(sortedList)).apply()

        val latest = sortedList.lastOrNull()
        if (latest != null && latest.id == updated.id) {
            val conv = getConversations().find { it.id == convId }
            updateConversation(
                convId = convId,
                title = conv?.title ?: "",
                lastMessage = updated.previewSummary(),
                timestamp = updated.timestamp,
                lastServerTime = updated.serverTime,
                lastSenderEmail = updated.safeSenderEmail().ifBlank { null }
            )
        }
    }

    fun saveMessages(convId: String, list: List<Message>) {
        val sortedList = list.sortedBy { it.serverTime }
        prefs.edit().putString(KEY_MESSAGES_PREFIX + convId, gson.toJson(sortedList)).apply()
    }

    fun clearMessages(convId: String) {
        val now = System.currentTimeMillis()
        setChatClearedAt(convId, now)
        markConversationRead(convId, now)
        prefs.edit().remove(KEY_MESSAGES_PREFIX + convId).apply()
        val list = getConversations()
        val index = list.indexOfFirst { it.id == convId }
        if (index >= 0) {
            val conv = list[index]
            list[index] = conv.copy(
                lastMessage = "Đã xóa lịch sử trò chuyện",
                timestamp = "Vừa xong",
                unreadCount = 0,
                lastServerTime = now
            )
            prefs.edit().putString(KEY_CONVERSATIONS, gson.toJson(list.sortedByDescending { it.lastServerTime })).apply()
        }
    }

    fun getNickname(email: String): String? {
        if (email.isBlank()) return null
        val json = prefs.getString(KEY_NICKNAMES, null) ?: return null
        val type = object : TypeToken<Map<String, String>>() {}.type
        val map: Map<String, String> = try {
            gson.fromJson(json, type) ?: emptyMap()
        } catch (e: Exception) {
            emptyMap()
        }
        return map[email.lowercase().trim()]
    }

    fun setNickname(email: String, nickname: String) {
        if (email.isBlank()) return
        val json = prefs.getString(KEY_NICKNAMES, null)
        val type = object : TypeToken<MutableMap<String, String>>() {}.type
        val map: MutableMap<String, String> = try {
            gson.fromJson(json, type) ?: mutableMapOf()
        } catch (e: Exception) {
            mutableMapOf()
        }
        if (nickname.isBlank()) {
            map.remove(email.lowercase().trim())
        } else {
            map[email.lowercase().trim()] = nickname.trim()
        }
        prefs.edit().putString(KEY_NICKNAMES, gson.toJson(map)).apply()
    }

    fun isChatMuted(convId: String): Boolean {
        val mutedSet = prefs.getStringSet(KEY_MUTED_CHATS, null) ?: return false
        return mutedSet.contains(convId)
    }

    fun setChatMuted(convId: String, isMuted: Boolean) {
        val currentSet = prefs.getStringSet(KEY_MUTED_CHATS, null)?.toMutableSet() ?: mutableSetOf()
        if (isMuted) {
            currentSet.add(convId)
        } else {
            currentSet.remove(convId)
        }
        prefs.edit().putStringSet(KEY_MUTED_CHATS, currentSet).apply()
    }

    // --- CALL HISTORY ---
    fun getCallHistory(): MutableList<CallHistoryItem> {
        val json = prefs.getString(KEY_CALL_HISTORY, null) ?: return mutableListOf()
        val type = object : TypeToken<MutableList<CallHistoryItem>>() {}.type
        return try {
            gson.fromJson(json, type) ?: mutableListOf()
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun addCallHistory(item: CallHistoryItem) {
        val list = getCallHistory()
        val existingIndex = list.indexOfFirst { it.id == item.id }
        if (existingIndex >= 0) {
            list[existingIndex] = item
        } else {
            list.add(0, item)
        }
        prefs.edit().putString(KEY_CALL_HISTORY, gson.toJson(list)).apply()
    }

    fun updateCallHistoryStatus(callId: String, status: String, durationSeconds: Int = 0) {
        val list = getCallHistory()
        val index = list.indexOfFirst { it.id == callId }
        if (index >= 0) {
            val item = list[index]
            val updated = item.copy(
                status = status,
                durationSeconds = if (durationSeconds > 0) durationSeconds else item.durationSeconds
            )
            list[index] = updated
            prefs.edit().putString(KEY_CALL_HISTORY, gson.toJson(list)).apply()
        }
    }

    // --- SERVER API HOST ---
    var customServerHost: String?
        get() = prefs.getString(KEY_SERVER_API_HOST, null)
        set(value) = prefs.edit().putString(KEY_SERVER_API_HOST, value).apply()

    // --- THEME PREFERENCE ---
    var themeMode: Int
        get() = prefs.getInt(KEY_THEME_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        set(value) {
            prefs.edit().putInt(KEY_THEME_MODE, value).apply()
            AppCompatDelegate.setDefaultNightMode(value)
        }

    // --- FONT SCALE PREFERENCE (All-Ages Readability) ---
    var fontScaleMode: Int
        get() = prefs.getInt(KEY_FONT_SCALE_MODE, FONT_MODE_NORMAL)
        set(value) = prefs.edit().putInt(KEY_FONT_SCALE_MODE, value).apply()
}
