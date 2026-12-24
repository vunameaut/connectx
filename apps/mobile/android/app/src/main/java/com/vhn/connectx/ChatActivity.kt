package com.vhn.connectx

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.firebase.firestore.ListenerRegistration
import com.vhn.connectx.adapter.EmojiAdapter
import com.vhn.connectx.adapter.MediaGalleryAdapter
import com.vhn.connectx.adapter.MessageAdapter
import com.vhn.connectx.data.AppDataStore
import com.vhn.connectx.model.CallHistoryItem
import com.vhn.connectx.model.Message
import com.vhn.connectx.model.SessionManager
import com.vhn.connectx.net.ApiClient
import com.vhn.connectx.net.FirebaseSyncManager
import com.vhn.connectx.ui.UiAppearanceHelper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class ChatActivity : AppCompatActivity() {

    private lateinit var sessionManager: SessionManager
    private lateinit var appDataStore: AppDataStore
    private lateinit var rvMessages: RecyclerView
    private lateinit var messageAdapter: MessageAdapter
    private val messages = mutableListOf<Message>()

    // Header
    private lateinit var btnBack: ImageView
    private lateinit var tvChatAvatar: TextView
    private lateinit var tvChatContactName: TextView
    private lateinit var tvChatContactStatus: TextView
    private lateinit var btnChatVoiceCall: ImageView
    private lateinit var btnChatVideoCall: ImageView
    private lateinit var btnChatMore: ImageView

    // Pinned banner & typing / scroll FAB
    private lateinit var layoutPinnedBanner: LinearLayout
    private lateinit var tvPinnedSender: TextView
    private lateinit var tvPinnedText: TextView
    private lateinit var btnUnpinMessage: ImageView
    private lateinit var layoutTypingIndicator: LinearLayout
    private lateinit var tvTypingIndicator: TextView
    private lateinit var btnScrollToBottom: ImageView

    // Reply bar
    private lateinit var layoutReplyPreview: LinearLayout
    private lateinit var tvReplyPreviewSender: TextView
    private lateinit var tvReplyPreviewText: TextView
    private lateinit var btnCancelReply: ImageView

    // Voice record bar
    private lateinit var layoutVoiceRecordBar: LinearLayout
    private lateinit var viewRecordingDot: View
    private lateinit var tvRecordTimer: TextView
    private lateinit var btnCancelVoice: TextView
    private lateinit var btnSendVoice: TextView

    // Input bar
    private lateinit var layoutChatInputBar: LinearLayout
    private lateinit var etMessageInput: EditText
    private lateinit var layoutInputMediaActions: LinearLayout
    private lateinit var btnSendMessage: FloatingActionButton
    private lateinit var btnPickImage: ImageView
    private lateinit var btnCamera: ImageView
    private lateinit var btnEmoji: ImageView
    private lateinit var btnVoiceRecord: ImageView
    private lateinit var btnQuickLike: ImageView

    // In-chat search elements
    private lateinit var layoutChatSearch: LinearLayout
    private lateinit var etSearchMessage: EditText
    private lateinit var tvSearchCount: TextView
    private lateinit var btnSearchPrev: ImageView
    private lateinit var btnSearchNext: ImageView
    private lateinit var btnSearchClose: ImageView

    private var convId: String = "c1"
    private var contactTitle: String = "Bạn bè"
    private var contactEmail: String = ""

    private var replyingToMessage: Message? = null
    private var pinnedMessageId: String = ""

    // Search state (does NOT mutate messages)
    private val searchMatchIds = mutableListOf<String>()
    private var currentSearchIndex: Int = -1

    // Real-time listeners & handlers
    private var messageListener: ListenerRegistration? = null
    private var metaListener: ListenerRegistration? = null
    private val syncHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var isSyncing = false
    private var hasInitialLoadCompleted = false

    // Typing debounce
    private var isTypingActive = false
    private var lastTypingSentAt = 0L
    private val clearTypingRunnable = Runnable {
        if (isTypingActive) {
            isTypingActive = false
            FirebaseSyncManager.setTypingStatus(convId, sessionManager.currentUser.email, false)
        }
    }
    private val expirePartnerTypingRunnable = Runnable {
        tvChatContactStatus.text = getString(R.string.status_online)
        layoutTypingIndicator.visibility = View.GONE
    }

    // Legacy HTTP fallback polling (only when customServerHost is configured)
    private val syncRunnable = object : Runnable {
        override fun run() {
            pollMessagesFromServer()
            syncHandler.postDelayed(this, 2500)
        }
    }

    // Camera capture state
    private var pendingCameraFile: File? = null
    private var pendingCameraUri: Uri? = null

    // Voice recording state
    private var mediaRecorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingStartMs: Long = 0L
    private var isRecordingVoice = false
    private var recordingDotAnimator: ObjectAnimator? = null
    private val recordTimerRunnable = object : Runnable {
        override fun run() {
            if (!isRecordingVoice) return
            val elapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).toInt().coerceAtLeast(0)
            tvRecordTimer.text = "Đang ghi âm • ${MessageAdapter.formatVoiceDuration(elapsedSec)}"
            if (elapsedSec >= 60) {
                stopVoiceRecording(send = true)
            } else {
                syncHandler.postDelayed(this, 500L)
            }
        }
    }

    // Voice playback state
    private var mediaPlayer: MediaPlayer? = null
    private var playingVoiceMsgId: String? = null
    private var tempPlaybackFile: File? = null
    private val voiceProgressRunnable = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            val msgId = playingVoiceMsgId
            if (mp != null && msgId != null) {
                try {
                    if (mp.isPlaying) {
                        val dur = mp.duration.coerceAtLeast(1)
                        val progress = ((mp.currentPosition.toFloat() / dur) * 100f).toInt().coerceIn(0, 100)
                        messageAdapter.setVoicePlaybackState(msgId, progress)
                        syncHandler.postDelayed(this, 150L)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    // Launchers
    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            handleImagePicked(uri)
        }
    }

    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            handleImagePicked(uri)
        } else {
            pendingCameraFile?.delete()
        }
        pendingCameraFile = null
        pendingCameraUri = null
    }

    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            Toast.makeText(this, "Cần cấp quyền Máy ảnh để chụp ảnh gửi ngay", Toast.LENGTH_SHORT).show()
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startVoiceRecording()
        } else {
            Toast.makeText(this, "Cần cấp quyền Micro để ghi âm tin nhắn thoại", Toast.LENGTH_SHORT).show()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(UiAppearanceHelper.wrapContextWithFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_chat)

        // Match status bar to Zalo blue header with crisp white icons
        window.statusBarColor = ContextCompat.getColor(this, R.color.chat_header_bg)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false

        sessionManager = SessionManager(this)
        appDataStore = AppDataStore.getInstance(this)

        convId = intent.getStringExtra("EXTRA_CONV_ID") ?: "c1"
        contactTitle = intent.getStringExtra("EXTRA_CONV_TITLE") ?: "Bạn bè"
        contactEmail = intent.getStringExtra("EXTRA_CONTACT_EMAIL") ?: ""

        val myName = sessionManager.currentUser.displayName.trim()
        val myEmail = sessionManager.currentUser.email.trim().lowercase()

        val storedNick = appDataStore.getNickname(contactEmail)
        if (!storedNick.isNullOrBlank()) {
            contactTitle = storedNick
        } else if (contactTitle.equals(myName, ignoreCase = true) || contactTitle.isBlank() || contactTitle == "Trò chuyện") {
            val contactInDb = appDataStore.getContacts().find { it.email.equals(contactEmail, ignoreCase = true) }
            contactTitle = if (contactInDb != null && !contactInDb.displayName.equals(myName, ignoreCase = true) && contactInDb.displayName.isNotBlank()) {
                contactInDb.displayName
            } else if (contactEmail.isNotBlank()) {
                contactEmail.substringBefore("@")
            } else {
                "Bạn bè"
            }
        }

        if (!convId.startsWith("conv_") && contactEmail.isNotBlank()) {
            convId = appDataStore.getDirectConvId(myEmail, contactEmail)
        }

        appDataStore.updateConversationTitle(convId, contactTitle)
        if (contactEmail.isNotBlank() && storedNick.isNullOrBlank()) {
            appDataStore.updateContactDisplayName(contactEmail, contactTitle)
        }

        initViews()
        loadLocalMessages()

        // Only update name from Firestore profile if user hasn't set a custom nickname
        if (contactEmail.isNotBlank()) {
            FirebaseSyncManager.getUserProfile(contactEmail) { realUser ->
                if (realUser != null && realUser.displayName.isNotBlank() &&
                    !realUser.displayName.equals(myName, ignoreCase = true)
                ) {
                    appDataStore.addContact(realUser)
                    val latestNick = appDataStore.getNickname(contactEmail)
                    if (latestNick.isNullOrBlank()) {
                        contactTitle = realUser.displayName
                        appDataStore.updateConversationTitle(convId, contactTitle)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                tvChatContactName.text = contactTitle
                                UiAppearanceHelper.applyAvatarStyle(tvChatAvatar, contactTitle)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val myEmail = sessionManager.currentUser.email.trim().lowercase()
        val now = System.currentTimeMillis()
        appDataStore.markConversationRead(convId, now)
        if (myEmail.isNotBlank()) {
            FirebaseSyncManager.markConversationRead(convId, myEmail, now)
        }

        if (!appDataStore.customServerHost.isNullOrBlank()) {
            pollMessagesFromServer()
            syncHandler.postDelayed(syncRunnable, 2500)
        }

        messageListener?.remove()
        messageListener = FirebaseSyncManager.listenMessages(
            convId = convId,
            currentUserId = sessionManager.currentUser.id,
            currentUserEmail = myEmail
        ) { remoteMessages ->
            val clearedAt = appDataStore.getChatClearedAt(convId)
            val hiddenIds = appDataStore.getHiddenMessageIds(convId)

            val visibleRemote = remoteMessages.filter { msg ->
                !hiddenIds.contains(msg.id) && (clearedAt == 0L || msg.serverTime > clearedAt)
            }

            val wasAtBottom = !rvMessages.canScrollVertically(1)
            var changed = false
            var gotNewIncoming = false

            for (remoteMsg in visibleRemote) {
                val idx = messages.indexOfFirst { it.id == remoteMsg.id }
                if (idx == -1) {
                    messages.add(remoteMsg)
                    appDataStore.addMessage(convId, remoteMsg)
                    changed = true
                    if (!remoteMsg.isMe) gotNewIncoming = true
                } else if (messages[idx] != remoteMsg) {
                    messages[idx] = remoteMsg
                    appDataStore.updateMessage(convId, remoteMsg)
                    changed = true
                }
            }

            if (changed) {
                messages.sortBy { it.serverTime }
                messageAdapter.submitMessages(messages)
                if (gotNewIncoming && myEmail.isNotBlank()) {
                    val readNow = System.currentTimeMillis()
                    appDataStore.markConversationRead(convId, readNow)
                    FirebaseSyncManager.markConversationRead(convId, myEmail, readNow)
                }
                if (wasAtBottom || !hasInitialLoadCompleted) {
                    if (messages.isNotEmpty()) {
                        rvMessages.scrollToPosition(messages.size - 1)
                    }
                }
                if (layoutChatSearch.visibility == View.VISIBLE) {
                    updateSearchMatches(etSearchMessage.text?.toString().orEmpty(), shouldJump = false)
                }
            }
            hasInitialLoadCompleted = true
        }

        metaListener?.remove()
        metaListener = FirebaseSyncManager.listenConversationMeta(convId, contactEmail) { partnerIsTyping, partnerReadAt, pinnedId, pinnedSender, pinnedText ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread

                syncHandler.removeCallbacks(expirePartnerTypingRunnable)
                if (partnerIsTyping) {
                    tvChatContactStatus.text = "Đang soạn tin..."
                    tvTypingIndicator.text = "$contactTitle đang soạn tin..."
                    layoutTypingIndicator.visibility = View.VISIBLE
                    syncHandler.postDelayed(expirePartnerTypingRunnable, 8500L)
                } else {
                    tvChatContactStatus.text = getString(R.string.status_online)
                    layoutTypingIndicator.visibility = View.GONE
                }

                messageAdapter.setPartnerReadAt(partnerReadAt)

                pinnedMessageId = pinnedId
                if (pinnedId.isNotBlank() && pinnedText.isNotBlank()) {
                    layoutPinnedBanner.visibility = View.VISIBLE
                    tvPinnedSender.text = "Tin nhắn đã ghim • ${pinnedSender.ifBlank { contactTitle }}"
                    tvPinnedText.text = pinnedText
                } else {
                    layoutPinnedBanner.visibility = View.GONE
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        syncHandler.removeCallbacks(syncRunnable)
        syncHandler.removeCallbacks(clearTypingRunnable)
        syncHandler.removeCallbacks(expirePartnerTypingRunnable)
        if (isTypingActive) {
            isTypingActive = false
            FirebaseSyncManager.setTypingStatus(convId, sessionManager.currentUser.email, false)
        }
        messageListener?.remove()
        messageListener = null
        metaListener?.remove()
        metaListener = null

        if (isRecordingVoice) {
            stopVoiceRecording(send = false)
        }
        stopVoicePlayback()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopVoicePlayback()
        ioExecutor.shutdownNow()
    }

    private fun initViews() {
        btnBack = findViewById(R.id.btnBack)
        tvChatAvatar = findViewById(R.id.tvChatAvatar)
        tvChatContactName = findViewById(R.id.tvChatContactName)
        tvChatContactStatus = findViewById(R.id.tvChatContactStatus)
        btnChatVoiceCall = findViewById(R.id.btnChatVoiceCall)
        btnChatVideoCall = findViewById(R.id.btnChatVideoCall)
        btnChatMore = findViewById(R.id.btnChatMore)

        layoutPinnedBanner = findViewById(R.id.layoutPinnedBanner)
        tvPinnedSender = findViewById(R.id.tvPinnedSender)
        tvPinnedText = findViewById(R.id.tvPinnedText)
        btnUnpinMessage = findViewById(R.id.btnUnpinMessage)
        layoutTypingIndicator = findViewById(R.id.layoutTypingIndicator)
        tvTypingIndicator = findViewById(R.id.tvTypingIndicator)
        btnScrollToBottom = findViewById(R.id.btnScrollToBottom)

        layoutReplyPreview = findViewById(R.id.layoutReplyPreview)
        tvReplyPreviewSender = findViewById(R.id.tvReplyPreviewSender)
        tvReplyPreviewText = findViewById(R.id.tvReplyPreviewText)
        btnCancelReply = findViewById(R.id.btnCancelReply)

        layoutVoiceRecordBar = findViewById(R.id.layoutVoiceRecordBar)
        viewRecordingDot = findViewById(R.id.viewRecordingDot)
        tvRecordTimer = findViewById(R.id.tvRecordTimer)
        btnCancelVoice = findViewById(R.id.btnCancelVoice)
        btnSendVoice = findViewById(R.id.btnSendVoice)

        layoutChatInputBar = findViewById(R.id.layoutChatInputBar)
        etMessageInput = findViewById(R.id.etMessageInput)
        layoutInputMediaActions = findViewById(R.id.layoutInputMediaActions)
        btnSendMessage = findViewById(R.id.btnSendMessage)
        btnPickImage = findViewById(R.id.btnPickImage)
        btnCamera = findViewById(R.id.btnCamera)
        btnEmoji = findViewById(R.id.btnEmoji)
        btnVoiceRecord = findViewById(R.id.btnVoiceRecord)
        btnQuickLike = findViewById(R.id.btnQuickLike)

        layoutChatSearch = findViewById(R.id.layoutChatSearch)
        etSearchMessage = findViewById(R.id.etSearchMessage)
        tvSearchCount = findViewById(R.id.tvSearchCount)
        btnSearchPrev = findViewById(R.id.btnSearchPrev)
        btnSearchNext = findViewById(R.id.btnSearchNext)
        btnSearchClose = findViewById(R.id.btnSearchClose)

        tvChatContactName.text = contactTitle
        UiAppearanceHelper.applyAvatarStyle(tvChatAvatar, contactTitle)

        btnBack.setOnClickListener { finish() }
        btnChatVoiceCall.setOnClickListener { launchCall(isVideo = false) }
        btnChatVideoCall.setOnClickListener { launchCall(isVideo = true) }
        btnChatMore.setOnClickListener { showChatOptions() }

        layoutPinnedBanner.setOnClickListener {
            if (pinnedMessageId.isNotBlank()) {
                scrollToMessageId(pinnedMessageId)
            }
        }
        btnUnpinMessage.setOnClickListener {
            FirebaseSyncManager.pinMessage(convId, null)
            pinnedMessageId = ""
            layoutPinnedBanner.visibility = View.GONE
            Toast.makeText(this, "Đã bỏ ghim tin nhắn", Toast.LENGTH_SHORT).show()
        }

        btnCancelReply.setOnClickListener { clearReplyingTo() }
        btnCancelVoice.setOnClickListener { stopVoiceRecording(send = false) }
        btnSendVoice.setOnClickListener { stopVoiceRecording(send = true) }

        rvMessages = findViewById(R.id.rvMessages)
        val layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        rvMessages.layoutManager = layoutManager
        messageAdapter = MessageAdapter(
            initialMessages = emptyList(),
            onCallbackClicked = { isVideo -> launchCall(isVideo) },
            onMessageLongClick = { msg -> showMessageActionsSheet(msg) },
            onReplyQuoteClick = { replyToId -> scrollToMessageId(replyToId) },
            onVoicePlayClick = { msg -> toggleVoicePlayback(msg) }
        )
        rvMessages.adapter = messageAdapter

        rvMessages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val showFab = recyclerView.canScrollVertically(1)
                btnScrollToBottom.visibility = if (showFab && messages.isNotEmpty()) View.VISIBLE else View.GONE
            }
        })
        btnScrollToBottom.setOnClickListener {
            if (messages.isNotEmpty()) {
                rvMessages.smoothScrollToPosition(messages.size - 1)
            }
        }

        // Dynamic input bar & debounced typing status
        etMessageInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val hasText = !s?.toString()?.trim().isNullOrEmpty()
                layoutInputMediaActions.visibility = if (hasText) View.GONE else View.VISIBLE
                btnSendMessage.visibility = if (hasText) View.VISIBLE else View.GONE

                syncHandler.removeCallbacks(clearTypingRunnable)
                val myEmail = sessionManager.currentUser.email.trim().lowercase()
                if (hasText && myEmail.isNotBlank()) {
                    val now = System.currentTimeMillis()
                    if (!isTypingActive || now - lastTypingSentAt > 2500L) {
                        isTypingActive = true
                        lastTypingSentAt = now
                        FirebaseSyncManager.setTypingStatus(convId, myEmail, true)
                    }
                    syncHandler.postDelayed(clearTypingRunnable, 3000L)
                } else if (isTypingActive && myEmail.isNotBlank()) {
                    isTypingActive = false
                    FirebaseSyncManager.setTypingStatus(convId, myEmail, false)
                }
            }
        })

        btnSendMessage.setOnClickListener { sendTextMessage() }
        btnQuickLike.setOnClickListener { sendStickerMessage("👍") }
        btnPickImage.setOnClickListener { pickImageLauncher.launch("image/*") }
        btnCamera.setOnClickListener { onCameraButtonClicked() }
        btnEmoji.setOnClickListener { showEmojiAndStickerSelector() }
        btnVoiceRecord.setOnClickListener { onVoiceRecordClicked() }

        // In-chat Search listeners (jump navigation without mutating messages)
        btnSearchClose.setOnClickListener {
            layoutChatSearch.visibility = View.GONE
            etSearchMessage.setText("")
            searchMatchIds.clear()
            currentSearchIndex = -1
            tvSearchCount.text = ""
            messageAdapter.setHighlightedMessage(null)
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(etSearchMessage.windowToken, 0)
        }

        btnSearchPrev.setOnClickListener { jumpToSearchMatch(-1) }
        btnSearchNext.setOnClickListener { jumpToSearchMatch(1) }

        etSearchMessage.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateSearchMatches(s?.toString()?.trim().orEmpty(), shouldJump = true)
            }
        })
    }

    private fun launchCall(isVideo: Boolean) {
        val callId = "call_${System.currentTimeMillis()}"
        val callItem = CallHistoryItem(
            id = callId,
            contactName = contactTitle,
            timestamp = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date()),
            isVideo = isVideo,
            isIncoming = false,
            contactEmail = contactEmail
        )
        appDataStore.addCallHistory(callItem)

        val intent = Intent(this, CallActivity::class.java).apply {
            putExtra("EXTRA_CALL_ID", callId)
            putExtra("EXTRA_CONTACT_NAME", contactTitle)
            putExtra("EXTRA_CONTACT_EMAIL", contactEmail)
            putExtra("EXTRA_IS_VIDEO", isVideo)
            putExtra("EXTRA_IS_INCOMING", false)
        }
        startActivity(intent)
    }

    private fun loadLocalMessages() {
        messages.clear()
        val clearedAt = appDataStore.getChatClearedAt(convId)
        val hiddenIds = appDataStore.getHiddenMessageIds(convId)
        val saved = appDataStore.getMessages(convId).filter { msg ->
            !hiddenIds.contains(msg.id) && (clearedAt == 0L || msg.serverTime > clearedAt)
        }.sortedBy { it.serverTime }
        messages.addAll(saved)
        messageAdapter.submitMessages(messages)
        if (messages.isNotEmpty()) {
            rvMessages.scrollToPosition(messages.size - 1)
        }
    }

    private fun appendAndSyncMessage(newMsg: Message) {
        appDataStore.addMessage(convId, newMsg)
        val existingIdx = messages.indexOfFirst { it.id == newMsg.id }
        if (existingIdx >= 0) {
            messages[existingIdx] = newMsg
        } else {
            messages.add(newMsg)
        }
        messages.sortBy { it.serverTime }
        messageAdapter.submitMessages(messages)
        if (messages.isNotEmpty()) {
            rvMessages.smoothScrollToPosition(messages.size - 1)
        }

        FirebaseSyncManager.sendMessage(convId, newMsg) {}
        if (!appDataStore.customServerHost.isNullOrBlank()) {
            ApiClient.sendMessageToServer(this, convId, newMsg) {}
        }
    }

    private fun sendTextMessage() {
        val text = etMessageInput.text.toString().trim()
        if (text.isEmpty()) return

        val now = System.currentTimeMillis()
        val currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        val reply = replyingToMessage
        val newMsg = Message(
            id = "msg_$now",
            conversationId = convId,
            senderId = sessionManager.currentUser.id,
            senderName = sessionManager.currentUser.displayName,
            senderEmail = sessionManager.currentUser.email.trim().lowercase(),
            text = text,
            timestamp = currentTime,
            isMe = true,
            mediaUrl = null,
            messageType = "text",
            serverTime = now,
            replyToId = reply?.id,
            replyToSender = reply?.senderName,
            replyToText = reply?.previewSummary()
        )

        clearReplyingTo()
        etMessageInput.setText("")
        syncHandler.removeCallbacks(clearTypingRunnable)
        if (isTypingActive) {
            isTypingActive = false
            FirebaseSyncManager.setTypingStatus(convId, sessionManager.currentUser.email, false)
        }
        appendAndSyncMessage(newMsg)
    }

    private fun sendStickerMessage(sticker: String) {
        val now = System.currentTimeMillis()
        val currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        val msg = Message(
            id = "stk_$now",
            conversationId = convId,
            senderId = sessionManager.currentUser.id,
            senderName = sessionManager.currentUser.displayName,
            senderEmail = sessionManager.currentUser.email.trim().lowercase(),
            text = sticker,
            timestamp = currentTime,
            isMe = true,
            mediaUrl = null,
            messageType = "sticker",
            serverTime = now
        )
        appendAndSyncMessage(msg)
    }

    // --- CAMERA CAPTURE ---
    private fun onCameraButtonClicked() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCameraCapture() {
        try {
            val dir = File(cacheDir, "camera_photos").apply { if (!exists()) mkdirs() }
            val photoFile = File(dir, "cam_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", photoFile)
            pendingCameraFile = photoFile
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "Không mở được máy ảnh: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // --- BACKGROUND IMAGE COMPRESSION + EXIF ROTATION ---
    private fun handleImagePicked(uri: Uri) {
        val reply = replyingToMessage
        clearReplyingTo()
        Toast.makeText(this, "Đang xử lý hình ảnh...", Toast.LENGTH_SHORT).show()

        ioExecutor.execute {
            try {
                // 1. Read bounds
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOpts)
                }
                val maxTarget = 960
                var sampleSize = 1
                while ((boundsOpts.outWidth / sampleSize) > maxTarget * 2 ||
                    (boundsOpts.outHeight / sampleSize) > maxTarget * 2
                ) {
                    sampleSize *= 2
                }

                // 2. Decode sampled bitmap
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val rawBitmap = contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: throw IllegalStateException("Không đọc được dữ liệu ảnh")

                // 3. Apply EXIF orientation rotation
                val rotationDegrees = try {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        val exif = ExifInterface(stream)
                        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                            else -> 0f
                        }
                    } ?: 0f
                } catch (_: Exception) {
                    0f
                }

                val orientedBitmap = if (rotationDegrees != 0f) {
                    val matrix = Matrix().apply { postRotate(rotationDegrees) }
                    Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true).also {
                        if (it != rawBitmap) rawBitmap.recycle()
                    }
                } else {
                    rawBitmap
                }

                // 4. Final scale down to max 960px
                val finalBitmap = if (orientedBitmap.width > maxTarget || orientedBitmap.height > maxTarget) {
                    val ratio = minOf(maxTarget.toFloat() / orientedBitmap.width, maxTarget.toFloat() / orientedBitmap.height)
                    val targetW = (orientedBitmap.width * ratio).toInt().coerceAtLeast(1)
                    val targetH = (orientedBitmap.height * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(orientedBitmap, targetW, targetH, true).also {
                        if (it != orientedBitmap) orientedBitmap.recycle()
                    }
                } else {
                    orientedBitmap
                }

                // 5. Compress (quality 72, retry 55 if > 500 KB)
                val byteOut = ByteArrayOutputStream()
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 72, byteOut)
                if (byteOut.size() > 500_000) {
                    byteOut.reset()
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, 55, byteOut)
                }
                val compressedBytes = byteOut.toByteArray()

                val imagesDir = File(cacheDir, "chat_images").apply { if (!exists()) mkdirs() }
                val localFile = File(imagesDir, "img_${System.currentTimeMillis()}.jpg")
                FileOutputStream(localFile).use { it.write(compressedBytes) }
                finalBitmap.recycle()

                val base64Image = "data:image/jpeg;base64," + Base64.encodeToString(compressedBytes, Base64.NO_WRAP)
                val now = System.currentTimeMillis()
                val currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
                val imageMsg = Message(
                    id = "media_$now",
                    conversationId = convId,
                    senderId = sessionManager.currentUser.id,
                    senderName = sessionManager.currentUser.displayName,
                    senderEmail = sessionManager.currentUser.email.trim().lowercase(),
                    text = "📷 Hình ảnh",
                    timestamp = currentTime,
                    isMe = true,
                    mediaUrl = base64Image,
                    messageType = "image",
                    serverTime = now,
                    replyToId = reply?.id,
                    replyToSender = reply?.senderName,
                    replyToText = reply?.previewSummary()
                )

                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    appendAndSyncMessage(imageMsg)
                }

                if (!appDataStore.customServerHost.isNullOrBlank()) {
                    val token = sessionManager.supabaseToken ?: "token"
                    ApiClient.signCloudinaryUpload(this@ChatActivity, convId, "image/jpeg", localFile.length(), token) { ticket ->
                        if (ticket != null) {
                            ApiClient.uploadToCloudinary(ticket, compressedBytes, localFile.name) { cdnUrl ->
                                if (!cdnUrl.isNullOrBlank()) {
                                    val updatedMsg = imageMsg.copy(mediaUrl = cdnUrl)
                                    ApiClient.sendMessageToServer(this@ChatActivity, convId, updatedMsg) {}
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@ChatActivity, "Không thể gửi ảnh: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    // --- VOICE RECORDING ---
    private fun onVoiceRecordClicked() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceRecording()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoiceRecording() {
        if (isRecordingVoice) return
        stopVoicePlayback()
        try {
            val dir = File(cacheDir, "voice_notes").apply { if (!exists()) mkdirs() }
            val file = File(dir, "voice_${System.currentTimeMillis()}.m4a")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16000)
                setAudioEncodingBitRate(24000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }

            mediaRecorder = recorder
            recordingFile = file
            recordingStartMs = System.currentTimeMillis()
            isRecordingVoice = true

            layoutChatInputBar.visibility = View.GONE
            layoutVoiceRecordBar.visibility = View.VISIBLE
            tvRecordTimer.text = "Đang ghi âm • 00:00"

            recordingDotAnimator?.cancel()
            recordingDotAnimator = ObjectAnimator.ofFloat(viewRecordingDot, "alpha", 1f, 0.25f).apply {
                duration = 600L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
            syncHandler.postDelayed(recordTimerRunnable, 500L)
        } catch (e: Exception) {
            isRecordingVoice = false
            mediaRecorder?.release()
            mediaRecorder = null
            Toast.makeText(this, "Không thể ghi âm: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopVoiceRecording(send: Boolean) {
        if (!isRecordingVoice) return
        isRecordingVoice = false
        syncHandler.removeCallbacks(recordTimerRunnable)
        recordingDotAnimator?.cancel()
        recordingDotAnimator = null
        viewRecordingDot.alpha = 1f

        val file = recordingFile
        val elapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).toInt()
        try {
            mediaRecorder?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null
        recordingFile = null

        layoutVoiceRecordBar.visibility = View.GONE
        layoutChatInputBar.visibility = View.VISIBLE

        if (!send) {
            file?.delete()
            return
        }

        if (file == null || !file.exists() || file.length() == 0L || elapsedSec < 1) {
            file?.delete()
            Toast.makeText(this, "Tin nhắn thoại quá ngắn (tối thiểu 1 giây)", Toast.LENGTH_SHORT).show()
            return
        }

        val reply = replyingToMessage
        clearReplyingTo()
        val finalDuration = elapsedSec.coerceIn(1, 60)
        ioExecutor.execute {
            try {
                val bytes = file.readBytes()
                val base64Audio = "data:audio/mp4;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
                val now = System.currentTimeMillis()
                val currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
                val voiceMsg = Message(
                    id = "voice_$now",
                    conversationId = convId,
                    senderId = sessionManager.currentUser.id,
                    senderName = sessionManager.currentUser.displayName,
                    senderEmail = sessionManager.currentUser.email.trim().lowercase(),
                    text = "🎤 Tin nhắn thoại",
                    timestamp = currentTime,
                    isMe = true,
                    mediaUrl = base64Audio,
                    messageType = "voice",
                    serverTime = now,
                    audioDurationSeconds = finalDuration,
                    replyToId = reply?.id,
                    replyToSender = reply?.senderName,
                    replyToText = reply?.previewSummary()
                )
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        appendAndSyncMessage(voiceMsg)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@ChatActivity, "Không thể gửi ghi âm: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    // --- VOICE PLAYBACK ---
    private fun toggleVoicePlayback(msg: Message) {
        if (playingVoiceMsgId == msg.id) {
            stopVoicePlayback()
            return
        }
        val mediaUrl = msg.mediaUrl
        if (mediaUrl.isNullOrBlank()) {
            Toast.makeText(this, "Không tìm thấy dữ liệu âm thanh", Toast.LENGTH_SHORT).show()
            return
        }

        stopVoicePlayback()
        playingVoiceMsgId = msg.id
        messageAdapter.setVoicePlaybackState(msg.id, 0)

        ioExecutor.execute {
            try {
                val dataSourcePath: String = if (mediaUrl.startsWith("data:audio")) {
                    val base64Part = mediaUrl.substringAfter("base64,")
                    val audioBytes = Base64.decode(base64Part, Base64.DEFAULT)
                    val playFile = File(cacheDir, "play_${msg.id}.m4a")
                    FileOutputStream(playFile).use { it.write(audioBytes) }
                    tempPlaybackFile = playFile
                    playFile.absolutePath
                } else {
                    mediaUrl
                }

                runOnUiThread {
                    if (isFinishing || isDestroyed || playingVoiceMsgId != msg.id) return@runOnUiThread
                    try {
                        val mp = MediaPlayer()
                        mp.setDataSource(dataSourcePath)
                        mp.setOnPreparedListener { player ->
                            if (playingVoiceMsgId == msg.id) {
                                player.start()
                                syncHandler.post(voiceProgressRunnable)
                            }
                        }
                        mp.setOnCompletionListener { stopVoicePlayback() }
                        mp.setOnErrorListener { _, _, _ ->
                            stopVoicePlayback()
                            Toast.makeText(this@ChatActivity, "Không thể phát tin nhắn thoại", Toast.LENGTH_SHORT).show()
                            true
                        }
                        mediaPlayer = mp
                        mp.prepareAsync()
                    } catch (e: Exception) {
                        stopVoicePlayback()
                        Toast.makeText(this@ChatActivity, "Lỗi phát âm thanh: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    stopVoicePlayback()
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@ChatActivity, "Không thể giải mã âm thanh", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun stopVoicePlayback() {
        syncHandler.removeCallbacks(voiceProgressRunnable)
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        playingVoiceMsgId = null
        tempPlaybackFile?.delete()
        tempPlaybackFile = null
        if (::messageAdapter.isInitialized) {
            messageAdapter.setVoicePlaybackState(null, 0)
        }
    }

    // --- REPLY / SEARCH / SCROLL ---
    private fun setReplyingTo(msg: Message) {
        replyingToMessage = msg
        layoutReplyPreview.visibility = View.VISIBLE
        tvReplyPreviewSender.text = "Trả lời ${if (msg.isMe) "chính bạn" else msg.senderName.ifBlank { contactTitle }}"
        tvReplyPreviewText.text = msg.previewSummary()
        etMessageInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(etMessageInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun clearReplyingTo() {
        replyingToMessage = null
        layoutReplyPreview.visibility = View.GONE
    }

    private fun scrollToMessageId(messageId: String) {
        val index = messages.indexOfFirst { it.id == messageId }
        if (index >= 0) {
            rvMessages.smoothScrollToPosition(index)
            messageAdapter.setHighlightedMessage(messageId)
            syncHandler.postDelayed({
                if (!isFinishing && !isDestroyed && layoutChatSearch.visibility != View.VISIBLE) {
                    messageAdapter.setHighlightedMessage(null)
                }
            }, 2200L)
        } else {
            Toast.makeText(this, "Không tìm thấy tin nhắn gốc trên máy", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateSearchMatches(query: String, shouldJump: Boolean) {
        searchMatchIds.clear()
        if (query.isEmpty()) {
            currentSearchIndex = -1
            tvSearchCount.text = ""
            messageAdapter.setHighlightedMessage(null)
            return
        }
        messages.forEach { msg ->
            if (!msg.isRecalled && msg.text.contains(query, ignoreCase = true)) {
                searchMatchIds.add(msg.id)
            }
        }
        if (searchMatchIds.isEmpty()) {
            currentSearchIndex = -1
            tvSearchCount.text = "0/0"
            messageAdapter.setHighlightedMessage(null)
        } else {
            if (shouldJump || currentSearchIndex !in searchMatchIds.indices) {
                currentSearchIndex = searchMatchIds.lastIndex
            }
            val matchId = searchMatchIds[currentSearchIndex]
            tvSearchCount.text = "${currentSearchIndex + 1}/${searchMatchIds.size}"
            messageAdapter.setHighlightedMessage(matchId)
            val msgIdx = messages.indexOfFirst { it.id == matchId }
            if (msgIdx >= 0) {
                rvMessages.smoothScrollToPosition(msgIdx)
            }
        }
    }

    private fun jumpToSearchMatch(delta: Int) {
        if (searchMatchIds.isEmpty()) return
        currentSearchIndex = (currentSearchIndex + delta + searchMatchIds.size) % searchMatchIds.size
        val matchId = searchMatchIds[currentSearchIndex]
        tvSearchCount.text = "${currentSearchIndex + 1}/${searchMatchIds.size}"
        messageAdapter.setHighlightedMessage(matchId)
        val msgIdx = messages.indexOfFirst { it.id == matchId }
        if (msgIdx >= 0) {
            rvMessages.smoothScrollToPosition(msgIdx)
        }
    }

    // --- LEGACY HTTP SYNC (only if customServerHost configured) ---
    private fun pollMessagesFromServer() {
        if (isSyncing || appDataStore.customServerHost.isNullOrBlank()) return
        isSyncing = true

        ApiClient.syncMessages(this, convId, sessionManager.currentUser.id) { remoteMessages ->
            isSyncing = false
            if (remoteMessages.isNotEmpty()) {
                val clearedAt = appDataStore.getChatClearedAt(convId)
                val hiddenIds = appDataStore.getHiddenMessageIds(convId)
                var hasNew = false
                for (remoteMsg in remoteMessages) {
                    if (hiddenIds.contains(remoteMsg.id)) continue
                    if (clearedAt > 0L && remoteMsg.serverTime <= clearedAt) continue
                    val existingIndex = messages.indexOfFirst { it.id == remoteMsg.id }
                    if (existingIndex == -1) {
                        messages.add(remoteMsg)
                        appDataStore.addMessage(convId, remoteMsg)
                        hasNew = true
                    } else if (messages[existingIndex] != remoteMsg) {
                        messages[existingIndex] = remoteMsg
                        appDataStore.updateMessage(convId, remoteMsg)
                        hasNew = true
                    }
                }
                if (hasNew) {
                    messages.sortBy { it.serverTime }
                    messageAdapter.submitMessages(messages)
                    rvMessages.smoothScrollToPosition(messages.size - 1)
                }
            }
        }
    }

    // --- MESSAGE ACTIONS & REACTIONS SHEET ---
    private fun showMessageActionsSheet(msg: Message) {
        val bottomSheet = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_message_actions, null)
        bottomSheet.setContentView(view)

        val layoutQuickReactions: LinearLayout = view.findViewById(R.id.layoutQuickReactions)
        val actionReply: LinearLayout = view.findViewById(R.id.actionReply)
        val actionCopy: LinearLayout = view.findViewById(R.id.actionCopy)
        val actionPin: LinearLayout = view.findViewById(R.id.actionPin)
        val tvPinLabel: TextView = view.findViewById(R.id.tvPinActionLabel)
        val actionRecall: LinearLayout = view.findViewById(R.id.actionRecall)
        val actionDeleteLocal: LinearLayout = view.findViewById(R.id.actionDeleteLocal)

        val myKey = FirebaseSyncManager.sanitizeEmailKey(sessionManager.currentUser.email)
        val currentReactions = msg.safeReactions()

        if (msg.isRecalled) {
            layoutQuickReactions.visibility = View.GONE
            actionReply.visibility = View.GONE
            actionCopy.visibility = View.GONE
            actionPin.visibility = View.GONE
            actionRecall.visibility = View.GONE
        } else {
            val reactionButtons = listOf(
                R.id.reactHeart to "❤️",
                R.id.reactLike to "👍",
                R.id.reactHaha to "😂",
                R.id.reactWow to "😮",
                R.id.reactSad to "😢",
                R.id.reactAngry to "😠"
            )
            reactionButtons.forEach { (id, emoji) ->
                val tv: TextView = view.findViewById(id)
                if (currentReactions[myKey] == emoji) {
                    tv.setBackgroundResource(R.drawable.bg_pill_soft)
                }
                tv.setOnClickListener {
                    bottomSheet.dismiss()
                    val updatedReactions = currentReactions.toMutableMap()
                    if (updatedReactions[myKey] == emoji) {
                        updatedReactions.remove(myKey)
                    } else {
                        updatedReactions[myKey] = emoji
                    }
                    val updatedMsg = msg.copy(reactions = updatedReactions.ifEmpty { null })
                    updateMessageInPlace(updatedMsg)
                    FirebaseSyncManager.toggleMessageReaction(
                        convId = convId,
                        messageId = msg.id,
                        userEmail = sessionManager.currentUser.email,
                        emoji = emoji,
                        currentReactions = currentReactions
                    )
                }
            }

            tvPinLabel.text = if (pinnedMessageId == msg.id) "Bỏ ghim tin nhắn" else "Ghim tin nhắn"
            actionCopy.visibility = if (msg.messageType == "text" || msg.messageType == "sticker") View.VISIBLE else View.GONE
            actionRecall.visibility = if (msg.isMe && msg.messageType != "call") View.VISIBLE else View.GONE
        }

        actionReply.setOnClickListener {
            bottomSheet.dismiss()
            setReplyingTo(msg)
        }

        actionCopy.setOnClickListener {
            bottomSheet.dismiss()
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("ConnectX message", msg.text))
            Toast.makeText(this, "Đã sao chép tin nhắn", Toast.LENGTH_SHORT).show()
        }

        actionPin.setOnClickListener {
            bottomSheet.dismiss()
            if (pinnedMessageId == msg.id) {
                FirebaseSyncManager.pinMessage(convId, null)
                pinnedMessageId = ""
                layoutPinnedBanner.visibility = View.GONE
                Toast.makeText(this, "Đã bỏ ghim tin nhắn", Toast.LENGTH_SHORT).show()
            } else {
                FirebaseSyncManager.pinMessage(convId, msg)
                pinnedMessageId = msg.id
                layoutPinnedBanner.visibility = View.VISIBLE
                tvPinnedSender.text = "Tin nhắn đã ghim • ${msg.senderName.ifBlank { contactTitle }}"
                tvPinnedText.text = msg.previewSummary()
                Toast.makeText(this, "Đã ghim tin nhắn", Toast.LENGTH_SHORT).show()
            }
        }

        actionRecall.setOnClickListener {
            bottomSheet.dismiss()
            AlertDialog.Builder(this)
                .setTitle("Thu hồi tin nhắn?")
                .setMessage("Tin nhắn này sẽ bị thu hồi ở cả hai phía.")
                .setPositiveButton("Thu hồi") { _, _ ->
                    val isLatest = messages.lastOrNull()?.id == msg.id
                    val recalled = msg.copy(
                        isRecalled = true,
                        text = "Tin nhắn đã được thu hồi",
                        mediaUrl = null,
                        reactions = null
                    )
                    updateMessageInPlace(recalled)
                    FirebaseSyncManager.recallMessage(convId, msg.id, isLatest)
                    Toast.makeText(this, "Đã thu hồi tin nhắn", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Hủy", null)
                .show()
        }

        actionDeleteLocal.setOnClickListener {
            bottomSheet.dismiss()
            AlertDialog.Builder(this)
                .setTitle("Xóa tin nhắn phía bạn?")
                .setMessage("Tin nhắn chỉ bị ẩn trên máy của bạn, đối phương vẫn xem được.")
                .setPositiveButton("Xóa") { _, _ ->
                    appDataStore.hideMessageLocally(convId, msg.id)
                    messages.removeAll { it.id == msg.id }
                    messageAdapter.submitMessages(messages)
                    Toast.makeText(this, "Đã xóa tin nhắn ở phía bạn", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Hủy", null)
                .show()
        }

        bottomSheet.show()
    }

    private fun updateMessageInPlace(updated: Message) {
        val idx = messages.indexOfFirst { it.id == updated.id }
        if (idx >= 0) {
            messages[idx] = updated
            messages.sortBy { it.serverTime }
            appDataStore.updateMessage(convId, updated)
            messageAdapter.submitMessages(messages)
        }
    }

    // --- STICKER & EMOJI PICKER (Zalo style) ---
    private data class EmojiCategory(
        val title: String,
        val icon: String,
        val emojis: List<String>,
        val isSticker: Boolean = false
    )

    private fun showEmojiAndStickerSelector() {
        val bottomSheet = BottomSheetDialog(this)
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_emoji_picker, null)
        bottomSheet.setContentView(dialogView)

        val categories = listOf(
            EmojiCategory(
                title = "Nhãn dán nhanh",
                icon = "🎉",
                emojis = listOf(
                    "👍", "❤️", "😂", "🥰", "😍", "🎉", "🔥", "🙏",
                    "👏", "😭", "🥳", "😎", "🤣", "😘", "💯", "✨",
                    "🌸", "💐", "☕", "🍜", "🎂", "💪", "👌", "🤝"
                ),
                isSticker = true
            ),
            EmojiCategory("Mặt cười & Cảm xúc", "😀", listOf(
                "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂", "🙂", "🙃", "😉", "😊", "😇", "🥰",
                "😍", "🤩", "😘", "😗", "😚", "😙", "😋", "😛", "😜", "🤪", "😝", "🤑", "🤗", "🤭",
                "🤫", "🤔", "🤐", "🤨", "😐", "😑", "😶", "😏", "😒", "🙄", "😬", "🤥", "😌", "😔",
                "😪", "🤤", "😴", "😷", "🤒", "🤕", "🤢", "🤮", "🤧", "🥵", "🥶", "🥴", "😵", "🤯",
                "🤠", "🥳", "😎", "🤓", "🧐", "🤡", "👻", "💩", "👽", "🤖", "🎃"
            )),
            EmojiCategory("Cử chỉ & Người", "👍", listOf(
                "👍", "👎", "👊", "✊", "🤛", "🤜", "🤞", "✌️", "🤟", "🤘", "👌", "🤏", "👈", "👉",
                "👆", "👇", "☝️", "✋", "🤚", "🖐️", "🖖", "👋", "🤙", "💪", "✍️", "🙏", "🤝", "👏",
                "🙌", "👐", "🤲", "🦶", "👂", "👃", "🧠", "👀", "👁️", "👅", "👄", "👶", "👧", "🧒",
                "👦", "👩", "🧑", "👨", "👵", "🧓", "👴", "🙋", "🙆", "🙅", "💁", "🤷"
            )),
            EmojiCategory("Trái tim & Tình cảm", "❤️", listOf(
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "🤎", "💔", "❣️", "💕", "💞", "💓",
                "💗", "💖", "💘", "💝", "💟", "💌", "💋", "💯", "💢", "💥", "💫", "💦", "💨", "💣",
                "💬", "🗨️", "🗯️", "💭", "💤", "🔥", "✨", "⭐", "🌟", "❤️‍🔥", "❤️‍🩹"
            )),
            EmojiCategory("Động vật & Cây cỏ", "🐶", listOf(
                "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼", "🐨", "🐯", "🦁", "🐮", "🐷", "🐸",
                "🐵", "🐔", "🐧", "🐦", "🐤", "🦆", "🦅", "🦉", "🦇", "🐺", "🐗", "🐴", "🦄", "🐝",
                "🐛", "🦋", "🐌", "🐞", "🐜", "🐢", "🐍", "🐙", "🐬", "🐳", "🦈", "💐", "🌸", "🌹",
                "🌻", "🌺", "🌷", "🌱", "🌲", "🌳", "🌴", "🌵", "🍀", "🍁", "🍂", "🍃", "🍄", "🌈"
            )),
            EmojiCategory("Đồ ăn & Thức uống", "🍕", listOf(
                "🍏", "🍎", "🍐", "🍊", "🍋", "🍌", "🍉", "🍇", "🍓", "🍈", "🍒", "🍑", "🍍", "🥥",
                "🥝", "🍅", "🥑", "🥦", "🌽", "🥕", "🥔", "🥐", "🍞", "🥖", "🥨", "🧀", "🍳", "🥞",
                "🧇", "🥓", "🥩", "🍗", "🍔", "🍟", "🍕", "🌭", "🥪", "🌮", "🌯", "🍝", "🍜", "🍲",
                "🍛", "🍣", "🍱", "🥟", "🍤", "🍦", "🍧", "🍨", "🍩", "🍪", "🎂", "🍰", "🧁", "🍫",
                "🍬", "🍭", "🍮", "🍿", "☕", "🍵", "🧃", "🥤", "🍺", "🍻", "🥂", "🍷"
            )),
            EmojiCategory("Hoạt động & Đồ vật", "⚽", listOf(
                "⚽", "🏀", "🏈", "⚾", "🎾", "🏐", "🏉", "🎱", "🏓", "🏸", "🥊", "🥋", "🎯", "🎮",
                "🎲", "🎳", "🎸", "🎹", "🥁", "🎷", "🎺", "🎻", "🏆", "🥇", "🥈", "🥉", "🏅", "🎖️",
                "🎫", "🎬", "🎨", "🚗", "🚕", "🚙", "🚌", "🏎️", "🚓", "🚑", "🚒", "🚲", "🛴", "✈️",
                "🚀", "🛸", "🚢", "⌚", "📱", "💻", "📷", "🎥", "📞", "💡", "💰", "💵", "💳", "💎",
                "🎁", "🎈", "🎉", "🎊", "🔔", "🔑", "🔒"
            ))
        )

        val rvEmojiGrid: RecyclerView = dialogView.findViewById(R.id.rvEmojiGrid)
        val tvCategoryTitle: TextView = dialogView.findViewById(R.id.tvEmojiCategoryTitle)
        val layoutCategories: LinearLayout = dialogView.findViewById(R.id.layoutEmojiCategories)
        val btnBackspace: ImageView = dialogView.findViewById(R.id.btnEmojiBackspace)
        val btnDone: TextView = dialogView.findViewById(R.id.btnEmojiDone)

        var selectedCategory = categories[0]
        tvCategoryTitle.text = selectedCategory.title
        rvEmojiGrid.layoutManager = GridLayoutManager(this, 6)
        val emojiAdapter = EmojiAdapter(selectedCategory.emojis) { item ->
            if (selectedCategory.isSticker) {
                sendStickerMessage(item)
                bottomSheet.dismiss()
            } else {
                val start = etMessageInput.selectionStart.coerceAtLeast(0)
                val end = etMessageInput.selectionEnd.coerceAtLeast(0)
                etMessageInput.text.replace(minOf(start, end), maxOf(start, end), item)
            }
        }
        rvEmojiGrid.adapter = emojiAdapter

        val categoryViews = mutableListOf<TextView>()
        for ((index, category) in categories.withIndex()) {
            val tabView = TextView(this).apply {
                text = "${category.icon} ${category.title.split(" ").first()}"
                textSize = 14f
                setPadding(28, 16, 28, 16)
                setTextColor(if (index == 0) getColor(R.color.colorPrimary) else getColor(R.color.text_muted))
                setBackgroundResource(if (index == 0) R.drawable.bg_pill_soft else android.R.color.transparent)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedCategory = category
                    for ((i, v) in categoryViews.withIndex()) {
                        if (i == index) {
                            v.setTextColor(getColor(R.color.colorPrimary))
                            v.setBackgroundResource(R.drawable.bg_pill_soft)
                        } else {
                            v.setTextColor(getColor(R.color.text_muted))
                            v.setBackgroundResource(android.R.color.transparent)
                        }
                    }
                    tvCategoryTitle.text = category.title
                    emojiAdapter.updateList(category.emojis)
                    rvEmojiGrid.scrollToPosition(0)
                }
            }
            categoryViews.add(tabView)
            layoutCategories.addView(tabView)
        }

        btnBackspace.setOnClickListener {
            val start = etMessageInput.selectionStart
            val end = etMessageInput.selectionEnd
            val text = etMessageInput.text
            if (start > 0 && start == end) {
                val codePointBefore = Character.codePointBefore(text, start)
                val charCount = Character.charCount(codePointBefore)
                text.delete(start - charCount, start)
            } else if (start != end) {
                text.delete(minOf(start, end), maxOf(start, end))
            }
        }
        btnDone.setOnClickListener { bottomSheet.dismiss() }
        bottomSheet.show()
    }

    // --- CHAT OPTIONS MENU ---
    private fun showChatOptions() {
        val bottomSheet = BottomSheetDialog(this)
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_chat_options, null)
        bottomSheet.setContentView(dialogView)

        val tvOptionAvatar: TextView = dialogView.findViewById(R.id.tvOptionAvatar)
        val tvOptionName: TextView = dialogView.findViewById(R.id.tvOptionName)
        val tvOptionEmail: TextView = dialogView.findViewById(R.id.tvOptionEmail)
        val tvNicknameSub: TextView = dialogView.findViewById(R.id.tvOptionNicknameSub)
        val tvMediaCount: TextView = dialogView.findViewById(R.id.tvOptionMediaCount)
        val tvNotificationStatus: TextView = dialogView.findViewById(R.id.tvOptionNotificationStatus)
        val switchNotification: SwitchMaterial = dialogView.findViewById(R.id.switchOptionNotification)

        val llVoiceCall: LinearLayout = dialogView.findViewById(R.id.llOptionVoiceCall)
        val llVideoCall: LinearLayout = dialogView.findViewById(R.id.llOptionVideoCall)
        val llSearch: LinearLayout = dialogView.findViewById(R.id.llOptionSearch)

        val itemSearchChat: LinearLayout = dialogView.findViewById(R.id.itemOptionSearchChat)
        val itemEditNickname: LinearLayout = dialogView.findViewById(R.id.itemOptionEditNickname)
        val itemMediaFiles: LinearLayout = dialogView.findViewById(R.id.itemOptionMediaFiles)
        val itemDeleteHistory: LinearLayout = dialogView.findViewById(R.id.itemOptionDeleteHistory)

        tvOptionName.text = contactTitle
        UiAppearanceHelper.applyAvatarStyle(tvOptionAvatar, contactTitle)
        tvOptionEmail.text = contactEmail.ifBlank { "Tài khoản nội bộ" }

        val currentNickname = appDataStore.getNickname(contactEmail)
        tvNicknameSub.text = if (!currentNickname.isNullOrBlank()) "Biệt danh: $currentNickname" else "Đặt tên gợi nhớ cho người này"

        val mediaMessages = messages.filter {
            !it.isRecalled && it.messageType == "image" && !it.mediaUrl.isNullOrBlank()
        }
        tvMediaCount.text = "${mediaMessages.size} hình ảnh trong đoạn chat"

        val isMuted = appDataStore.isChatMuted(convId)
        switchNotification.isChecked = !isMuted
        tvNotificationStatus.text = if (!isMuted) "Đang bật thông báo" else "Đã tắt thông báo"

        llVoiceCall.setOnClickListener {
            bottomSheet.dismiss()
            btnChatVoiceCall.performClick()
        }
        llVideoCall.setOnClickListener {
            bottomSheet.dismiss()
            btnChatVideoCall.performClick()
        }

        val openSearchAction = {
            bottomSheet.dismiss()
            layoutChatSearch.visibility = View.VISIBLE
            etSearchMessage.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(etSearchMessage, InputMethodManager.SHOW_IMPLICIT)
        }
        llSearch.setOnClickListener { openSearchAction() }
        itemSearchChat.setOnClickListener { openSearchAction() }

        itemEditNickname.setOnClickListener {
            bottomSheet.dismiss()
            val input = EditText(this).apply {
                setText(contactTitle)
                setSelection(text.length)
                setPadding(48, 32, 48, 32)
                hint = "Nhập biệt danh mới"
            }
            AlertDialog.Builder(this)
                .setTitle("Đổi biệt danh")
                .setMessage("Đặt biệt danh hiển thị riêng cho người này:")
                .setView(input)
                .setPositiveButton("Lưu") { _, _ ->
                    val newNick = input.text.toString().trim()
                    appDataStore.setNickname(contactEmail, newNick)
                    val defaultFallback = if (contactEmail.isNotBlank()) contactEmail.substringBefore("@") else "Bạn bè"
                    contactTitle = if (newNick.isNotBlank()) newNick else defaultFallback
                    tvChatContactName.text = contactTitle
                    UiAppearanceHelper.applyAvatarStyle(tvChatAvatar, contactTitle)
                    appDataStore.updateConversationTitle(convId, contactTitle)
                    if (contactEmail.isNotBlank()) {
                        appDataStore.updateContactDisplayName(contactEmail, contactTitle)
                    }
                    Toast.makeText(this, "Đã cập nhật biệt danh: $contactTitle", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Hủy", null)
                .show()
        }

        itemMediaFiles.setOnClickListener {
            bottomSheet.dismiss()
            showMediaGalleryDialog(mediaMessages)
        }

        switchNotification.setOnCheckedChangeListener { _, isChecked ->
            appDataStore.setChatMuted(convId, !isChecked)
            tvNotificationStatus.text = if (isChecked) "Đang bật thông báo" else "Đã tắt thông báo"
            Toast.makeText(this, if (isChecked) "Đã bật thông báo đoạn chat" else "Đã tắt thông báo đoạn chat", Toast.LENGTH_SHORT).show()
        }

        itemDeleteHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Xóa lịch sử trò chuyện?")
                .setMessage("Tất cả tin nhắn trong đoạn chat với \"$contactTitle\" sẽ bị xóa khỏi máy của bạn. Hành động này không thể hoàn tác.")
                .setPositiveButton("Xóa tất cả") { _, _ ->
                    appDataStore.clearMessages(convId)
                    messages.clear()
                    messageAdapter.submitMessages(messages)
                    Toast.makeText(this, "Đã xóa toàn bộ lịch sử trò chuyện", Toast.LENGTH_SHORT).show()
                    bottomSheet.dismiss()
                }
                .setNegativeButton("Hủy", null)
                .show()
        }

        bottomSheet.show()
    }

    private fun showMediaGalleryDialog(mediaList: List<Message>) {
        val bottomSheet = BottomSheetDialog(this)
        val galleryView = LayoutInflater.from(this).inflate(R.layout.dialog_media_gallery, null)
        bottomSheet.setContentView(galleryView)

        val tvEmpty: TextView = galleryView.findViewById(R.id.tvEmptyGallery)
        val rvGallery: RecyclerView = galleryView.findViewById(R.id.rvMediaGallery)
        val btnClose: ImageView = galleryView.findViewById(R.id.btnGalleryClose)

        btnClose.setOnClickListener { bottomSheet.dismiss() }

        if (mediaList.isEmpty()) {
            tvEmpty.visibility = View.VISIBLE
            rvGallery.visibility = View.GONE
        } else {
            tvEmpty.visibility = View.GONE
            rvGallery.visibility = View.VISIBLE
            rvGallery.layoutManager = GridLayoutManager(this, 3)
            rvGallery.adapter = MediaGalleryAdapter(mediaList)
        }
        bottomSheet.show()
    }
}
