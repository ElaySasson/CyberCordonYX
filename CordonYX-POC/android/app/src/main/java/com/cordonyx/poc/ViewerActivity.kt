package com.cordonyx.poc

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.json.JSONObject
import org.webrtc.PeerConnection
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/** Phone B: shows the live screen of phone A and measures the pixels it received. */
class ViewerActivity : ComponentActivity(), SignalingClient.Listener {
    private lateinit var status: TextView
    private lateinit var maskReport: TextView
    private lateinit var remoteView: SurfaceViewRenderer
    private var signaling: SignalingClient? = null
    private var peer: PeerLink? = null
    private var joinedBefore = false

    private lateinit var controlStatus: TextView
    private lateinit var skipLocalCheck: CheckBox
    private lateinit var keyButtons: List<Button>
    private var controlAllowed = false

    // Size of the video, reported by the render thread.
    @Volatile private var videoWidth = 0
    @Volatile private var videoHeight = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_viewer)
        status = findViewById(R.id.viewerStatus)
        maskReport = findViewById(R.id.maskReport)
        remoteView = findViewById(R.id.remoteView)

        controlStatus = findViewById(R.id.controlStatus)
        skipLocalCheck = findViewById(R.id.skipLocalCheck)
        val back = findViewById<Button>(R.id.backButton)
        val home = findViewById<Button>(R.id.homeButton)
        back.setOnClickListener { peer?.sendControl(ControlMessages.key("back")) }
        home.setOnClickListener { peer?.sendControl(ControlMessages.key("home")) }
        keyButtons = listOf(back, home)
        remoteView.setOnTouchListener(StrokeRecorder(::onStroke) { showControl(R.string.one_finger) })

        RtcCore.factory(this) // loads the native library before the renderer needs it
        remoteView.init(RtcCore.eglBase.eglBaseContext, rendererEvents)
        remoteView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)

        status.setText(R.string.viewer_connecting)
        val server = intent.getStringExtra(EXTRA_SERVER).orEmpty()
        val code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        try {
            signaling = SignalingClient(server, code, "viewer", this).also { it.start() }
        } catch (e: IllegalArgumentException) {
            status.setText(R.string.viewer_bad_address)
        }
    }

    override fun onDestroy() {
        signaling?.stop()
        closePeer()
        remoteView.release()
        super.onDestroy()
    }

    // ---- Signaling (main thread) ----

    override fun onJoined() {
        joinedBefore = true
        if (peer == null) status.setText(R.string.viewer_waiting)
    }

    override fun onSignal(message: JSONObject) {
        if (message.getString("type") == "offer") {
            // Every offer starts a new connection.
            closePeer()
            peer = PeerLink(
                RtcCore.factory(this),
                sendSignal = { signaling?.send(it) },
                onState = ::onPeerState,
                onRemoteVideo = { track ->
                    track.addSink(remoteView)
                    track.addSink(pixelCheck)
                },
                onControl = ::onControl
            )
        }
        peer?.onSignal(message)
    }

    override fun onPeerLeft() {
        closePeer()
        status.setText(R.string.viewer_peer_left)
    }

    override fun onDisconnected(reason: String) {
        // The video goes directly between the phones, so a running stream may continue.
        if (peer == null) status.setText(R.string.viewer_no_server)
    }

    override fun onRefused(reason: String): Boolean {
        status.setText(
            if (reason == "room-full") R.string.viewer_room_full else R.string.viewer_no_session
        )
        // The code worked before, so phone A is probably still reconnecting. Keep trying.
        return joinedBefore
    }

    private fun onPeerState(state: PeerConnection.PeerConnectionState) {
        if (state == PeerConnection.PeerConnectionState.FAILED) {
            status.setText(R.string.viewer_ice_failed)
        } else {
            status.text = "WebRTC: $state"
        }
    }

    private fun closePeer() {
        peer?.close()
        peer = null
        remoteView.clearImage()
        maskReport.text = ""
        setControlAllowed(false)
    }

    // ---- Remote control ----

    /** The finger was lifted: the whole stroke is known. */
    private fun onStroke(stroke: Stroke) {
        val link = peer ?: return
        if (!controlAllowed) return showControl(R.string.control_off)
        // Only a quick answer for the helper. The real check is done on phone A.
        // The check box skips this one, to prove that phone A blocks by itself.
        val verdict = ControlPolicy.check(stroke, videoWidth, videoHeight)
        if (verdict == Verdict.INSIDE_SQUARE && !skipLocalCheck.isChecked) {
            return showControl(R.string.blocked_here)
        }
        link.sendControl(ControlMessages.gesture(stroke, videoWidth, videoHeight))
    }

    private fun onControl(message: JSONObject) {
        when (message.optString("type")) {
            "state" -> setControlAllowed(message.optBoolean("allowed"))
            "result" -> when (val result = message.optString("result")) {
                "done" -> showControl(R.string.touch_done)
                "blocked" -> showControl(R.string.blocked_by_owner)
                else -> controlStatus.text = getString(R.string.touch_failed, result)
            }
        }
    }

    private fun setControlAllowed(allowed: Boolean) {
        controlAllowed = allowed
        keyButtons.forEach { it.isEnabled = allowed }
        showControl(if (allowed) R.string.control_on else R.string.control_off)
    }

    private fun showControl(text: Int) = controlStatus.setText(text)

    private val rendererEvents = object : RendererCommon.RendererEvents {
        override fun onFirstFrameRendered() {}
        override fun onFrameResolutionChanged(width: Int, height: Int, rotation: Int) {
            videoWidth = width
            videoHeight = height
        }
    }

    /** Once per second: reads the decoded pixels exactly as they arrived from the network. */
    private val pixelCheck = object : VideoSink {
        private var lastNs = 0L

        override fun onFrame(frame: VideoFrame) {
            val now = System.nanoTime()
            if (now - lastNs < 1_000_000_000L) return
            lastNs = now
            val buffer: VideoFrame.I420Buffer = frame.buffer.toI420() ?: return
            val report = FrameMasker.inspect(
                Plane(buffer.dataY, buffer.strideY),
                Plane(buffer.dataU, buffer.strideU),
                Plane(buffer.dataV, buffer.strideV),
                buffer.width, buffer.height
            )
            val size = "${buffer.width}x${buffer.height}"
            buffer.release()
            runOnUiThread { if (peer != null) showReport(report, size) }
        }
    }

    private fun showReport(r: FrameMasker.Report, size: String) {
        val verdict = if (r.squareIsBlack) "PASS" else "FAIL"
        maskReport.text = "MASK $verdict  $size\n" +
            "inside  Y ${r.insideMin}..${r.insideMax}  colour ${r.insideColour}\n" +
            "outside Y ${r.outsideMin}..${r.outsideMax}"
        maskReport.setTextColor(if (r.squareIsBlack) Color.GREEN else Color.RED)
    }

    companion object {
        private const val EXTRA_SERVER = "server"
        private const val EXTRA_CODE = "code"

        fun intent(context: Context, server: String, code: String): Intent =
            Intent(context, ViewerActivity::class.java)
                .putExtra(EXTRA_SERVER, server)
                .putExtra(EXTRA_CODE, code)
    }
}
