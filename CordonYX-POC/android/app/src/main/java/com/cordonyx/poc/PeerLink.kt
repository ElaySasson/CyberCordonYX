package com.cordonyx.poc

import android.os.Handler
import android.os.Looper
import java.nio.ByteBuffer
import org.json.JSONException
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/**
 * One WebRTC connection to the other phone. Used by both sides.
 * Create it, call it and close it on the main thread. All callbacks arrive on the main thread.
 */
class PeerLink(
    factory: PeerConnectionFactory,
    private val sendSignal: (JSONObject) -> Unit,
    private val onState: (PeerConnection.PeerConnectionState) -> Unit,
    private val onRemoteVideo: (VideoTrack) -> Unit = {},
    private val onControlOpen: () -> Unit = {},
    private val onControl: (JSONObject) -> Unit = {}
) {
    private val main = Handler(Looper.getMainLooper())
    private var closed = false
    private var remoteDescriptionSet = false
    private var control: DataChannel? = null
    private val earlyCandidates = mutableListOf<IceCandidate>()

    // No STUN/TURN servers: both phones are on the same Wi-Fi network.
    private val pc: PeerConnection = requireNotNull(
        factory.createPeerConnection(
            PeerConnection.RTCConfiguration(emptyList()),
            Observer()
        )
    ) { "Could not create PeerConnection" }

    /** Phone A: send the screen and make the offer. */
    fun offerVideo(track: VideoTrack) {
        pc.addTransceiver(
            track,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY)
        )
        // Reliable, ordered and encrypted channel for the touches. Must exist before the offer.
        pc.createDataChannel("control", DataChannel.Init())?.let(::useControlChannel)
        pc.createOffer(sdp("createOffer", onCreated = ::setLocalAndSend), MediaConstraints())
    }

    /** Handles "offer", "answer" and "ice" messages from the other phone. */
    fun onSignal(message: JSONObject) {
        if (closed) return
        when (message.getString("type")) {
            "offer" -> setRemote(SessionDescription.Type.OFFER, message.getString("sdp")) {
                pc.createAnswer(sdp("createAnswer", onCreated = ::setLocalAndSend), MediaConstraints())
            }
            "answer" -> setRemote(SessionDescription.Type.ANSWER, message.getString("sdp")) {}
            "ice" -> {
                val candidate = IceCandidate(
                    message.getString("sdpMid"),
                    message.getInt("sdpMLineIndex"),
                    message.getString("candidate")
                )
                // Candidates can arrive before the description is applied. Keep them for later.
                if (remoteDescriptionSet) pc.addIceCandidate(candidate)
                else earlyCandidates.add(candidate)
            }
        }
    }

    /** Returns false if the channel is not open. */
    fun sendControl(message: JSONObject): Boolean {
        val channel = control ?: return false
        if (closed || channel.state() != DataChannel.State.OPEN) return false
        val bytes = message.toString().toByteArray(Charsets.UTF_8)
        return channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    private fun useControlChannel(channel: DataChannel) {
        control = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}

            override fun onStateChange() = onMain {
                if (channel.state() == DataChannel.State.OPEN) onControlOpen()
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (buffer.data.remaining() > MAX_CONTROL_BYTES) return
                // The buffer is only valid during this call, so copy it now.
                val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                val message = try {
                    JSONObject(String(bytes, Charsets.UTF_8))
                } catch (e: JSONException) {
                    return
                }
                onMain { onControl(message) }
            }
        })
        if (channel.state() == DataChannel.State.OPEN) onMain { onControlOpen() }
    }

    fun close() {
        if (closed) return
        closed = true
        control?.unregisterObserver()
        control?.dispose()
        control = null
        pc.dispose()
    }

    private fun setLocalAndSend(description: SessionDescription) {
        pc.setLocalDescription(sdp("setLocalDescription", onSet = {
            sendSignal(
                JSONObject()
                    .put("type", description.type.canonicalForm())
                    .put("sdp", description.description)
            )
        }), description)
    }

    private fun setRemote(type: SessionDescription.Type, text: String, then: () -> Unit) {
        pc.setRemoteDescription(sdp("setRemoteDescription", onSet = {
            remoteDescriptionSet = true
            earlyCandidates.forEach { pc.addIceCandidate(it) }
            earlyCandidates.clear()
            then()
        }), SessionDescription(type, text))
    }

    private fun onMain(action: () -> Unit) {
        main.post { if (!closed) action() }
    }

    private fun sdp(
        step: String,
        onCreated: (SessionDescription) -> Unit = {},
        onSet: () -> Unit = {}
    ) = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = onMain { onCreated(description) }
        override fun onSetSuccess() = onMain(onSet)
        override fun onCreateFailure(error: String?) = ShareState.log("$step failed: $error")
        override fun onSetFailure(error: String?) = ShareState.log("$step failed: $error")
    }

    private inner class Observer : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) = onMain {
            sendSignal(
                JSONObject()
                    .put("type", "ice")
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                    .put("candidate", candidate.sdp)
            )
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track() as? VideoTrack ?: return
            onMain { onRemoteVideo(track) }
        }

        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) =
            onMain { onState(state) }

        override fun onSignalingChange(state: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
        override fun onAddStream(stream: MediaStream) {}
        override fun onRemoveStream(stream: MediaStream) {}
        override fun onDataChannel(channel: DataChannel) = onMain {
            if (control == null) useControlChannel(channel)
        }

        override fun onRenegotiationNeeded() {}
    }

    private companion object {
        const val MAX_CONTROL_BYTES = 32 * 1024
    }
}
