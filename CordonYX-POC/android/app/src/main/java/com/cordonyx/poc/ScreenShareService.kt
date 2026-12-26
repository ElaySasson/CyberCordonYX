package com.cordonyx.poc

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.json.JSONObject
import org.webrtc.PeerConnection
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/** Phone A: captures the screen, masks it, shows the frame and sends the video to phone B. */
class ScreenShareService : Service(), SignalingClient.Listener {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var displayManager: DisplayManager
    private var sharing = false
    private var startedAt = 0L
    private var screen = Point()

    private var overlay: BorderOverlay? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var masking: MaskingCapturerObserver? = null
    private var signaling: SignalingClient? = null
    private var peer: PeerLink? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val consent = intent?.let { readConsent(it) }
        when {
            intent?.action == ACTION_STOP -> stopSharing("stopped by the owner (notification)")
            sharing -> ShareState.log("Already sharing")
            consent != null -> {
                val code = intent.getStringExtra(EXTRA_CODE).orEmpty()
                // Must come first: Android only allows the capture inside this foreground service.
                startInForeground(code)
                startSharing(consent, intent.getStringExtra(EXTRA_SERVER).orEmpty(), code)
            }
            else -> stopSelf()
        }
        // Do not restart by itself: a new session needs a new consent from the owner anyway.
        return START_NOT_STICKY
    }

    private fun startSharing(consent: Intent, server: String, code: String) {
        sharing = true
        startedAt = SystemClock.elapsedRealtime()
        displayManager = getSystemService(DisplayManager::class.java)
        displayManager.registerDisplayListener(displayListener, main)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        try {
            screen = readScreenSize()
            // 1. The frame that tells the owner what is hidden.
            overlay = BorderOverlay(this).also { it.show(screen.x, screen.y) }

            // 2. Capture -> mask -> WebRTC. The capturer only gets the masking observer.
            val factory = RtcCore.factory(this)
            val source = factory.createVideoSource(/* isScreencast = */ true)
            videoSource = source
            val helper = SurfaceTextureHelper.create("ScreenCapture", RtcCore.eglBase.eglBaseContext)
            textureHelper = helper
            val gate = MaskingCapturerObserver(
                source.capturerObserver, helper.handler, MAX_FPS, helper::forceFrame
            )
            masking = gate
            val screenCapturer = ScreenCapturerAndroid(consent, projectionCallback)
            capturer = screenCapturer
            screenCapturer.initialize(helper, applicationContext, gate)
            val size = captureSize(screen)
            screenCapturer.startCapture(size.x, size.y, MAX_FPS)
            videoTrack = factory.createVideoTrack("screen", source)

            // 3. Wait for the helper on the signaling server.
            signaling = SignalingClient(server, code, "sharer", this).also { it.start() }
        } catch (e: RuntimeException) {
            stopSharing("could not start: $e")
            return
        }
        ShareState.code = code
        ShareState.onControlChange = ::sendControlState
        ShareState.log("Sharing started, screen ${screen.x}x${screen.y}")
        main.postDelayed(heartbeat, HEARTBEAT_MS)
    }

    private fun stopSharing(reason: String) {
        if (!sharing) {
            stopSelf()
            return
        }
        sharing = false
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        ShareState.log("Sharing ended after ${seconds}s: $reason")
        main.removeCallbacksAndMessages(null)
        displayManager.unregisterDisplayListener(displayListener)
        unregisterReceiver(screenReceiver)
        signaling?.stop()
        peer?.close()
        capturer?.stopCapture()
        capturer?.dispose()
        videoTrack?.dispose()
        videoSource?.dispose()
        textureHelper?.dispose()
        overlay?.hide()
        signaling = null
        peer = null
        capturer = null
        videoTrack = null
        videoSource = null
        textureHelper = null
        masking = null
        overlay = null
        ShareState.code = null
        ShareState.onControlChange = null
        ShareState.setControlAllowed(false) // every session needs a new decision by the owner
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (sharing) stopSharing("stopped by the owner")
        super.onDestroy()
    }

    // ---- Signaling (main thread) ----

    override fun onJoined() = ShareState.log("Connected to the signaling server")

    override fun onPeerJoined() {
        ShareState.log("Helper joined, connecting")
        peer?.close()
        val track = videoTrack ?: return
        peer = PeerLink(
            RtcCore.factory(this),
            sendSignal = { signaling?.send(it) },
            onState = ::onPeerState,
            onControlOpen = ::sendControlState,
            onControl = ::onControl
        ).also { it.offerVideo(track) }
    }

    private fun onPeerState(state: PeerConnection.PeerConnectionState) {
        ShareState.log("WebRTC: $state")
    }

    // ---- Remote control ----

    private fun sendControlState() {
        peer?.sendControl(ControlMessages.state(ShareState.controlAllowed))
    }

    /**
     * THE ENFORCEMENT. Everything the helper wants to do arrives here, on the owner's phone.
     * Phone B is not trusted: even a modified app on phone B cannot get past this function.
     * The owner's own finger does not pass through here, so the owner can touch everything.
     */
    private fun onControl(message: JSONObject) {
        val answer = when {
            !ShareState.controlAllowed -> "not-allowed"
            getSystemService(KeyguardManager::class.java).isKeyguardLocked -> "locked"
            masking?.isBlackedOut != false -> "picture-not-ready"
            else -> when (message.optString("type")) {
                "gesture" -> performGesture(message)
                "key" -> performKey(message.optString("key"))
                else -> "invalid"
            }
        }
        peer?.sendControl(ControlMessages.result(answer))
    }

    private fun performGesture(message: JSONObject): String {
        val service = RemoteControlService.instance ?: return "service-off"
        val stroke = ControlMessages.readStroke(message) ?: return "invalid"
        val now = readScreenSize()
        // The helper touched an old picture, from before the screen was rotated.
        if (now != screen ||
            !ControlPolicy.sameShape(message.optInt("w"), message.optInt("h"), now.x, now.y)
        ) return "picture-not-ready"
        return when (ControlPolicy.check(stroke, now.x, now.y)) {
            Verdict.ALLOWED -> if (service.perform(stroke, now.x, now.y)) "done" else "refused-by-android"
            Verdict.INSIDE_SQUARE -> {
                ShareState.log("BLOCKED: helper tried to touch the square")
                "blocked"
            }
            Verdict.INVALID -> "invalid"
        }
    }

    private fun performKey(key: String): String {
        val service = RemoteControlService.instance ?: return "service-off"
        val action = when (key) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            else -> return "invalid"
        }
        return if (service.performGlobalAction(action)) "done" else "refused-by-android"
    }

    override fun onPeerLeft() {
        ShareState.log("Helper left")
        peer?.close()
        peer = null
    }

    override fun onSignal(message: JSONObject) {
        peer?.onSignal(message)
    }

    override fun onDisconnected(reason: String) = ShareState.log("Signaling server: $reason, retrying")

    override fun onRefused(reason: String): Boolean {
        ShareState.log("Server refused: $reason, retrying")
        return true // Usually our own old connection that has not timed out yet.
    }

    // ---- Events from Android ----

    /** Runs on the capture thread, so move everything to the main thread. */
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The owner stopped it from the system UI, the phone was locked,
            // or another app started a capture.
            main.post { if (sharing) stopSharing("Android ended the screen capture") }
        }

        override fun onCapturedContentResize(width: Int, height: Int) { // Android 14+
            main.post { if (sharing) checkWholeScreenIsCaptured(width, height) }
        }
    }

    /**
     * The square is only correct when the WHOLE screen is captured. We ask Android for that, but if
     * the content has another shape (a single app window), send only black.
     */
    private fun checkWholeScreenIsCaptured(width: Int, height: Int) {
        val now = readScreenSize()
        val wrongShape = abs(shape(width, height) - shape(now.x, now.y)) > 0.03
        if (wrongShape != masking?.blackoutAlways) {
            masking?.blackoutAlways = wrongShape
            if (wrongShape) ShareState.log("Captured area is ${width}x$height, not the screen: all black")
            else masking?.blackoutFor(ROTATION_BLACKOUT_MS)
        }
    }

    private fun shape(a: Int, b: Int) = min(a, b).toDouble() / max(a, b).coerceAtLeast(1)

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || !sharing) return
            val now = readScreenSize()
            if (now == screen) return
            screen = now
            // Rotation: black out first, then change the size, then move the frame.
            masking?.blackoutFor(ROTATION_BLACKOUT_MS)
            val size = captureSize(now)
            capturer?.changeCaptureFormat(size.x, size.y, MAX_FPS)
            overlay?.show(now.x, now.y)
            ShareState.log("Screen changed to ${now.x}x${now.y}")
        }
    }

    /** Only for the log, so the lock screen behaviour can be tested. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            ShareState.log("Event: ${intent.action?.substringAfterLast('.')}")
        }
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            val minutes = (SystemClock.elapsedRealtime() - startedAt) / 60_000
            ShareState.log("Still sharing: $minutes min, ${masking?.framesSent} frames")
            main.postDelayed(this, HEARTBEAT_MS)
        }
    }

    // ---- Helpers ----

    /** Full screen size in the current rotation, including status bar and camera cutout. */
    @Suppress("DEPRECATION")
    private fun readScreenSize(): Point {
        val size = Point()
        displayManager.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size)
        return size
    }

    /** Scales down so that the long side is at most LONG_SIDE. Even numbers for the encoder. */
    private fun captureSize(screen: Point): Point {
        val scale = min(1.0, LONG_SIDE.toDouble() / max(screen.x, screen.y))
        return Point((screen.x * scale / 2).toInt() * 2, (screen.y * scale / 2).toInt() * 2)
    }

    @Suppress("DEPRECATION")
    private fun readConsent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_CONSENT, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_CONSENT)

    private fun startInForeground(code: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_cordon)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text, code))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop_share), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val EXTRA_CONSENT = "consent"
        private const val EXTRA_SERVER = "server"
        private const val EXTRA_CODE = "code"
        private const val ACTION_STOP = "com.cordonyx.poc.STOP"
        private const val CHANNEL = "share"
        private const val NOTIFICATION_ID = 1
        private const val MAX_FPS = 15
        private const val LONG_SIDE = 1280
        private const val HEARTBEAT_MS = 60_000L
        private const val ROTATION_BLACKOUT_MS = 1000L

        fun startIntent(context: Context, consent: Intent, server: String, code: String): Intent =
            Intent(context, ScreenShareService::class.java)
                .putExtra(EXTRA_CONSENT, consent)
                .putExtra(EXTRA_SERVER, server)
                .putExtra(EXTRA_CODE, code)
    }
}
