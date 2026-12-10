package com.veehicee.remoteassist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Consent-first Android WebRTC guest. MediaProjection is obtained only from
 * the Android system consent result passed by MainActivity. Video is sent
 * peer-to-peer; Apps Script carries only short-lived SDP/ICE messages.
 */
class ScreenCaptureService : Service() {
    private var capturer: ScreenCapturerAndroid? = null
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private var sessionId = ""
    private var sessionToken = ""
    private var iceServersJson = "[]"
    private val stopping = AtomicBoolean(false)
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val queuedCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionSet = false
    private var notificationStarted = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            return START_NOT_STICKY
        }
        if (peerConnection != null || capturer != null) {
            stopCapture()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        sessionId = intent?.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        sessionToken = intent?.getStringExtra(EXTRA_SESSION_TOKEN).orEmpty()
        iceServersJson = intent?.getStringExtra(EXTRA_ICE_SERVERS) ?: "[]"
        if (data == null || resultCode != android.app.Activity.RESULT_OK || sessionId.isBlank() || sessionToken.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        createNotificationChannel()
        startForegroundCompat()
        notificationStarted = true
        try {
            startWebRtc(data)
        } catch (_: Exception) {
            stopCapture()
        }
        return START_NOT_STICKY
    }

    private fun startWebRtc(permissionData: Intent) {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions()
        )
        egl = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl!!.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl!!.eglBaseContext))
            .createPeerConnectionFactory()

        val rtcIceServers = mutableListOf<PeerConnection.IceServer>()
        val configured = JSONArray(iceServersJson)
        for (i in 0 until configured.length()) {
            val item = configured.optJSONObject(i) ?: continue
            val urls = item.opt("urls")
            val urlList = if (urls is JSONArray) (0 until urls.length()).map { urls.optString(it) } else listOf(urls?.toString() ?: "")
            val validUrls = urlList.filter { it.startsWith("stun:") || it.startsWith("turn:") || it.startsWith("turns:") }
            if (validUrls.isEmpty()) continue
            val builder = PeerConnection.IceServer.builder(validUrls)
            if (item.has("username")) builder.setUsername(item.optString("username"))
            if (item.has("credential")) builder.setPassword(item.optString("credential"))
            rtcIceServers.add(builder.createIceServer())
        }
        if (rtcIceServers.isEmpty()) rtcIceServers.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())

        val observer = object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                if (state == PeerConnection.IceConnectionState.FAILED || state == PeerConnection.IceConnectionState.DISCONNECTED) {
                    // Keep service visible; the owner can stop and retry explicitly.
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidate(candidate: IceCandidate) {
                sendSignal(JSONObject().put("type", "candidate").put("candidate", JSONObject()
                    .put("sdpMid", candidate.sdpMid).put("sdpMLineIndex", candidate.sdpMLineIndex).put("candidate", candidate.sdp)))
            }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) {}
            override fun onAddStream(stream: org.webrtc.MediaStream) {}
            override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
            override fun onDataChannel(channel: DataChannel) { attachDataChannel(channel) }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: org.webrtc.RtpReceiver, streams: Array<org.webrtc.MediaStream>) {}
            override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {}
        }
        peerConnection = factory!!.createPeerConnection(PeerConnection.RTCConfiguration(rtcIceServers), observer)
            ?: throw IllegalStateException("Unable to create WebRTC connection")

        val init = DataChannel.Init()
        dataChannel = peerConnection!!.createDataChannel("vra-control", init)
        attachDataChannel(dataChannel!!)

        videoSource = factory!!.createVideoSource(true)
        textureHelper = SurfaceTextureHelper.create("VeehiceeCapture", egl!!.eglBaseContext)
        capturer = ScreenCapturerAndroid(permissionData, object : android.media.projection.MediaProjection.Callback() {
            override fun onStop() { stopCapture() }
        })
        capturer!!.initialize(textureHelper, applicationContext, videoSource!!.capturerObserver)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        capturer!!.startCapture(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), 15)
        videoTrack = factory!!.createVideoTrack("vra-screen", videoSource)
        videoTrack!!.setEnabled(true)
        peerConnection!!.addTrack(videoTrack, listOf("vra-screen"))

        peerConnection!!.createOffer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) {
                peerConnection?.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        sendSignal(JSONObject().put("type", "offer").put("description",
                            JSONObject().put("type", description.type.canonicalForm()).put("sdp", description.description)))
                    }
                    override fun onSetFailure(error: String) { stopCapture() }
                    override fun onCreateSuccess(description: SessionDescription) {}
                    override fun onCreateFailure(error: String) { stopCapture() }
                }, description)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String) { stopCapture() }
            override fun onSetFailure(error: String) { stopCapture() }
        }, MediaConstraints())

        executor.scheduleWithFixedDelay({ pollSignals() }, 500, 1000, TimeUnit.MILLISECONDS)
    }

    private fun attachDataChannel(channel: DataChannel) {
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                if (channel.state() == DataChannel.State.OPEN) sendControlStatus(RemoteInputAccessibilityService.isEnabledForSession(this@ScreenCaptureService, sessionId))
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                // Remote input remains disabled until the owner explicitly enables
                // the accessibility helper for this session. Never execute blindly.
                if (buffer.binary) return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                val msg = try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (_: Exception) { return }
                if (msg.optString("type") == "remote-input") {
                    val enabled = RemoteInputAccessibilityService.isEnabledForSession(this@ScreenCaptureService, sessionId)
                    if (enabled) RemoteInputAccessibilityService.handleRemoteCommand(sessionId, msg)
                    sendControlStatus(enabled)
                }
            }
        })
    }

    private fun sendControlStatus(enabled: Boolean) {
        val payload = JSONObject().put("type", "input-status").put("enabled", enabled)
        try { dataChannel?.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(payload.toString().toByteArray()), false)) } catch (_: Exception) {}
    }

    private fun pollSignals() {
        if (stopping.get() || sessionId.isBlank()) return
        try {
            val response = apiPost(JSONObject().put("action", "pollSignals").put("sessionId", sessionId).put("sessionToken", sessionToken))
            val messages = response.optJSONArray("messages") ?: return
            for (i in 0 until messages.length()) {
                val payload = messages.optJSONObject(i)?.optJSONObject("payload") ?: continue
                when (payload.optString("type")) {
                    "answer" -> {
                        val desc = payload.optJSONObject("description") ?: continue
                        val type = SessionDescription.Type.fromCanonicalForm(desc.optString("type"))
                        peerConnection?.setRemoteDescription(object : SdpObserver {
                            override fun onSetSuccess() {
                                remoteDescriptionSet = true
                                synchronized(queuedCandidates) {
                                    queuedCandidates.forEach { peerConnection?.addIceCandidate(it) }
                                    queuedCandidates.clear()
                                }
                            }
                            override fun onSetFailure(error: String) {}
                            override fun onCreateSuccess(description: SessionDescription) {}
                            override fun onCreateFailure(error: String) {}
                        }, SessionDescription(type, desc.optString("sdp")))
                    }
                    "candidate" -> {
                        val candidate = payload.optJSONObject("candidate") ?: continue
                        val ice = IceCandidate(candidate.optString("sdpMid"), candidate.optInt("sdpMLineIndex"), candidate.optString("candidate"))
                        if (remoteDescriptionSet) peerConnection?.addIceCandidate(ice)
                        else synchronized(queuedCandidates) { queuedCandidates.add(ice) }
                    }
                }
            }
        } catch (error: Exception) {
            val message = error.message.orEmpty().lowercase()
            if (message.contains("expired") || message.contains("no longer active") || message.contains("invalid session credentials")) stopCapture()
        }
    }

    private fun sendSignal(payload: JSONObject) {
        executor.execute {
            try { apiPost(JSONObject().put("action", "sendSignal").put("sessionId", sessionId)
                .put("sessionToken", sessionToken).put("payload", payload)) } catch (_: Exception) {}
        }
    }

    private fun apiPost(body: JSONObject): JSONObject {
        var target = URL(API_URL)
        val payload = body.toString().toByteArray(Charsets.UTF_8)
        for (attempt in 0..3) {
            val connection = target.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "text/plain;charset=utf-8")
            try {
                connection.outputStream.use { it.write(payload) }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location") ?: throw IllegalStateException("API redirect did not include a destination.")
                    target = URL(target, location)
                    continue
                }
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val result = JSONObject(stream.bufferedReader().use { it.readText() })
                if (!result.optBoolean("ok")) throw IllegalStateException(result.optString("error", "API request failed"))
                return result
            } finally { connection.disconnect() }
        }
        throw IllegalStateException("The Apps Script API redirected too many times.")
    }

    private fun startForegroundCompat() {
        val stopIntent = PendingIntent.getService(this, 81,
            Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Veehicee screen sharing is active")
            .setContentText("Your screen is being shared. Tap Stop to end immediately.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop sharing", stopIntent).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(7, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Active screen sharing", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun stopCapture() {
        if (!stopping.compareAndSet(false, true)) return
        RemoteInputAccessibilityService.disableForSession(this)
        try { capturer?.stopCapture() } catch (_: Exception) {}
        try { capturer?.dispose() } catch (_: Exception) {}
        capturer = null
        try { videoTrack?.dispose() } catch (_: Exception) {}
        videoTrack = null
        try { videoSource?.dispose() } catch (_: Exception) {}
        videoSource = null
        try { dataChannel?.close(); dataChannel?.dispose() } catch (_: Exception) {}
        dataChannel = null
        try { peerConnection?.close(); peerConnection?.dispose() } catch (_: Exception) {}
        peerConnection = null
        try { textureHelper?.dispose() } catch (_: Exception) {}
        textureHelper = null
        try { factory?.dispose() } catch (_: Exception) {}
        factory = null
        try { egl?.release() } catch (_: Exception) {}
        egl = null
        Thread {
            try { apiPost(JSONObject().put("action", "endSession").put("sessionId", sessionId).put("sessionToken", sessionToken)) } catch (_: Exception) {}
        }.start()
        try { executor.shutdownNow() } catch (_: Exception) {}
        if (notificationStarted) stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        RemoteInputAccessibilityService.disableForSession(this)
        if (!stopping.get()) {
            try { capturer?.stopCapture(); capturer?.dispose() } catch (_: Exception) {}
            try { peerConnection?.close(); peerConnection?.dispose() } catch (_: Exception) {}
            try { dataChannel?.dispose() } catch (_: Exception) {}
            try { videoTrack?.dispose(); videoSource?.dispose() } catch (_: Exception) {}
            try { textureHelper?.dispose(); factory?.dispose(); egl?.release() } catch (_: Exception) {}
            try { executor.shutdownNow() } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.veehicee.remoteassist.START_CAPTURE"
        const val ACTION_STOP = "com.veehicee.remoteassist.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_SESSION_TOKEN = "session_token"
        const val EXTRA_ICE_SERVERS = "ice_servers"
        private const val CHANNEL_ID = "veehicee_screen_sharing"
        private const val API_URL = "https://script.google.com/macros/s/AKfycbw02dwQqGoFiIZeB_2-M9IePZvJdRDvJ9y6fVaz_znmUqvhxCLfgEboA_4xdzzJxzPSxQ/exec"
    }
}
