package com.vhn.connectx

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Rational
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.connectx.screencapture.ScreenCaptureModule
import com.connectx.screencapture.ScreenCaptureService
import com.google.firebase.firestore.ListenerRegistration
import com.vhn.connectx.data.AppDataStore
import com.vhn.connectx.model.CallHistoryItem
import com.vhn.connectx.model.Message
import com.vhn.connectx.model.SessionManager
import com.vhn.connectx.net.FirebaseSyncManager
import com.vhn.connectx.ui.UiAppearanceHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class CallActivity : AppCompatActivity() {

    companion object {
        var isCallActive = false
        private const val VIDEO_CONTROLS_AUTO_HIDE_MS = 5000L
    }

    // Root & Backdrop Views
    private lateinit var callRootContainer: RelativeLayout
    private lateinit var callAmbientBackdrop: View
    private lateinit var viewAmbientOrbTop: View
    private lateinit var viewAmbientOrbBottom: View
    private lateinit var videoContainer: View
    private lateinit var scrimTop: View
    private lateinit var scrimBottom: View

    // Top Header Bar
    private lateinit var layoutTopBar: LinearLayout
    private lateinit var btnMinimizeCall: ImageButton
    private lateinit var btnSwitchCamera: ImageButton
    private lateinit var layoutCallQualityBadge: View
    private lateinit var layoutVideoCompactHeader: LinearLayout
    private lateinit var tvCompactContactName: TextView
    private lateinit var tvCompactTimer: TextView

    // Center Caller Info & Visualizers
    private lateinit var callHeaderLayout: LinearLayout
    private lateinit var viewRippleRing1: View
    private lateinit var viewRippleRing2: View
    private lateinit var viewRippleRing3: View
    private lateinit var viewAvatarHalo: View
    private lateinit var tvCallAvatar: TextView
    private lateinit var tvCallContactName: TextView
    private lateinit var tvCallStatus: TextView
    private lateinit var tvCallTimer: TextView
    private lateinit var layoutVoiceWave: LinearLayout
    private lateinit var voiceBars: List<View>

    // Screen Share Pill
    private lateinit var layoutScreenShareBanner: LinearLayout
    private lateinit var viewScreenShareDot: View
    private lateinit var tvScreenShareBannerText: TextView
    private lateinit var btnStopScreenShareQuick: TextView

    // Dedicated PiP Views
    private lateinit var layoutPipFallback: LinearLayout
    private lateinit var tvPipAvatar: TextView
    private lateinit var tvPipContactName: TextView
    private lateinit var tvPipTimer: TextView

    // Active Call Bottom Dock
    private lateinit var callControlsContainer: LinearLayout
    private lateinit var callControlsBar: LinearLayout
    private lateinit var btnToggleSpeaker: ImageButton
    private lateinit var tvSpeakerLabel: TextView
    private lateinit var btnToggleMic: ImageButton
    private lateinit var tvMicLabel: TextView
    private lateinit var btnToggleVideo: ImageButton
    private lateinit var tvVideoLabel: TextView
    private lateinit var btnToggleScreenShare: ImageButton
    private lateinit var tvScreenShareLabel: TextView
    private lateinit var btnEndCall: ImageButton

    // Incoming Call Action Bar
    private lateinit var layoutIncomingCallActions: LinearLayout
    private lateinit var layoutAcceptChevrons: View
    private lateinit var ivAcceptSwipeHint1: ImageView
    private lateinit var ivAcceptSwipeHint2: ImageView
    private lateinit var viewAcceptGlow1: View
    private lateinit var viewAcceptGlow2: View
    private lateinit var btnAcceptCall: ImageButton
    private lateinit var btnDeclineCall: ImageButton
    private lateinit var tvAcceptLabel: TextView
    private lateinit var tvIncomingHint: TextView

    // WebRTC Video Surfaces
    private lateinit var remoteVideoView: org.webrtc.SurfaceViewRenderer
    private lateinit var localVideoView: org.webrtc.SurfaceViewRenderer
    private lateinit var cardLocalVideo: androidx.cardview.widget.CardView

    private lateinit var screenCaptureModule: ScreenCaptureModule
    private lateinit var sessionManager: SessionManager
    private var webRtcManager: com.vhn.connectx.net.WebRtcManager? = null

    // Call State
    private var isMicMuted = false
    private var isVideoEnabled = true
    private var isSpeakerOn = true
    private var isScreenSharing = false
    private var isIncoming = false
    private var isCallAccepted = false
    private var isCallLogged = false
    private var hasRemoteVideo = false
    private var areVideoControlsVisible = true
    private var isFlippingCamera = false

    private var lastDragX: Float? = null
    private var lastDragY: Float? = null
    private var insetTopPx: Int = 0
    private var insetBottomPx: Int = 0

    private var callId: String = ""
    private var contactName: String = ""
    private var contactEmail: String = ""

    private var callStatusListener: ListenerRegistration? = null
    private var ringtone: Ringtone? = null

    // Animation Controllers (all cleanly cancelled on state switch / destroy)
    private var ambientAnimator: AnimatorSet? = null
    private var radarAnimator: AnimatorSet? = null
    private var incomingAnimator: AnimatorSet? = null
    private var voiceWaveAnimator: AnimatorSet? = null
    private var screenShareDotAnimator: ObjectAnimator? = null
    private var statusPulseAnimator: ObjectAnimator? = null

    private var callSeconds = 0
    private val timerHandler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            callSeconds++
            val minutes = callSeconds / 60
            val seconds = callSeconds % 60
            val timeStr = String.format("%02d:%02d", minutes, seconds)
            tvCallTimer.text = timeStr
            if (::tvCompactTimer.isInitialized) {
                tvCompactTimer.text = timeStr
            }
            if (::tvPipTimer.isInitialized) {
                tvPipTimer.text = timeStr
            }
            timerHandler.postDelayed(this, 1000)
        }
    }

    private val controlsAutoHideHandler = Handler(Looper.getMainLooper())
    private val controlsAutoHideRunnable = Runnable {
        if (hasRemoteVideo && isCallAccepted && !isFinishing && !isDestroyed && !isInPipModeNow()) {
            setVideoControlsVisible(false)
        }
    }

    private val connectingTimeoutHandler = Handler(Looper.getMainLooper())
    private val ringingTimeoutHandler = Handler(Looper.getMainLooper())
    private val CONNECTING_TIMEOUT_MS = 15000L // 15 seconds without ringing -> Unreachable
    private val RINGING_TIMEOUT_MS = 30000L    // 30 seconds ringing without answer -> Missed call
    private var isRingingReceived = false
    private var pendingScreenCaptureData: Intent? = null

    private fun isInPipModeNow(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
    }

    private fun dismissNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.cancel(1002)
            nm.cancelAll()
            androidx.core.app.NotificationManagerCompat.from(this).cancel(1002)
            androidx.core.app.NotificationManagerCompat.from(this).cancelAll()
        } catch (e: Exception) {
            // Ignore
        }
    }

    private val captureReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val message = intent.getStringExtra("message") ?: ""

            when (action) {
                ScreenCaptureService.BROADCAST_SCREEN_CAPTURE_STARTED -> {
                    isScreenSharing = true
                    updateScreenShareUI(true, "Đang chia sẻ màn hình")
                    val captureData = pendingScreenCaptureData
                    if (captureData != null) {
                        try {
                            webRtcManager?.startScreenShare(captureData)
                            Toast.makeText(this@CallActivity, "Đang phát trực tiếp màn hình qua WebRTC", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Log.e("CallActivity", "Error starting WebRTC screen share: ${e.message}", e)
                            Toast.makeText(this@CallActivity, "Lỗi kết nối màn hình: ${e.message}", Toast.LENGTH_LONG).show()
                            isScreenSharing = false
                            updateScreenShareUI(false, "")
                        }
                    }
                }
                ScreenCaptureService.BROADCAST_SCREEN_CAPTURE_STOPPED -> {
                    isScreenSharing = false
                    pendingScreenCaptureData = null
                    webRtcManager?.stopScreenShare()
                    updateScreenShareUI(false, "")
                    Toast.makeText(this@CallActivity, "Đã dừng chia sẻ màn hình", Toast.LENGTH_SHORT).show()
                }
                ScreenCaptureService.BROADCAST_SCREEN_CAPTURE_ERROR -> {
                    isScreenSharing = false
                    pendingScreenCaptureData = null
                    webRtcManager?.stopScreenShare()
                    updateScreenShareUI(false, "")
                    Toast.makeText(this@CallActivity, "Lỗi chia sẻ màn hình: $message", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val micGranted = permissions[Manifest.permission.RECORD_AUDIO] ?: false
        val cameraGranted = permissions[Manifest.permission.CAMERA] ?: false
        if (micGranted) {
            Log.i("CallActivity", "Microphone permission granted")
        } else {
            Toast.makeText(this, "Cần cấp quyền Micro để đàm thoại", Toast.LENGTH_SHORT).show()
        }
        if (isVideoEnabled && !cameraGranted) {
            Toast.makeText(this, "Cần cấp quyền Camera để bật hình ảnh", Toast.LENGTH_SHORT).show()
        }
    }

    private fun checkAndRequestCallPermissions() {
        val permissionsNeeded = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionsNeeded.add(Manifest.permission.RECORD_AUDIO)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionsNeeded.add(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (permissionsNeeded.isNotEmpty()) {
            permissionLauncher.launch(permissionsNeeded.toTypedArray())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dismissNotification()
        com.vhn.connectx.service.CallBackgroundService.stopRinging(this)
        Handler(Looper.getMainLooper()).postDelayed({ dismissNotification() }, 300)

        val autoAccept = intent.getBooleanExtra("EXTRA_AUTO_ACCEPT", false)
        Log.i("CallActivity", "onNewIntent: autoAccept=$autoAccept, isCallAccepted=$isCallAccepted")
        if (autoAccept && !isCallAccepted) {
            acceptIncomingCall()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(UiAppearanceHelper.wrapContextWithFontScale(newBase))
    }

    override fun onResume() {
        super.onResume()
        dismissNotification()
        com.vhn.connectx.service.CallBackgroundService.stopRinging(this)
        Handler(Looper.getMainLooper()).postDelayed({ dismissNotification() }, 300)
        Handler(Looper.getMainLooper()).postDelayed({ dismissNotification() }, 1000)
        val autoAccept = intent?.getBooleanExtra("EXTRA_AUTO_ACCEPT", false) ?: false
        if (autoAccept && !isCallAccepted && isIncoming) {
            acceptIncomingCall()
        }
        updatePictureInPictureParams()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isCallActive = true
        dismissNotification()
        com.vhn.connectx.service.CallBackgroundService.stopRinging(this)
        Handler(Looper.getMainLooper()).postDelayed({ dismissNotification() }, 300)

        // Immersive edge-to-edge system bars (like Zalo / Messenger)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        // Wake screen and show over lockscreen like Zalo / Messenger
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Request dismissing keyguard if locked
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            keyguardManager?.requestDismissKeyguard(this, null)
        }

        setContentView(R.layout.activity_call)

        sessionManager = SessionManager(this)
        contactName = intent.getStringExtra("EXTRA_CONTACT_NAME") ?: "Bạn bè"
        contactEmail = intent.getStringExtra("EXTRA_CONTACT_EMAIL") ?: ""
        isVideoEnabled = intent.getBooleanExtra("EXTRA_IS_VIDEO", true)
        isIncoming = intent.getBooleanExtra("EXTRA_IS_INCOMING", false)
        callId = intent.getStringExtra("EXTRA_CALL_ID") ?: "call_${System.currentTimeMillis()}"
        // Video calls default to Speaker ON, voice calls default to Earpiece (like Zalo / Messenger)
        isSpeakerOn = isVideoEnabled

        // Save into call history
        val callItem = CallHistoryItem(
            id = callId,
            contactName = contactName,
            timestamp = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date()),
            isVideo = isVideoEnabled,
            isIncoming = isIncoming,
            status = if (isIncoming) "MISSED" else "UNREACHABLE",
            durationSeconds = 0,
            contactEmail = contactEmail
        )
        AppDataStore.getInstance(this).addCallHistory(callItem)

        initViews()
        applyEdgeToEdgeInsets()
        setupCallControls()
        startAmbientOrbAnimation()
        playEntranceAnimations()

        screenCaptureModule = ScreenCaptureModule(applicationContext)

        // Register screen capture broadcast listener
        val filter = IntentFilter().apply {
            addAction(ScreenCaptureService.BROADCAST_SCREEN_CAPTURE_STARTED)
            addAction(ScreenCaptureService.BROADCAST_SCREEN_CAPTURE_STOPPED)
            addAction(ScreenCaptureService.BROADCAST_SCREEN_CAPTURE_ERROR)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(captureReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(captureReceiver, filter)
        }

        // Auto request microphone and camera permissions on 1st tap
        checkAndRequestCallPermissions()

        // Setup Call Flow
        if (isIncoming) {
            setupIncomingCallMode()
        } else {
            setupOutgoingCallMode()
        }
    }

    private fun initViews() {
        callRootContainer = findViewById(R.id.callRootContainer)
        callAmbientBackdrop = findViewById(R.id.callAmbientBackdrop)
        viewAmbientOrbTop = findViewById(R.id.viewAmbientOrbTop)
        viewAmbientOrbBottom = findViewById(R.id.viewAmbientOrbBottom)
        videoContainer = findViewById(R.id.videoContainer)
        scrimTop = findViewById(R.id.scrimTop)
        scrimBottom = findViewById(R.id.scrimBottom)

        layoutTopBar = findViewById(R.id.layoutTopBar)
        btnMinimizeCall = findViewById(R.id.btnMinimizeCall)
        btnSwitchCamera = findViewById(R.id.btnSwitchCamera)
        layoutCallQualityBadge = findViewById(R.id.layoutCallQualityBadge)
        layoutVideoCompactHeader = findViewById(R.id.layoutVideoCompactHeader)
        tvCompactContactName = findViewById(R.id.tvCompactContactName)
        tvCompactTimer = findViewById(R.id.tvCompactTimer)

        callHeaderLayout = findViewById(R.id.callHeaderLayout)
        viewRippleRing1 = findViewById(R.id.viewRippleRing1)
        viewRippleRing2 = findViewById(R.id.viewRippleRing2)
        viewRippleRing3 = findViewById(R.id.viewRippleRing3)
        viewAvatarHalo = findViewById(R.id.viewAvatarHalo)
        tvCallAvatar = findViewById(R.id.tvCallAvatar)
        tvCallContactName = findViewById(R.id.tvCallContactName)
        tvCallStatus = findViewById(R.id.tvCallStatus)
        tvCallTimer = findViewById(R.id.tvCallTimer)
        layoutVoiceWave = findViewById(R.id.layoutVoiceWave)
        voiceBars = listOf(
            findViewById(R.id.voiceBar1),
            findViewById(R.id.voiceBar2),
            findViewById(R.id.voiceBar3),
            findViewById(R.id.voiceBar4),
            findViewById(R.id.voiceBar5)
        )

        layoutScreenShareBanner = findViewById(R.id.layoutScreenShareBanner)
        viewScreenShareDot = findViewById(R.id.viewScreenShareDot)
        tvScreenShareBannerText = findViewById(R.id.tvScreenShareBannerText)
        btnStopScreenShareQuick = findViewById(R.id.btnStopScreenShareQuick)

        callControlsContainer = findViewById(R.id.callControlsContainer)
        callControlsBar = findViewById(R.id.callControlsBar)
        btnToggleSpeaker = findViewById(R.id.btnToggleSpeaker)
        tvSpeakerLabel = findViewById(R.id.tvSpeakerLabel)
        btnToggleMic = findViewById(R.id.btnToggleMic)
        tvMicLabel = findViewById(R.id.tvMicLabel)
        btnToggleVideo = findViewById(R.id.btnToggleVideo)
        tvVideoLabel = findViewById(R.id.tvVideoLabel)
        btnToggleScreenShare = findViewById(R.id.btnToggleScreenShare)
        tvScreenShareLabel = findViewById(R.id.tvScreenShareLabel)
        btnEndCall = findViewById(R.id.btnEndCall)

        layoutIncomingCallActions = findViewById(R.id.layoutIncomingCallActions)
        layoutAcceptChevrons = findViewById(R.id.layoutAcceptChevrons)
        ivAcceptSwipeHint1 = findViewById(R.id.ivAcceptSwipeHint1)
        ivAcceptSwipeHint2 = findViewById(R.id.ivAcceptSwipeHint2)
        viewAcceptGlow1 = findViewById(R.id.viewAcceptGlow1)
        viewAcceptGlow2 = findViewById(R.id.viewAcceptGlow2)
        btnAcceptCall = findViewById(R.id.btnAcceptCall)
        btnDeclineCall = findViewById(R.id.btnDeclineCall)
        tvAcceptLabel = findViewById(R.id.tvAcceptLabel)
        tvIncomingHint = findViewById(R.id.tvIncomingHint)

        remoteVideoView = findViewById(R.id.remoteVideoView)
        localVideoView = findViewById(R.id.localVideoView)
        cardLocalVideo = findViewById(R.id.cardLocalVideo)

        // PiP Fallback Views
        layoutPipFallback = findViewById(R.id.layoutPipFallback)
        tvPipAvatar = findViewById(R.id.tvPipAvatar)
        tvPipContactName = findViewById(R.id.tvPipContactName)
        tvPipTimer = findViewById(R.id.tvPipTimer)

        // Essential: Set Z-Order Media Overlay for overlapping local preview
        try {
            localVideoView.setZOrderMediaOverlay(true)
            localVideoView.setEnableHardwareScaler(true)
            localVideoView.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            remoteVideoView.setEnableHardwareScaler(true)
            remoteVideoView.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_BALANCED)
        } catch (e: Exception) {
            Log.w("CallActivity", "Error setting video surface attributes: ${e.message}")
        }

        val initial = contactName.ifBlank { "U" }.take(1).uppercase()
        tvCallContactName.text = contactName
        tvCompactContactName.text = contactName
        tvCallAvatar.text = initial
        tvPipContactName.text = contactName
        tvPipAvatar.text = initial
        UiAppearanceHelper.applyAvatarStyle(tvCallAvatar, contactName)
        UiAppearanceHelper.applyAvatarStyle(tvPipAvatar, contactName)
        tvPipTimer.text = "00:00"
        tvCompactTimer.text = "00:00"

        // SurfaceViewRenderer must start GONE so it does not render a black surface overlay
        remoteVideoView.visibility = View.GONE
        if (!isVideoEnabled) {
            cardLocalVideo.visibility = View.GONE
        }

        // Sync initial toggle button visuals
        updateSpeakerButtonUI()
        updateVideoButtonUI()
        updateMicButtonUI()
        updateSwitchCameraVisibility()

        // Tap video background to smoothly toggle Messenger/Zalo HUD overlays
        videoContainer.setOnClickListener {
            if (hasRemoteVideo && isCallAccepted && !isInPipModeNow()) {
                setVideoControlsVisible(!areVideoControlsVisible)
            }
        }

        attachSpringPressFeedback(btnMinimizeCall)
        attachSpringPressFeedback(btnSwitchCamera)
        btnMinimizeCall.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            enterPipMode()
        }
        btnSwitchCamera.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            performCameraFlip()
        }
        btnStopScreenShareQuick.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stopScreenShareSession()
        }

        setupDraggableLocalVideo()
        updatePictureInPictureParams()
    }

    private fun applyEdgeToEdgeInsets() {
        val density = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(callRootContainer) { _, windowInsets ->
            val systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val topInset = maxOf(systemBars.top, cutout.top)
            val bottomInset = systemBars.bottom
            insetTopPx = topInset
            insetBottomPx = bottomInset

            val topPad = topInset + (12 * density).toInt()
            layoutTopBar.setPadding(
                (16 * density).toInt(),
                topPad,
                (16 * density).toInt(),
                (8 * density).toInt()
            )

            val dockParams = callControlsContainer.layoutParams as RelativeLayout.LayoutParams
            dockParams.bottomMargin = bottomInset + (20 * density).toInt()
            callControlsContainer.layoutParams = dockParams

            val incomingParams = layoutIncomingCallActions.layoutParams as RelativeLayout.LayoutParams
            incomingParams.bottomMargin = bottomInset + (28 * density).toInt()
            layoutIncomingCallActions.layoutParams = incomingParams

            if (lastDragX == null && lastDragY == null && !isInPipModeNow()) {
                val localParams = cardLocalVideo.layoutParams as RelativeLayout.LayoutParams
                localParams.topMargin = topPad + (64 * density).toInt()
                cardLocalVideo.layoutParams = localParams
            }
            windowInsets
        }
        ViewCompat.requestApplyInsets(callRootContainer)
    }

    // =========================================================================
    // Animations (Zalo & Messenger Signature Motion System)
    // =========================================================================

    private fun playEntranceAnimations() {
        val density = resources.displayMetrics.density
        callHeaderLayout.alpha = 0f
        callHeaderLayout.scaleX = 0.90f
        callHeaderLayout.scaleY = 0.90f
        callHeaderLayout.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(420)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()

        val bottomPanel: View = if (isIncoming) layoutIncomingCallActions else callControlsContainer
        bottomPanel.translationY = 64f * density
        bottomPanel.alpha = 0f
        bottomPanel.animate()
            .translationY(0f)
            .alpha(1f)
            .setStartDelay(90)
            .setDuration(380)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()
    }

    private fun startAmbientOrbAnimation() {
        ambientAnimator?.cancel()
        val density = resources.displayMetrics.density
        val orb1X = ObjectAnimator.ofFloat(viewAmbientOrbTop, View.TRANSLATION_X, 0f, 34f * density, -14f * density, 0f).apply {
            duration = 9000
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val orb1Y = ObjectAnimator.ofFloat(viewAmbientOrbTop, View.TRANSLATION_Y, 0f, 26f * density, -10f * density, 0f).apply {
            duration = 11000
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val orb2X = ObjectAnimator.ofFloat(viewAmbientOrbBottom, View.TRANSLATION_X, 0f, -32f * density, 16f * density, 0f).apply {
            duration = 10500
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val orb2Y = ObjectAnimator.ofFloat(viewAmbientOrbBottom, View.TRANSLATION_Y, 0f, -28f * density, 14f * density, 0f).apply {
            duration = 8800
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        ambientAnimator = AnimatorSet().apply {
            playTogether(orb1X, orb1Y, orb2X, orb2Y)
            start()
        }
    }

    private fun startRadarPulseAnimation(fastRinging: Boolean) {
        stopRadarPulseAnimation()
        if (hasRemoteVideo || isInPipModeNow()) return

        val cycleMs = if (fastRinging) 2100L else 3200L
        val maxScale = if (fastRinging) 1.82f else 1.48f
        val startAlpha = if (fastRinging) 0.72f else 0.32f
        val rings = listOf(viewRippleRing1, viewRippleRing2, viewRippleRing3)
        val anims = mutableListOf<Animator>()

        rings.forEachIndexed { index, ring ->
            ring.visibility = View.VISIBLE
            ring.scaleX = 1f
            ring.scaleY = 1f
            ring.alpha = 0f

            val delay = index * (cycleMs / rings.size)
            val scaleX = ObjectAnimator.ofFloat(ring, View.SCALE_X, 1.0f, maxScale).apply {
                duration = cycleMs
                startDelay = delay
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator(1.3f)
            }
            val scaleY = ObjectAnimator.ofFloat(ring, View.SCALE_Y, 1.0f, maxScale).apply {
                duration = cycleMs
                startDelay = delay
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator(1.3f)
            }
            val alpha = ObjectAnimator.ofFloat(ring, View.ALPHA, startAlpha, 0f).apply {
                duration = cycleMs
                startDelay = delay
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator(1.1f)
            }
            anims.add(scaleX)
            anims.add(scaleY)
            anims.add(alpha)
        }

        // Subtle halo rotation for Zalo/Messenger polish
        val haloSpin = ObjectAnimator.ofFloat(viewAvatarHalo, View.ROTATION, 0f, 360f).apply {
            duration = if (fastRinging) 6000L else 12000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        anims.add(haloSpin)

        radarAnimator = AnimatorSet().apply {
            playTogether(anims)
            start()
        }
    }

    private fun stopRadarPulseAnimation() {
        radarAnimator?.cancel()
        radarAnimator = null
        listOf(viewRippleRing1, viewRippleRing2, viewRippleRing3).forEach { ring ->
            ring.alpha = 0f
            ring.scaleX = 1f
            ring.scaleY = 1f
        }
    }

    private fun startStatusTextPulse() {
        statusPulseAnimator?.cancel()
        statusPulseAnimator = ObjectAnimator.ofFloat(tvCallStatus, View.ALPHA, 1f, 0.52f, 1f).apply {
            duration = 1500L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopStatusTextPulse() {
        statusPulseAnimator?.cancel()
        statusPulseAnimator = null
        tvCallStatus.alpha = 1f
    }

    private fun startIncomingCallAnimations() {
        stopIncomingCallAnimations()
        val density = resources.displayMetrics.density
        val anims = mutableListOf<Animator>()

        // 1. Expanding emerald glow rings behind Accept button (Zalo / Messenger style)
        listOf(viewAcceptGlow1, viewAcceptGlow2).forEachIndexed { idx, glow ->
            glow.visibility = View.VISIBLE
            glow.scaleX = 1f
            glow.scaleY = 1f
            glow.alpha = 0f
            val delay = idx * 750L
            val sx = ObjectAnimator.ofFloat(glow, View.SCALE_X, 1.0f, 1.65f).apply {
                duration = 1500L
                startDelay = delay
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator()
            }
            val sy = ObjectAnimator.ofFloat(glow, View.SCALE_Y, 1.0f, 1.65f).apply {
                duration = 1500L
                startDelay = delay
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator()
            }
            val alpha = ObjectAnimator.ofFloat(glow, View.ALPHA, 0.78f, 0f).apply {
                duration = 1500L
                startDelay = delay
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator()
            }
            anims.add(sx)
            anims.add(sy)
            anims.add(alpha)
        }

        // 2. Signature ringing bounce + handset wiggle on Accept button
        val bounceY = ObjectAnimator.ofFloat(
            btnAcceptCall, View.TRANSLATION_Y,
            0f, -9f * density, 0f, -5f * density, 0f, 0f, 0f
        ).apply {
            duration = 1500L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val wiggleRot = ObjectAnimator.ofFloat(
            btnAcceptCall, View.ROTATION,
            0f, -12f, 12f, -9f, 9f, -4f, 0f, 0f, 0f
        ).apply {
            duration = 1500L
            repeatCount = ValueAnimator.INFINITE
        }
        anims.add(bounceY)
        anims.add(wiggleRot)

        // 3. Floating upward chevron swipe hint
        val chev1Alpha = ObjectAnimator.ofFloat(ivAcceptSwipeHint1, View.ALPHA, 0.25f, 1f, 0.25f).apply {
            duration = 1200L
            repeatCount = ValueAnimator.INFINITE
        }
        val chev2Alpha = ObjectAnimator.ofFloat(ivAcceptSwipeHint2, View.ALPHA, 0.15f, 0.9f, 0.15f).apply {
            duration = 1200L
            startDelay = 220L
            repeatCount = ValueAnimator.INFINITE
        }
        val chevFloat = ObjectAnimator.ofFloat(layoutAcceptChevrons, View.TRANSLATION_Y, 2f * density, -6f * density, 2f * density).apply {
            duration = 1200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        anims.add(chev1Alpha)
        anims.add(chev2Alpha)
        anims.add(chevFloat)

        incomingAnimator = AnimatorSet().apply {
            playTogether(anims)
            start()
        }
    }

    private fun stopIncomingCallAnimations() {
        incomingAnimator?.cancel()
        incomingAnimator = null
        btnAcceptCall.translationY = 0f
        btnAcceptCall.rotation = 0f
        layoutAcceptChevrons.translationY = 0f
        viewAcceptGlow1.alpha = 0f
        viewAcceptGlow2.alpha = 0f
    }

    private fun startVoiceWaveAnimation() {
        stopVoiceWaveAnimation()
        if (hasRemoteVideo || !isCallAccepted || isInPipModeNow()) {
            layoutVoiceWave.visibility = View.GONE
            return
        }
        layoutVoiceWave.visibility = View.VISIBLE
        if (isMicMuted) {
            voiceBars.forEach { bar ->
                bar.scaleY = 0.35f
                bar.alpha = 0.4f
            }
            return
        }

        val patterns = listOf(
            floatArrayOf(0.45f, 1.1f, 0.55f, 0.9f, 0.45f),
            floatArrayOf(0.6f, 1.3f, 0.5f, 1.2f, 0.6f),
            floatArrayOf(0.5f, 1.35f, 0.7f, 1.25f, 0.5f),
            floatArrayOf(0.65f, 1.25f, 0.45f, 1.15f, 0.65f),
            floatArrayOf(0.4f, 1.05f, 0.6f, 0.85f, 0.4f)
        )
        val durations = listOf(780L, 640L, 580L, 710L, 820L)
        val anims = voiceBars.mapIndexed { idx, bar ->
            bar.alpha = 0.95f
            ObjectAnimator.ofFloat(bar, View.SCALE_Y, *patterns[idx % patterns.size]).apply {
                duration = durations[idx % durations.size]
                startDelay = (idx * 90).toLong()
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
            }
        }
        voiceWaveAnimator = AnimatorSet().apply {
            playTogether(anims)
            start()
        }
    }

    private fun stopVoiceWaveAnimation() {
        voiceWaveAnimator?.cancel()
        voiceWaveAnimator = null
    }

    private fun startScreenShareDotPulse() {
        screenShareDotAnimator?.cancel()
        screenShareDotAnimator = ObjectAnimator.ofFloat(viewScreenShareDot, View.ALPHA, 1f, 0.25f, 1f).apply {
            duration = 950L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopScreenShareDotPulse() {
        screenShareDotAnimator?.cancel()
        screenShareDotAnimator = null
        viewScreenShareDot.alpha = 1f
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSpringPressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(0.88f)
                        .scaleY(0.88f)
                        .setDuration(110)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                }
            }
            false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSwipeOrTapIncomingGesture(
        button: ImageButton,
        pauseIdleAnim: Boolean,
        onTriggered: () -> Unit
    ) {
        val density = resources.displayMetrics.density
        val swipeThresholdPx = 56f * density
        val maxPullUpPx = 88f * density
        val tapSlopPx = 14f * density
        var downRawX = 0f
        var downRawY = 0f
        var didSwipe = false

        button.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (pauseIdleAnim) {
                        incomingAnimator?.pause()
                        v.rotation = 0f
                    }
                    downRawX = event.rawX
                    downRawY = event.rawY
                    didSwipe = false
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(90).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downRawY
                    if (dy < -tapSlopPx) {
                        didSwipe = true
                        val clampedUp = dy.coerceIn(-maxPullUpPx, 0f)
                        v.translationY = clampedUp
                        val progress = (abs(clampedUp) / swipeThresholdPx).coerceIn(0f, 1f)
                        val scale = 0.96f + 0.14f * progress
                        v.scaleX = scale
                        v.scaleY = scale
                        if (pauseIdleAnim) {
                            layoutAcceptChevrons.alpha = (1f - progress).coerceIn(0f, 1f)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    val isTap = !didSwipe && abs(dx) < tapSlopPx && abs(dy) < tapSlopPx
                    val isSwipedUp = dy <= -swipeThresholdPx

                    if (isTap || isSwipedUp) {
                        val feedback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            HapticFeedbackConstants.CONFIRM
                        } else {
                            HapticFeedbackConstants.VIRTUAL_KEY
                        }
                        v.performHapticFeedback(feedback)
                        v.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start()
                        onTriggered()
                    } else {
                        v.animate()
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(260)
                            .setInterpolator(OvershootInterpolator(1.2f))
                            .withEndAction {
                                if (pauseIdleAnim && !isCallAccepted) {
                                    layoutAcceptChevrons.alpha = 1f
                                    incomingAnimator?.resume()
                                }
                            }
                            .start()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220)
                        .withEndAction {
                            if (pauseIdleAnim && !isCallAccepted) {
                                layoutAcceptChevrons.alpha = 1f
                                incomingAnimator?.resume()
                            }
                        }
                        .start()
                    true
                }
                else -> false
            }
        }
    }

    private fun scheduleVideoControlsAutoHide() {
        controlsAutoHideHandler.removeCallbacks(controlsAutoHideRunnable)
        if (hasRemoteVideo && isCallAccepted && !isInPipModeNow()) {
            controlsAutoHideHandler.postDelayed(controlsAutoHideRunnable, VIDEO_CONTROLS_AUTO_HIDE_MS)
        }
    }

    private fun setVideoControlsVisible(visible: Boolean, immediate: Boolean = false) {
        areVideoControlsVisible = visible
        controlsAutoHideHandler.removeCallbacks(controlsAutoHideRunnable)
        val density = resources.displayMetrics.density
        val duration = if (immediate) 0L else 260L

        if (visible) {
            layoutTopBar.visibility = View.VISIBLE
            callControlsContainer.visibility = View.VISIBLE
            scrimTop.visibility = View.VISIBLE
            scrimBottom.visibility = View.VISIBLE

            layoutTopBar.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(duration)
                .setInterpolator(DecelerateInterpolator())
                .start()
            scrimTop.animate().alpha(1f).setDuration(duration).start()

            callControlsContainer.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(duration)
                .setInterpolator(DecelerateInterpolator())
                .start()
            scrimBottom.animate().alpha(1f).setDuration(duration).start()

            scheduleVideoControlsAutoHide()
        } else {
            val topSlide = -(layoutTopBar.height.takeIf { it > 0 }?.toFloat() ?: (110f * density))
            val bottomSlide = (callControlsContainer.height.takeIf { it > 0 }?.toFloat() ?: (200f * density)) + 48f * density

            layoutTopBar.animate()
                .translationY(topSlide)
                .alpha(0f)
                .setDuration(duration)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()
            scrimTop.animate().alpha(0f).setDuration(duration).start()

            callControlsContainer.animate()
                .translationY(bottomSlide)
                .alpha(0f)
                .setDuration(duration)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()
            scrimBottom.animate().alpha(0f).setDuration(duration).start()
        }
    }

    private fun performCameraFlip() {
        if (!isVideoEnabled || isScreenSharing || isFlippingCamera) return
        val manager = webRtcManager ?: return
        isFlippingCamera = true

        // Rotate flip button icon 180 degrees smoothly
        btnSwitchCamera.animate()
            .rotationBy(180f)
            .setDuration(320)
            .setInterpolator(DecelerateInterpolator())
            .start()

        // 3D Y-axis card flip animation (Messenger / Zalo signature camera switch)
        val cameraDistance = 8000f * resources.displayMetrics.density
        cardLocalVideo.cameraDistance = cameraDistance
        cardLocalVideo.animate()
            .rotationY(90f)
            .setDuration(150)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    cardLocalVideo.animate().setListener(null)
                    manager.switchCamera(localVideoView) {
                        runOnUiThread {
                            cardLocalVideo.rotationY = -90f
                            cardLocalVideo.animate()
                                .rotationY(0f)
                                .setDuration(170)
                                .setInterpolator(DecelerateInterpolator())
                                .withEndAction { isFlippingCamera = false }
                                .start()
                        }
                    }
                }
            })
            .start()
        scheduleVideoControlsAutoHide()
    }

    // =========================================================================
    // Call Lifecycle Flows (Outgoing / Incoming / Connected)
    // =========================================================================

    private fun setupOutgoingCallMode() {
        if (contactEmail.isBlank()) {
            Toast.makeText(this, "Không xác định được email người nhận. Hãy mở cuộc gọi từ danh bạ bạn bè.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        tvCallStatus.text = if (isVideoEnabled) "Đang gọi video..." else "Đang gọi..."
        tvCallTimer.visibility = View.GONE
        layoutVoiceWave.visibility = View.GONE
        callControlsContainer.visibility = View.VISIBLE
        layoutIncomingCallActions.visibility = View.GONE
        startRadarPulseAnimation(fastRinging = true)
        startStatusTextPulse()
        updatePictureInPictureParams()

        // Start local camera preview immediately so caller can see themselves while waiting
        if (isVideoEnabled) {
            try {
                if (webRtcManager == null) {
                    webRtcManager = createWebRtcManager()
                }
                webRtcManager?.setSpeakerphoneOn(isSpeakerOn)
                webRtcManager?.startCamera(localVideoView, isFront = true)
                cardLocalVideo.visibility = View.VISIBLE
                cardLocalVideo.bringToFront()
                updateSwitchCameraVisibility()
            } catch (e: Exception) {
                Log.w("CallActivity", "Error starting camera preview during outgoing call: ${e.message}")
            }
        }

        // Send initiateCall to Firestore
        val myUser = sessionManager.currentUser
        if (contactEmail.isNotBlank()) {
            FirebaseSyncManager.initiateCall(
                callId = callId,
                callerEmail = myUser.email,
                callerName = myUser.displayName,
                calleeEmail = contactEmail,
                isVideo = isVideoEnabled
            ) {}
        }

        // 1. Timeout "không đổ chuông thì tắt": Chờ tối đa 15s nếu người nhận không có mạng / không đổ chuông
        connectingTimeoutHandler.removeCallbacksAndMessages(null)
        connectingTimeoutHandler.postDelayed({
            if (isCallAccepted || isRingingReceived || isFinishing || isDestroyed) return@postDelayed
            stopRadarPulseAnimation()
            stopStatusTextPulse()
            tvCallStatus.text = "Không liên lạc được (Máy không đổ chuông)"
            FirebaseSyncManager.updateCallStatus(callId, "UNREACHABLE")
            AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "UNREACHABLE")
            logCallToChat("UNREACHABLE")
            Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2000)
        }, CONNECTING_TIMEOUT_MS)

        // Listen for recipient response
        listenCallStatusUpdates()
    }

    private fun startRingingTimeout() {
        ringingTimeoutHandler.removeCallbacksAndMessages(null)
        ringingTimeoutHandler.postDelayed({
            if (isCallAccepted || isFinishing || isDestroyed) return@postDelayed
            stopRadarPulseAnimation()
            stopStatusTextPulse()
            tvCallStatus.text = "Người nhận không trả lời"
            FirebaseSyncManager.updateCallStatus(callId, "MISSED")
            AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "MISSED")
            logCallToChat("MISSED")
            Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2000)
        }, RINGING_TIMEOUT_MS)
    }

    private fun acceptIncomingCall() {
        if (isCallAccepted || isFinishing || isDestroyed) return
        ringtone?.stop()
        com.vhn.connectx.service.CallBackgroundService.stopRinging(this)
        dismissNotification()
        connectingTimeoutHandler.removeCallbacksAndMessages(null)
        ringingTimeoutHandler.removeCallbacksAndMessages(null)
        isCallAccepted = true
        FirebaseSyncManager.updateCallStatus(callId, "ACCEPTED")
        onCallConnected()
    }

    private fun declineIncomingCall() {
        ringtone?.stop()
        com.vhn.connectx.service.CallBackgroundService.stopRinging(this)
        dismissNotification()
        stopIncomingCallAnimations()
        stopRadarPulseAnimation()
        stopStatusTextPulse()
        connectingTimeoutHandler.removeCallbacksAndMessages(null)
        ringingTimeoutHandler.removeCallbacksAndMessages(null)
        FirebaseSyncManager.updateCallStatus(callId, "DECLINED")
        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "DECLINED")
        logCallToChat("DECLINED")
        finish()
    }

    private fun setupIncomingCallMode() {
        tvCallStatus.text = if (isVideoEnabled) "Cuộc gọi video đến..." else "Cuộc gọi thoại đến..."
        tvCallTimer.visibility = View.GONE
        layoutVoiceWave.visibility = View.GONE
        callControlsContainer.visibility = View.GONE
        layoutIncomingCallActions.visibility = View.VISIBLE
        btnAcceptCall.setImageResource(if (isVideoEnabled) R.drawable.ic_videocall else R.drawable.ic_calls)
        tvAcceptLabel.text = "Trả lời"
        tvIncomingHint.text = "Chạm hoặc vuốt lên để trả lời"
        startRadarPulseAnimation(fastRinging = true)
        startIncomingCallAnimations()
        startStatusTextPulse()
        updatePictureInPictureParams()

        // Báo cho phía người gọi biết máy mình đã nhận tín hiệu và đang đổ chuông
        FirebaseSyncManager.markCallRinging(callId)

        // Play standard incoming ringtone
        try {
            val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(applicationContext, ringtoneUri)
            ringtone?.play()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 2. Timeout "đổ chuông bao lâu không nghe thì tắt": 30s đổ chuông không nghe thì tự tắt
        ringingTimeoutHandler.removeCallbacksAndMessages(null)
        ringingTimeoutHandler.postDelayed({
            if (isCallAccepted || isFinishing || isDestroyed) return@postDelayed
            ringtone?.stop()
            dismissNotification()
            stopIncomingCallAnimations()
            stopRadarPulseAnimation()
            stopStatusTextPulse()
            tvCallStatus.text = "Cuộc gọi nhỡ"
            FirebaseSyncManager.updateCallStatus(callId, "MISSED")
            AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "MISSED")
            logCallToChat("MISSED")
            Handler(Looper.getMainLooper()).postDelayed({ finish() }, 1500)
        }, RINGING_TIMEOUT_MS)

        // Support both instant Tap and Zalo/Messenger-style Swipe Up
        attachSwipeOrTapIncomingGesture(btnAcceptCall, pauseIdleAnim = true) {
            acceptIncomingCall()
        }
        attachSwipeOrTapIncomingGesture(btnDeclineCall, pauseIdleAnim = false) {
            declineIncomingCall()
        }

        // Tự động nhận cuộc gọi nếu người dùng đã bấm nút "Trả lời" ngay trên thông báo banner
        if (intent.getBooleanExtra("EXTRA_AUTO_ACCEPT", false)) {
            acceptIncomingCall()
        }

        // Listen if caller hangs up before answering
        listenCallStatusUpdates()
    }

    private fun listenCallStatusUpdates() {
        callStatusListener?.remove()
        callStatusListener = FirebaseSyncManager.listenCallStatus(callId) { status, isRinging ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread

                // Nếu cuộc gọi đã kết nối thành công, tuyệt đối KHÔNG chấp nhận các trạng thái trễ gây ngắt cuộc gọi
                if (isCallAccepted && (status == "MISSED" || status == "UNREACHABLE" || status == "RINGING" || status == "DECLINED")) {
                    Log.w("CallActivity", "Ignoring late status update '$status' because call is already active")
                    return@runOnUiThread
                }

                // Khi đối phương bắt đầu đổ chuông thực tế
                if (isRinging && !isRingingReceived && !isCallAccepted && !isIncoming) {
                    isRingingReceived = true
                    connectingTimeoutHandler.removeCallbacksAndMessages(null)
                    tvCallStatus.text = "Đang đổ chuông..."
                    startRingingTimeout()
                }

                when (status) {
                    "ACCEPTED" -> {
                        connectingTimeoutHandler.removeCallbacksAndMessages(null)
                        ringingTimeoutHandler.removeCallbacksAndMessages(null)
                        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "CONNECTED")
                        if (!isCallAccepted) {
                            onCallConnected()
                        }
                    }
                    "DECLINED" -> {
                        ringtone?.stop()
                        dismissNotification()
                        stopIncomingCallAnimations()
                        stopRadarPulseAnimation()
                        stopStatusTextPulse()
                        connectingTimeoutHandler.removeCallbacksAndMessages(null)
                        ringingTimeoutHandler.removeCallbacksAndMessages(null)
                        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "DECLINED")
                        logCallToChat("DECLINED")
                        tvCallStatus.text = "Đối phương đang bận"
                        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 1500)
                    }
                    "MISSED" -> {
                        ringtone?.stop()
                        dismissNotification()
                        stopIncomingCallAnimations()
                        stopRadarPulseAnimation()
                        stopStatusTextPulse()
                        connectingTimeoutHandler.removeCallbacksAndMessages(null)
                        ringingTimeoutHandler.removeCallbacksAndMessages(null)
                        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "MISSED")
                        logCallToChat("MISSED")
                        tvCallStatus.text = "Người nhận không trả lời"
                        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 1500)
                    }
                    "UNREACHABLE" -> {
                        ringtone?.stop()
                        dismissNotification()
                        stopIncomingCallAnimations()
                        stopRadarPulseAnimation()
                        stopStatusTextPulse()
                        connectingTimeoutHandler.removeCallbacksAndMessages(null)
                        ringingTimeoutHandler.removeCallbacksAndMessages(null)
                        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "UNREACHABLE")
                        logCallToChat("UNREACHABLE")
                        tvCallStatus.text = "Không liên lạc được"
                        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 1800)
                    }
                    "CANCELLED", "ENDED" -> {
                        ringtone?.stop()
                        dismissNotification()
                        stopIncomingCallAnimations()
                        stopRadarPulseAnimation()
                        stopVoiceWaveAnimation()
                        stopStatusTextPulse()
                        connectingTimeoutHandler.removeCallbacksAndMessages(null)
                        ringingTimeoutHandler.removeCallbacksAndMessages(null)
                        val finalStatus = if (isCallAccepted) "CONNECTED" else if (status == "CANCELLED") "CANCELLED" else "ENDED"
                        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, finalStatus, callSeconds)
                        logCallToChat(finalStatus)
                        tvCallStatus.text = if (status == "CANCELLED") "Người gọi đã hủy" else "Cuộc gọi đã kết thúc"
                        timerHandler.removeCallbacks(timerRunnable)
                        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 1000)
                    }
                }
            }
        }
    }

    private fun transitionIncomingToActiveDock() {
        val density = resources.displayMetrics.density
        if (layoutIncomingCallActions.visibility == View.VISIBLE) {
            layoutIncomingCallActions.animate()
                .translationY(48f * density)
                .alpha(0f)
                .setDuration(220)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    layoutIncomingCallActions.visibility = View.GONE
                    layoutIncomingCallActions.translationY = 0f
                    layoutIncomingCallActions.alpha = 1f
                }
                .start()
        } else {
            layoutIncomingCallActions.visibility = View.GONE
        }

        if (callControlsContainer.visibility != View.VISIBLE) {
            callControlsContainer.visibility = View.VISIBLE
            callControlsContainer.alpha = 0f
            callControlsContainer.translationY = 48f * density
            callControlsContainer.animate()
                .translationY(0f)
                .alpha(1f)
                .setStartDelay(80)
                .setDuration(300)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .start()
        }
    }

    private fun onCallConnected() {
        isCallAccepted = true
        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, "CONNECTED")
        ringtone?.stop()
        dismissNotification()
        stopIncomingCallAnimations()
        connectingTimeoutHandler.removeCallbacksAndMessages(null)
        ringingTimeoutHandler.removeCallbacksAndMessages(null)

        transitionIncomingToActiveDock()
        tvCallStatus.text = if (isVideoEnabled) "Đang kết nối hình ảnh..." else "Đang kết nối âm thanh..."
        tvCallTimer.visibility = View.VISIBLE

        // Switch radar pulse to gentle breathing mode & start voice wave for voice calls
        startRadarPulseAnimation(fastRinging = false)
        startVoiceWaveAnimation()

        // Start call timer when answered (nhấc máy thì đếm giờ)
        callSeconds = 0
        tvCallTimer.text = "00:00"
        tvCompactTimer.text = "00:00"
        tvPipTimer.text = "00:00"
        timerHandler.removeCallbacks(timerRunnable)
        timerHandler.postDelayed(timerRunnable, 1000)

        updatePictureInPictureParams()

        // Initialize WebRTC Engine
        setupWebRtcMedia()
    }

    private fun createWebRtcManager(): com.vhn.connectx.net.WebRtcManager {
        return com.vhn.connectx.net.WebRtcManager(
            context = applicationContext,
            callId = callId,
            isCaller = !isIncoming
        ).apply {
            onRemoteVideoTrackReady = {
                runOnUiThread {
                    val wasAlreadyVideo = hasRemoteVideo
                    hasRemoteVideo = true
                    if (isInPipModeNow()) {
                        remoteVideoView.visibility = View.VISIBLE
                        layoutPipFallback.visibility = View.GONE
                        callHeaderLayout.visibility = View.GONE
                        remoteVideoView.requestLayout()
                    } else {
                        remoteVideoView.visibility = View.VISIBLE
                        layoutPipFallback.visibility = View.GONE
                        stopRadarPulseAnimation()
                        stopVoiceWaveAnimation()
                        stopStatusTextPulse()

                        if (!wasAlreadyVideo) {
                            // Smooth Messenger/Zalo transition from center avatar to compact top header
                            callHeaderLayout.animate()
                                .alpha(0f)
                                .scaleX(0.92f)
                                .scaleY(0.92f)
                                .setDuration(260)
                                .withEndAction {
                                    callHeaderLayout.visibility = View.GONE
                                    callHeaderLayout.alpha = 1f
                                    callHeaderLayout.scaleX = 1f
                                    callHeaderLayout.scaleY = 1f
                                }
                                .start()

                            layoutCallQualityBadge.visibility = View.GONE
                            layoutVideoCompactHeader.visibility = View.VISIBLE
                            layoutVideoCompactHeader.alpha = 0f
                            layoutVideoCompactHeader.animate().alpha(1f).setDuration(280).start()
                            scheduleVideoControlsAutoHide()
                        } else {
                            callHeaderLayout.visibility = View.GONE
                            layoutCallQualityBadge.visibility = View.GONE
                            layoutVideoCompactHeader.visibility = View.VISIBLE
                        }
                    }
                    tvCallStatus.text = "Đang truyền hình ảnh"
                    updateSwitchCameraVisibility()
                    updatePictureInPictureParams()
                }
            }
            onIceConnected = {
                runOnUiThread {
                    stopStatusTextPulse()
                    tvCallStatus.text = "Đã kết nối"
                }
            }
            onIceFailed = { reason ->
                runOnUiThread {
                    stopStatusTextPulse()
                    tvCallStatus.text = reason
                    Toast.makeText(this@CallActivity, reason, Toast.LENGTH_LONG).show()
                }
            }
            onCallDisconnected = {
                runOnUiThread {
                    tvCallStatus.text = "Tín hiệu mạng không ổn định..."
                    startStatusTextPulse()
                }
            }
        }
    }

    private fun setupWebRtcMedia() {
        try {
            if (webRtcManager == null) {
                webRtcManager = createWebRtcManager()
            }
            webRtcManager?.setSpeakerphoneOn(isSpeakerOn)

            // If Video Call is enabled, start local camera preview if not already active
            if (isVideoEnabled) {
                try {
                    webRtcManager?.startCamera(localVideoView, isFront = true)
                    cardLocalVideo.visibility = View.VISIBLE
                    cardLocalVideo.bringToFront()
                    updateSwitchCameraVisibility()
                } catch (e: Exception) {
                    Log.e("CallActivity", "Error starting camera: ${e.message}")
                }
            }

            // Start PeerConnection & Audio/Video streaming
            webRtcManager?.startPeerConnection(remoteVideoView)
        } catch (e: Exception) {
            Log.e("CallActivity", "Fatal error in setupWebRtcMedia: ${e.message}", e)
            Toast.makeText(this, "Lỗi khởi tạo truyền thông WebRTC: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // =========================================================================
    // Call Controls (Zalo & Messenger Active/Muted Visual States)
    // =========================================================================

    private fun updateSpeakerButtonUI() {
        if (isSpeakerOn) {
            btnToggleSpeaker.setBackgroundResource(R.drawable.bg_call_btn_active_white)
            btnToggleSpeaker.setImageResource(R.drawable.ic_speaker_on)
            btnToggleSpeaker.imageTintList = ColorStateList.valueOf(Color.parseColor("#0F172A"))
            tvSpeakerLabel.text = "Loa ngoài"
            tvSpeakerLabel.setTextColor(Color.WHITE)
        } else {
            btnToggleSpeaker.setBackgroundResource(R.drawable.bg_call_glass_circle)
            btnToggleSpeaker.setImageResource(R.drawable.ic_speaker_off)
            btnToggleSpeaker.imageTintList = ColorStateList.valueOf(Color.WHITE)
            tvSpeakerLabel.text = "Loa trong"
            tvSpeakerLabel.setTextColor(Color.parseColor("#CBD5E1"))
        }
    }

    private fun updateMicButtonUI() {
        if (isMicMuted) {
            btnToggleMic.setBackgroundResource(R.drawable.bg_call_btn_active_white)
            btnToggleMic.setImageResource(R.drawable.ic_mic_off)
            btnToggleMic.imageTintList = ColorStateList.valueOf(Color.parseColor("#0F172A"))
            tvMicLabel.text = "Tắt mic"
            tvMicLabel.setTextColor(Color.WHITE)
        } else {
            btnToggleMic.setBackgroundResource(R.drawable.bg_call_glass_circle)
            btnToggleMic.setImageResource(R.drawable.ic_mic)
            btnToggleMic.imageTintList = ColorStateList.valueOf(Color.WHITE)
            tvMicLabel.text = "Mic"
            tvMicLabel.setTextColor(Color.parseColor("#CBD5E1"))
        }
    }

    private fun updateVideoButtonUI() {
        if (isVideoEnabled) {
            btnToggleVideo.setBackgroundResource(R.drawable.bg_call_glass_circle)
            btnToggleVideo.setImageResource(R.drawable.ic_videocall)
            btnToggleVideo.imageTintList = ColorStateList.valueOf(Color.WHITE)
            tvVideoLabel.text = "Camera"
            tvVideoLabel.setTextColor(Color.parseColor("#CBD5E1"))
        } else {
            btnToggleVideo.setBackgroundResource(R.drawable.bg_call_btn_active_white)
            btnToggleVideo.setImageResource(R.drawable.ic_videocall_off)
            btnToggleVideo.imageTintList = ColorStateList.valueOf(Color.parseColor("#0F172A"))
            tvVideoLabel.text = "Tắt cam"
            tvVideoLabel.setTextColor(Color.WHITE)
        }
    }

    private fun updateSwitchCameraVisibility() {
        val shouldShow = isVideoEnabled && !isScreenSharing && !isInPipModeNow() && (!isIncoming || isCallAccepted)
        btnSwitchCamera.visibility = if (shouldShow) View.VISIBLE else View.GONE
    }

    private fun setupCallControls() {
        listOf(btnToggleSpeaker, btnToggleVideo, btnToggleMic, btnToggleScreenShare, btnEndCall)
            .forEach { attachSpringPressFeedback(it) }

        btnToggleSpeaker.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            isSpeakerOn = !isSpeakerOn
            webRtcManager?.setSpeakerphoneOn(isSpeakerOn)
            updateSpeakerButtonUI()
            scheduleVideoControlsAutoHide()
        }

        btnToggleMic.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            isMicMuted = !isMicMuted
            webRtcManager?.toggleMicrophone(!isMicMuted)
            updateMicButtonUI()
            if (isCallAccepted && !hasRemoteVideo) {
                startVoiceWaveAnimation()
            }
            scheduleVideoControlsAutoHide()
        }

        btnToggleVideo.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            isVideoEnabled = !isVideoEnabled
            webRtcManager?.toggleCamera(isVideoEnabled, localVideoView)
            if (isVideoEnabled && !isScreenSharing) {
                cardLocalVideo.visibility = View.VISIBLE
                cardLocalVideo.alpha = 0f
                cardLocalVideo.scaleX = 0.85f
                cardLocalVideo.scaleY = 0.85f
                cardLocalVideo.bringToFront()
                cardLocalVideo.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(240)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                cardLocalVideo.visibility = View.GONE
            }
            updateVideoButtonUI()
            updateSwitchCameraVisibility()
            updatePictureInPictureParams()
            scheduleVideoControlsAutoHide()
        }

        btnToggleScreenShare.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (!isScreenSharing) {
                tvCallStatus.text = "Yêu cầu quyền chia sẻ màn hình..."
                screenCaptureModule.startCaptureIntent(this) { success, error ->
                    if (!success) {
                        tvCallStatus.text = "Từ chối chia sẻ ($error)"
                        Toast.makeText(this, "Bạn đã từ chối chia sẻ màn hình: $error", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                stopScreenShareSession()
            }
            scheduleVideoControlsAutoHide()
        }

        btnEndCall.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            endCall()
        }
    }

    private fun stopScreenShareSession() {
        isScreenSharing = false
        pendingScreenCaptureData = null
        webRtcManager?.stopScreenShare()
        screenCaptureModule.stopCapture()
        updateScreenShareUI(false, "")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        screenCaptureModule.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ScreenCaptureModule.REQUEST_CODE_MEDIA_PROJECTION && resultCode == RESULT_OK && data != null) {
            // Lưu intent data, đợi Foreground Service kích hoạt xong (BROADCAST_SCREEN_CAPTURE_STARTED) mới start WebRTC ScreenCapturer
            pendingScreenCaptureData = data
        }
    }

    private fun updateScreenShareUI(isSharing: Boolean, bannerText: String) {
        if (isSharing) {
            layoutScreenShareBanner.visibility = View.VISIBLE
            layoutScreenShareBanner.alpha = 0f
            layoutScreenShareBanner.translationY = -20f
            layoutScreenShareBanner.animate().alpha(1f).translationY(0f).setDuration(240).start()
            startScreenShareDotPulse()

            tvScreenShareBannerText.text = bannerText.ifBlank { "Đang chia sẻ màn hình" }
            tvScreenShareLabel.text = "Dừng phát"
            tvScreenShareLabel.setTextColor(Color.parseColor("#FDA4AF"))
            btnToggleScreenShare.setBackgroundResource(R.drawable.bg_call_btn_red)
            btnToggleScreenShare.imageTintList = ColorStateList.valueOf(Color.WHITE)
            tvCallStatus.text = "Đang chia sẻ màn hình"
            cardLocalVideo.visibility = View.GONE
        } else {
            stopScreenShareDotPulse()
            layoutScreenShareBanner.visibility = View.GONE
            tvScreenShareLabel.text = "Chia sẻ"
            tvScreenShareLabel.setTextColor(Color.parseColor("#CBD5E1"))
            btnToggleScreenShare.setBackgroundResource(R.drawable.bg_call_glass_circle)
            btnToggleScreenShare.imageTintList = ColorStateList.valueOf(Color.WHITE)
            tvCallStatus.text = if (isCallAccepted) "Đã kết nối" else tvCallStatus.text
            cardLocalVideo.visibility = if (isVideoEnabled && !isInPipModeNow()) View.VISIBLE else View.GONE
        }
        updateSwitchCameraVisibility()
    }

    private fun logCallToChat(finalStatus: String) {
        if (isCallLogged || callId.isBlank() || contactEmail.isBlank()) return
        isCallLogged = true

        val myEmail = sessionManager.currentUser.email
        val myName = sessionManager.currentUser.displayName
        val myId = sessionManager.currentUser.id

        val callerEmail = if (isIncoming) contactEmail else myEmail
        val callerName = if (isIncoming) contactName else myName
        val callerId = if (isIncoming) "u_${contactEmail.hashCode()}" else myId

        val convId = AppDataStore.getInstance(this).getDirectConvId(myEmail, contactEmail)
        val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        val localMsg = Message(
            id = "call_msg_$callId",
            conversationId = convId,
            senderId = callerId,
            senderName = callerName,
            senderEmail = callerEmail.trim().lowercase(),
            text = if (isVideoEnabled) "Cuộc gọi video" else "Cuộc gọi thoại",
            timestamp = timeFormat,
            isMe = !isIncoming,
            mediaUrl = null,
            messageType = "call",
            callId = callId,
            isVideoCall = isVideoEnabled,
            callStatus = finalStatus,
            callDurationSeconds = callSeconds,
            serverTime = System.currentTimeMillis()
        )
        AppDataStore.getInstance(this).addMessage(convId, localMsg)

        FirebaseSyncManager.recordCallMessage(
            convId = convId,
            callId = callId,
            callerId = callerId,
            callerName = callerName,
            callerEmail = callerEmail,
            isVideo = isVideoEnabled,
            callStatus = finalStatus,
            durationSeconds = callSeconds
        )
    }

    private fun endCall() {
        ringtone?.stop()
        com.vhn.connectx.service.CallBackgroundService.stopRinging(this)
        dismissNotification()
        stopAllAnimations()
        connectingTimeoutHandler.removeCallbacksAndMessages(null)
        ringingTimeoutHandler.removeCallbacksAndMessages(null)
        controlsAutoHideHandler.removeCallbacksAndMessages(null)
        if (isScreenSharing) {
            webRtcManager?.stopScreenShare()
            screenCaptureModule.stopCapture()
        }
        timerHandler.removeCallbacks(timerRunnable)
        val finalStatus = if (isCallAccepted) "CONNECTED" else "CANCELLED"
        AppDataStore.getInstance(this).updateCallHistoryStatus(callId, finalStatus, callSeconds)
        logCallToChat(finalStatus)
        FirebaseSyncManager.updateCallStatus(callId, "ENDED")
        webRtcManager?.cleanup()
        webRtcManager = null
        finish()
    }

    // =========================================================================
    // Draggable Floating Self-View (Magnetic 4-Corner Snap + Double-Tap Flip)
    // =========================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDraggableLocalVideo() {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var isDragging = false
        val density = resources.displayMetrics.density

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                cardLocalVideo.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                performCameraFlip()
                return true
            }
        })

        cardLocalVideo.bringToFront()

        cardLocalVideo.setOnTouchListener { view, event ->
            if (isInPipModeNow()) {
                return@setOnTouchListener false
            }
            gestureDetector.onTouchEvent(event)
            val parentView = view.parent as? View ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.bringToFront()
                    parentView.invalidate()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = view.x
                    startY = view.y
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (Math.hypot(dx.toDouble(), dy.toDouble()) > 10 * density) {
                        isDragging = true
                        view.bringToFront()
                    }
                    if (isDragging) {
                        val bottomReserve = (callControlsContainer.height.takeIf { it > 0 }?.toFloat() ?: (210f * density)) + 28f * density
                        val minX = 12f * density
                        val maxX = (parentView.width - view.width - 12f * density).coerceAtLeast(minX)
                        val minY = insetTopPx + 76f * density
                        val maxY = (parentView.height - view.height - insetBottomPx - bottomReserve).coerceAtLeast(minY)

                        view.x = (startX + dx).coerceIn(minX, maxX)
                        view.y = (startY + dy).coerceIn(minY, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        view.bringToFront()
                        val bottomReserve = (callControlsContainer.height.takeIf { it > 0 }?.toFloat() ?: (210f * density)) + 28f * density
                        val minX = 14f * density
                        val maxX = (parentView.width - view.width - 14f * density).coerceAtLeast(minX)
                        val minY = insetTopPx + 76f * density
                        val maxY = (parentView.height - view.height - insetBottomPx - bottomReserve).coerceAtLeast(minY)

                        val targetX = if (view.x + view.width / 2f < parentView.width / 2f) minX else maxX
                        val targetY = if (view.y + view.height / 2f < parentView.height / 2f) minY else maxY

                        view.animate()
                            .x(targetX)
                            .y(targetY)
                            .setDuration(280)
                            .setInterpolator(OvershootInterpolator(0.75f))
                            .withEndAction {
                                lastDragX = view.x
                                lastDragY = view.y
                            }
                            .start()
                    } else {
                        view.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // =========================================================================
    // Picture-in-Picture (PiP) Mode
    // =========================================================================

    fun updatePictureInPictureParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val aspectRatio = Rational(9, 16)
                val builder = PictureInPictureParams.Builder()
                    .setAspectRatio(aspectRatio)

                val sourceRect = android.graphics.Rect()
                if (hasRemoteVideo && remoteVideoView.visibility == View.VISIBLE) {
                    remoteVideoView.getGlobalVisibleRect(sourceRect)
                } else if (::layoutPipFallback.isInitialized && layoutPipFallback.visibility == View.VISIBLE) {
                    layoutPipFallback.getGlobalVisibleRect(sourceRect)
                } else {
                    videoContainer.getGlobalVisibleRect(sourceRect)
                }
                if (!sourceRect.isEmpty) {
                    builder.setSourceRectHint(sourceRect)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val canEnterPip = (!isIncoming || isCallAccepted) && !isFinishing && !isDestroyed
                    builder.setAutoEnterEnabled(canEnterPip)
                }

                setPictureInPictureParams(builder.build())
            } catch (e: Exception) {
                Log.w("CallActivity", "Error updating PiP params: ${e.message}")
            }
        }
    }

    fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val aspectRatio = Rational(9, 16)
                val pipBuilder = PictureInPictureParams.Builder()
                    .setAspectRatio(aspectRatio)

                val sourceRect = android.graphics.Rect()
                if (hasRemoteVideo && remoteVideoView.visibility == View.VISIBLE) {
                    remoteVideoView.getGlobalVisibleRect(sourceRect)
                } else if (::layoutPipFallback.isInitialized && layoutPipFallback.visibility == View.VISIBLE) {
                    layoutPipFallback.getGlobalVisibleRect(sourceRect)
                } else {
                    videoContainer.getGlobalVisibleRect(sourceRect)
                }
                if (!sourceRect.isEmpty) {
                    pipBuilder.setSourceRectHint(sourceRect)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val canEnterPip = (!isIncoming || isCallAccepted) && !isFinishing && !isDestroyed
                    pipBuilder.setAutoEnterEnabled(canEnterPip)
                }

                enterPictureInPictureMode(pipBuilder.build())
            } catch (e: Exception) {
                Log.e("CallActivity", "Error entering PiP mode: ${e.message}")
                moveTaskToBack(true)
            }
        } else {
            moveTaskToBack(true)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Trên Android 12+ (API 31+), setAutoEnterEnabled(true) tự động chuyển sang PiP mượt mà khi vuốt Home.
        // Đối với Android 8.0 - 11 (API 26-30), chủ động gọi enterPipMode().
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            val canEnterPip = (!isIncoming || isCallAccepted) && !isFinishing && !isDestroyed
            if (canEnterPip) {
                enterPipMode()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val canEnterPip = (!isIncoming || isCallAccepted) && !isFinishing && !isDestroyed
        if (canEnterPip) {
            enterPipMode()
        } else {
            endCall()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val density = resources.displayMetrics.density
        if (isInPictureInPictureMode) {
            controlsAutoHideHandler.removeCallbacks(controlsAutoHideRunnable)
            stopRadarPulseAnimation()
            stopVoiceWaveAnimation()
            ambientAnimator?.pause()

            // Hide full-screen HUD overlays in PiP
            layoutTopBar.visibility = View.GONE
            scrimTop.visibility = View.GONE
            scrimBottom.visibility = View.GONE
            callControlsContainer.visibility = View.GONE
            layoutIncomingCallActions.visibility = View.GONE
            layoutScreenShareBanner.visibility = View.GONE

            if (hasRemoteVideo) {
                remoteVideoView.visibility = View.VISIBLE
                layoutPipFallback.visibility = View.GONE
                callHeaderLayout.visibility = View.GONE
                remoteVideoView.requestLayout()

                // Dual PiP camera preview (như Zalo / Messenger / FaceTime)
                if (isVideoEnabled && !isScreenSharing) {
                    val pipLocalParams = cardLocalVideo.layoutParams as RelativeLayout.LayoutParams
                    pipLocalParams.width = (36 * density).toInt()
                    pipLocalParams.height = (52 * density).toInt()
                    pipLocalParams.topMargin = (6 * density).toInt()
                    pipLocalParams.rightMargin = (6 * density).toInt()
                    pipLocalParams.setMarginEnd((6 * density).toInt())
                    cardLocalVideo.layoutParams = pipLocalParams
                    cardLocalVideo.radius = 8 * density
                    cardLocalVideo.translationX = 0f
                    cardLocalVideo.translationY = 0f
                    cardLocalVideo.visibility = View.VISIBLE
                    cardLocalVideo.bringToFront()
                } else {
                    cardLocalVideo.visibility = View.GONE
                }
            } else {
                remoteVideoView.visibility = View.GONE
                cardLocalVideo.visibility = View.GONE
                callHeaderLayout.visibility = View.GONE
                layoutPipFallback.visibility = View.VISIBLE
                UiAppearanceHelper.applyAvatarStyle(tvPipAvatar, contactName)
                tvPipContactName.text = contactName
                tvPipTimer.text = if (isCallAccepted) tvCallTimer.text else tvCallStatus.text
            }
        } else {
            // Restore full-screen Zalo/Messenger HUD when returning from PiP
            ambientAnimator?.resume()
            layoutPipFallback.visibility = View.GONE
            setVideoControlsVisible(true, immediate = true)

            val normalParams = cardLocalVideo.layoutParams as RelativeLayout.LayoutParams
            normalParams.width = (112 * density).toInt()
            normalParams.height = (154 * density).toInt()
            normalParams.topMargin = insetTopPx + (76 * density).toInt()
            normalParams.rightMargin = (16 * density).toInt()
            normalParams.setMarginEnd((16 * density).toInt())
            cardLocalVideo.layoutParams = normalParams
            cardLocalVideo.radius = 18 * density

            if (lastDragX != null && lastDragY != null) {
                cardLocalVideo.x = lastDragX!!
                cardLocalVideo.y = lastDragY!!
            } else {
                cardLocalVideo.translationX = 0f
                cardLocalVideo.translationY = 0f
            }

            if (isCallAccepted) {
                callControlsContainer.visibility = View.VISIBLE
                layoutIncomingCallActions.visibility = View.GONE
                if (isVideoEnabled && !isScreenSharing) {
                    cardLocalVideo.visibility = View.VISIBLE
                    cardLocalVideo.bringToFront()
                } else {
                    cardLocalVideo.visibility = View.GONE
                }
                if (isScreenSharing) {
                    layoutScreenShareBanner.visibility = View.VISIBLE
                    startScreenShareDotPulse()
                }
            } else if (!isIncoming) {
                callControlsContainer.visibility = View.VISIBLE
                layoutIncomingCallActions.visibility = View.GONE
                if (isVideoEnabled) {
                    cardLocalVideo.visibility = View.VISIBLE
                    cardLocalVideo.bringToFront()
                }
            } else {
                callControlsContainer.visibility = View.GONE
                layoutIncomingCallActions.visibility = View.VISIBLE
            }

            if (hasRemoteVideo) {
                remoteVideoView.visibility = View.VISIBLE
                callHeaderLayout.visibility = View.GONE
                layoutCallQualityBadge.visibility = View.GONE
                layoutVideoCompactHeader.visibility = View.VISIBLE
                remoteVideoView.requestLayout()
                scheduleVideoControlsAutoHide()
            } else {
                remoteVideoView.visibility = View.GONE
                callHeaderLayout.visibility = View.VISIBLE
                layoutCallQualityBadge.visibility = View.VISIBLE
                layoutVideoCompactHeader.visibility = View.GONE
                startRadarPulseAnimation(fastRinging = !isCallAccepted)
                if (isCallAccepted) {
                    startVoiceWaveAnimation()
                }
            }
            updateSwitchCameraVisibility()
            updatePictureInPictureParams()
        }
    }

    private fun stopAllAnimations() {
        ambientAnimator?.cancel()
        ambientAnimator = null
        stopRadarPulseAnimation()
        stopIncomingCallAnimations()
        stopVoiceWaveAnimation()
        stopScreenShareDotPulse()
        stopStatusTextPulse()
    }

    override fun finish() {
        isCallActive = false
        super.finish()
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing) {
            isCallActive = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isCallActive = false
        stopAllAnimations()
        if (!isCallLogged && callId.isNotBlank() && contactEmail.isNotBlank()) {
            val fallbackStatus = if (isCallAccepted) "CONNECTED" else "CANCELLED"
            logCallToChat(fallbackStatus)
        }
        ringtone?.stop()
        com.vhn.connectx.service.CallBackgroundService.stopRinging(this)
        dismissNotification()
        connectingTimeoutHandler.removeCallbacksAndMessages(null)
        ringingTimeoutHandler.removeCallbacksAndMessages(null)
        controlsAutoHideHandler.removeCallbacksAndMessages(null)
        callStatusListener?.remove()
        timerHandler.removeCallbacks(timerRunnable)
        try {
            unregisterReceiver(captureReceiver)
        } catch (e: Exception) {
            // Already unregistered
        }
        try {
            localVideoView.release()
            remoteVideoView.release()
        } catch (e: Exception) {
            Log.w("CallActivity", "Error releasing SurfaceViewRenderers: ${e.message}")
        }
        webRtcManager?.cleanup()
        webRtcManager = null
        screenCaptureModule.cleanup()
    }
}
