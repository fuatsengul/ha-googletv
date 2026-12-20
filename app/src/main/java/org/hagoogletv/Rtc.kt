package org.hagoogletv

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.PeerConnection.*
import java.util.concurrent.Executors

private object Engine {
    val egl by lazy { EglBase.create() }
    // PeerConnection.dispose() waits for transports and the hardware decoder to shut down.
    // Run it in order on one background thread so moving focus between cameras stays smooth.
    val disposer = Executors.newSingleThreadExecutor { Thread(it,"rtc-dispose").apply { isDaemon = true } }
    private var instance: PeerConnectionFactory? = null
    fun factory(context: Context): PeerConnectionFactory {
        instance?.let { return it }
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions
            .builder(context.applicationContext).setEnableInternalTracer(false).createInitializationOptions())
        return PeerConnectionFactory.builder()
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory().also { instance = it }
    }
}

private open class DescriptionObserver(val failure: () -> Unit) : SdpObserver {
    override fun onCreateSuccess(desc: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onSetFailure(reason: String) = failure()
    override fun onCreateFailure(reason: String) = failure()
}

// A receive-only peer. Keep each side's ICE candidates until the other side is ready.
class Rtc(private val link: Link, private val id: String, private val renderer: SurfaceViewRenderer,
          private val audio: Boolean, private val frame: () -> Unit, private val failed: () -> Unit) : Observer {
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var peer: PeerConnection? = null
    private var sub = 0
    private var session = ""
    private var ready = false
    private val local = mutableListOf<IceCandidate>()
    private val remote = mutableListOf<IceCandidate>()
    private val sink = VideoSink { video -> frame(); renderer.onFrame(video) }
    private val failure: () -> Unit = { later { failed() } }

    private fun later(block: () -> Unit) {
        handler.post { if (!closed) runCatching { block() }.onFailure { failed() } }
    }

    fun start() {
        val factory = Engine.factory(renderer.context)
        renderer.init(Engine.egl.eglBaseContext,null)
        renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        val cfg = RTCConfiguration(emptyList()).apply { sdpSemantics = SdpSemantics.UNIFIED_PLAN }
        val pc = checkNotNull(factory.createPeerConnection(cfg,this))
        peer = pc
        val recv = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,recv)
        if (audio) pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,recv)
        pc.createOffer(object : DescriptionObserver(failure) {
            override fun onCreateSuccess(desc: SessionDescription) = later {
                pc.setLocalDescription(object : DescriptionObserver(failure) {
                    override fun onSetSuccess() = later {
                        sub = link.subscribe(message("camera/webrtc/offer").put("entity_id",id)
                            .put("offer",desc.description)) { event ->
                            if (!closed) runCatching { signal(event) }.onFailure { failure() }
                        }
                    }
                },desc)
            }
        }, MediaConstraints())
    }

    private fun signal(event: JSONObject) {
        when (event.string("type")) {
            "session" -> {
                session = event.getString("session_id")
                local.forEach(::send)
                local.clear()
            }
            "answer" -> peer?.setRemoteDescription(object : DescriptionObserver(failure) {
                override fun onSetSuccess() = later {
                    ready = true
                    remote.forEach { peer?.addIceCandidate(it) }
                    remote.clear()
                }
            },SessionDescription(SessionDescription.Type.ANSWER,event.getString("answer")))
            "candidate" -> {
                val c = event.optJSONObject("candidate") ?: return
                val value = c.string("candidate")
                if (value.isBlank()) return
                val ice = IceCandidate(c.string("sdpMid").ifEmpty { null },c.optInt("sdpMLineIndex",0),value)
                if (ready) peer?.addIceCandidate(ice) else remote.add(ice)
            }
            "error" -> failure()
        }
    }

    private fun send(c: IceCandidate) = link.candidate(id,session,JSONObject()
        .put("candidate",c.sdp).put("sdpMid",c.sdpMid).put("sdpMLineIndex",c.sdpMLineIndex))

    override fun onIceCandidate(candidate: IceCandidate) = later {
        if (session.isEmpty()) local.add(candidate) else send(candidate)
    }
    override fun onTrack(t: RtpTransceiver) {
        (t.receiver.track() as? VideoTrack)?.addSink(sink)
    }
    override fun onIceConnectionChange(state: IceConnectionState) {
        if (state == IceConnectionState.FAILED) failure()
    }
    override fun onIceGatheringChange(s: IceGatheringState) {}
    override fun onSignalingChange(s: SignalingState) {}
    override fun onIceConnectionReceivingChange(b: Boolean) {}
    override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
    override fun onAddStream(s: MediaStream) {}
    override fun onRemoveStream(s: MediaStream) {}
    override fun onDataChannel(c: DataChannel) {}
    override fun onRenegotiationNeeded() {}

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        link.unsubscribe(sub)
        val pc = peer
        peer = null
        // Frames still in flight are dropped by the released renderer and the stale generation.
        renderer.release()
        if (pc != null) Engine.disposer.execute { runCatching { pc.dispose() } }
    }
}
