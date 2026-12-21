package com.chip.notifier

import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule

class CallActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_CALL_TYPE = "extra_call_type"
        const val EXTRA_ROLE = "extra_role"
        const val EXTRA_PARTNER = "extra_partner"
        private const val DB_URL = "https://chip-fcd53-default-rtdb.europe-west1.firebasedatabase.app"
        private const val REQ_CALL_PERMS = 2001
    }

    private lateinit var remoteVideoView: SurfaceViewRenderer
    private lateinit var localVideoView: SurfaceViewRenderer
    private lateinit var audioAvatarLayout: LinearLayout
    private lateinit var callPartnerInitial: TextView
    private lateinit var callPartnerName: TextView
    private lateinit var callTypeLabel: TextView
    private lateinit var callStatusTextCenter: TextView
    private lateinit var videoTopBadge: LinearLayout
    private lateinit var videoBadgePartner: TextView
    private lateinit var videoBadgeStatus: TextView
    private lateinit var incomingControlsLayout: LinearLayout
    private lateinit var activeControlsLayout: LinearLayout
    private lateinit var acceptCallBtn: ImageButton
    private lateinit var rejectCallBtn: ImageButton
    private lateinit var muteBtn: ImageButton
    private lateinit var speakerBtn: ImageButton
    private lateinit var cameraToggleBtn: ImageButton
    private lateinit var switchCameraBtn: ImageButton
    private lateinit var endCallBtn: ImageButton

    private val mainHandler = Handler(Looper.getMainLooper())
    private var callId: String = ""
    private var callType: String = "audio"
    private var isVideo: Boolean = false
    private var isCaller: Boolean = false
    private var partnerName: String = "Kullanıcı"

    private var callRef: DatabaseReference? = null
    private var callStateListener: ValueEventListener? = null
    private var answerListener: ValueEventListener? = null
    private var offerListener: ValueEventListener? = null
    private var remoteCandidateListener: ChildEventListener? = null
    private var remoteCandidatesRef: DatabaseReference? = null
    private var callerWaitListener: ValueEventListener? = null

    private var eglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var peerConnection: PeerConnection? = null
    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var localVideoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    private var renderersInitialized = false
    private var isMicMuted = false
    private var isCameraOff = false
    private var isSpeakerOn = false
    private var isRinging = false
    private var isConnected = false
    private var isCleanedUp = false
    private var offerHandled = false
    private var answerHandled = false
    private var callStarted = false

    private val pendingIceCandidates = mutableListOf<IceCandidate>()

    private var audioManager: AudioManager? = null
    private var previousAudioMode = AudioManager.MODE_NORMAL
    private var proximityWakeLock: PowerManager.WakeLock? = null
	private var audioDeviceCallback: AudioDeviceCallback? = null
    private var scoStateReceiver: BroadcastReceiver? = null
    private var scoReceiverRegistered = false
    private var isBluetoothScoActive = false	

    private var callStartTimeMs = 0L
    private var callDurationRunnable: Runnable? = null
    private var offlineTimeoutRunnable: Runnable? = null
    private var callerWaitTimeoutRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        setContentView(R.layout.activity_call)

        val root = findViewById<FrameLayout>(R.id.callRootLayout)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        CallMessagingService.cancelIncomingCallNotification(this)

        bindViews()
        parseIntentParams(intent)

        if (callId.isEmpty()) {
            finish()
            return
        }

        if (isVideo) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        isSpeakerOn = isVideo
        updateUiHeader()
        updateControlIcons()

        acceptCallBtn.setOnClickListener { onAcceptClicked() }
        rejectCallBtn.setOnClickListener { endCallAndFinish(removeNode = true) }
        endCallBtn.setOnClickListener { endCallAndFinish(removeNode = true) }
        muteBtn.setOnClickListener { toggleMic() }
        speakerBtn.setOnClickListener { toggleSpeaker() }
        cameraToggleBtn.setOnClickListener { toggleCamera() }
        switchCameraBtn.setOnClickListener { switchCamera() }

        val prefs = getSharedPreferences("chip_notifier_prefs", MODE_PRIVATE)
        val savedUser = prefs.getString("username", "") ?: ""
        if (savedUser.isEmpty()) {
            Toast.makeText(this, "Önce uygulama içinden giriş yapın.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        ensureAuthAndStart(savedUser)
    }

    private fun bindViews() {
        remoteVideoView = findViewById(R.id.remoteVideoView)
        localVideoView = findViewById(R.id.localVideoView)
        audioAvatarLayout = findViewById(R.id.audioAvatarLayout)
        callPartnerInitial = findViewById(R.id.callPartnerInitial)
        callPartnerName = findViewById(R.id.callPartnerName)
        callTypeLabel = findViewById(R.id.callTypeLabel)
        callStatusTextCenter = findViewById(R.id.callStatusTextCenter)
        videoTopBadge = findViewById(R.id.videoTopBadge)
        videoBadgePartner = findViewById(R.id.videoBadgePartner)
        videoBadgeStatus = findViewById(R.id.videoBadgeStatus)
        incomingControlsLayout = findViewById(R.id.incomingControlsLayout)
        activeControlsLayout = findViewById(R.id.activeControlsLayout)
        acceptCallBtn = findViewById(R.id.acceptCallBtn)
        rejectCallBtn = findViewById(R.id.rejectCallBtn)
        muteBtn = findViewById(R.id.muteBtn)
        speakerBtn = findViewById(R.id.speakerBtn)
        cameraToggleBtn = findViewById(R.id.cameraToggleBtn)
        switchCameraBtn = findViewById(R.id.switchCameraBtn)
        endCallBtn = findViewById(R.id.endCallBtn)
    }

    private fun parseIntentParams(intent: Intent?) {
        if (intent == null) return
        val data = intent.data
        if (data != null && data.scheme == "chipcall") {
            callId = data.getQueryParameter("callId") ?: ""
            callType = data.getQueryParameter("type") ?: "audio"
            isCaller = (data.getQueryParameter("role") ?: "caller") == "caller"
            partnerName = data.getQueryParameter("partner") ?: "Kullanıcı"
        } else {
            callId = intent.getStringExtra(EXTRA_CALL_ID) ?: ""
            callType = intent.getStringExtra(EXTRA_CALL_TYPE) ?: "audio"
            isCaller = (intent.getStringExtra(EXTRA_ROLE) ?: "callee") == "caller"
            partnerName = intent.getStringExtra(EXTRA_PARTNER) ?: "Kullanıcı"
        }
        isVideo = callType == "video"
    }

    private fun updateUiHeader() {
        val displayInitial = partnerName.trim().take(1).uppercase().ifEmpty { "?" }
        callPartnerInitial.text = displayInitial
        callPartnerName.text = partnerName
        videoBadgePartner.text = partnerName
        callTypeLabel.text = if (isVideo) "Görüntülü Arama" else "Sesli Arama"

        cameraToggleBtn.visibility = if (isVideo) View.VISIBLE else View.GONE
        switchCameraBtn.visibility = if (isVideo) View.VISIBLE else View.GONE
    }

    private fun setStatus(text: String) {
        runOnUiThread {
            callStatusTextCenter.text = text
            videoBadgeStatus.text = text
        }
    }

    private fun ensureAuthAndStart(username: String) {
        val auth = FirebaseAuth.getInstance()
        val proceed = {
            callRef = FirebaseDatabase.getInstance(DB_URL).getReference("calls/$callId")
            if (isCaller) {
                incomingControlsLayout.visibility = View.GONE
                activeControlsLayout.visibility = View.VISIBLE
                setStatus("Bağlantı kuruluyor...")
                waitForCallNodeThenStartAsCaller()
            } else {
                incomingControlsLayout.visibility = View.VISIBLE
                activeControlsLayout.visibility = View.GONE
                setStatus("Gelen arama...")
                watchCallExistenceForCallee()
            }
        }

        val current = auth.currentUser
        if (current != null && current.displayName == username) {
            proceed()
            return
        }

        val updateProfileAndGo = {
            val u = auth.currentUser
            if (u == null) {
                Toast.makeText(this, "Oturum açılamadı.", Toast.LENGTH_SHORT).show()
                finish()
            } else {
                val updates = UserProfileChangeRequest.Builder().setDisplayName(username).build()
                u.updateProfile(updates).addOnSuccessListener {
                    u.getIdToken(true)
                        .addOnSuccessListener { proceed() }
                        .addOnFailureListener { finish() }
                }.addOnFailureListener { finish() }
            }
        }

        if (current != null) {
            updateProfileAndGo()
        } else {
            auth.signInAnonymously()
                .addOnSuccessListener { updateProfileAndGo() }
                .addOnFailureListener {
                    Toast.makeText(this, "Firebase oturumu başlatılamadı.", Toast.LENGTH_SHORT).show()
                    finish()
                }
        }
    }

    private fun waitForCallNodeThenStartAsCaller() {
        val ref = callRef ?: return
        var resolved = false

        val timeout = Runnable {
            if (!resolved && !isCleanedUp) {
                resolved = true
                Toast.makeText(this, "Arama başlatılamadı.", Toast.LENGTH_SHORT).show()
                endCallAndFinish(removeNode = false)
            }
        }
        callerWaitTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, 6000)

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (resolved || isCleanedUp) return
                if (!snapshot.exists()) return
                resolved = true
                callerWaitTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                callerWaitListener?.let { ref.removeEventListener(it) }
                callerWaitListener = null

                val dbType = snapshot.child("type").value?.toString()
                if (!dbType.isNullOrEmpty()) {
                    callType = dbType
                    isVideo = callType == "video"
                    isSpeakerOn = isVideo
                    updateUiHeader()
                    updateControlIcons()
                }
                val dbTarget = snapshot.child("target").value?.toString()
                if (!dbTarget.isNullOrEmpty()) {
                    partnerName = dbTarget
                    updateUiHeader()
                }

                ensurePermissionsAndStartWebRtc()
            }

            override fun onCancelled(error: DatabaseError) {}
        }
        callerWaitListener = listener
        ref.addValueEventListener(listener)
    }

    private fun watchCallExistenceForCallee() {
        val ref = callRef ?: return
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (isCleanedUp) return
                if (!snapshot.exists()) {
                    Toast.makeText(this@CallActivity, "Arama sona erdi.", Toast.LENGTH_SHORT).show()
                    endCallAndFinish(removeNode = false)
                    return
                }
                val dbType = snapshot.child("type").value?.toString()
                if (!dbType.isNullOrEmpty() && !callStarted) {
                    callType = dbType
                    isVideo = callType == "video"
                    isSpeakerOn = isVideo
                    updateUiHeader()
                    updateControlIcons()
                }
                val dbCaller = snapshot.child("caller").value?.toString()
                if (!dbCaller.isNullOrEmpty() && !callStarted) {
                    partnerName = dbCaller
                    updateUiHeader()
                }
                val status = snapshot.child("status").value?.toString()
                if (status == "offered" && !callStarted) {
                    ref.child("status").setValue("ringing")
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        }
        callStateListener = listener
        ref.addValueEventListener(listener)
    }

    private fun onAcceptClicked() {
        incomingControlsLayout.visibility = View.GONE
        activeControlsLayout.visibility = View.VISIBLE
        setStatus("Bağlanıyor...")
        ensurePermissionsAndStartWebRtc()
    }

    private fun ensurePermissionsAndStartWebRtc() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (isVideo && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }

        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), REQ_CALL_PERMS)
        } else {
            startWebRtcSession()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CALL_PERMS) {
            val allGranted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (allGranted) {
                startWebRtcSession()
            } else {
                Toast.makeText(this, "Görüşme için gerekli izinler onaylanmadı.", Toast.LENGTH_LONG).show()
                endCallAndFinish(removeNode = true)
            }
        }
    }

	private fun startWebRtcSession() {
        if (callStarted || isCleanedUp) return
        callStarted = true

        try {
            CallForegroundService.start(this, partnerName)
        } catch (_: Exception) {}

        setupAudioRouting()
        if (isVideo) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            updateProximityLock()
        }

        try {
            eglBase = EglBase.create()
            val eglContext = eglBase!!.eglBaseContext

            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(applicationContext)
                    .createInitializationOptions()
            )

            audioDeviceModule = JavaAudioDeviceModule.builder(applicationContext)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()

            val encoderFactory = DefaultVideoEncoderFactory(eglContext, true, true)
            val decoderFactory = DefaultVideoDecoderFactory(eglContext)

            peerConnectionFactory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(audioDeviceModule)
                .setVideoEncoderFactory(encoderFactory)
                .setVideoDecoderFactory(decoderFactory)
                .createPeerConnectionFactory()

            if (isVideo) {
                initVideoViews(eglContext)
            }

            createPeerConnection()
            setupLocalMedia(eglContext)

            if (isCaller) {
                startCallerSignaling()
            } else {
                startCalleeSignaling()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Görüşme başlatma hatası: ${e.message}", Toast.LENGTH_LONG).show()
            endCallAndFinish(removeNode = true)
        }
    }

    private fun initVideoViews(eglContext: EglBase.Context) {
        if (!renderersInitialized) {
            remoteVideoView.init(eglContext, null)
            remoteVideoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            remoteVideoView.setMirror(false)
            remoteVideoView.setEnableHardwareScaler(true)

            localVideoView.init(eglContext, null)
            localVideoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            localVideoView.setMirror(true)
            localVideoView.setEnableHardwareScaler(true)
            localVideoView.setZOrderMediaOverlay(true)
            renderersInitialized = true
        }
        remoteVideoView.visibility = View.VISIBLE
        localVideoView.visibility = View.VISIBLE
        videoTopBadge.visibility = View.VISIBLE
        audioAvatarLayout.visibility = View.GONE
    }

    private fun createPeerConnection() {
        val factory = peerConnectionFactory ?: return
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        peerConnection = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState?) {}

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                when (newState) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        if (!isConnected) {
                            isConnected = true
                            offlineTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                            startCallTimer()
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        setStatus("Bağlantı koptu")
                    }
                    PeerConnection.IceConnectionState.CLOSED -> {
                        if (!isCleanedUp) {
                            runOnUiThread { endCallAndFinish(removeNode = false) }
                        }
                    }
                    else -> {}
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {}

            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate == null || isCleanedUp) return
                val ref = callRef ?: return
                val childName = if (isCaller) "callerCandidates" else "calleeCandidates"
                val map = mapOf(
                    "candidate" to candidate.sdp,
                    "sdpMid" to (candidate.sdpMid ?: ""),
                    "sdpMLineIndex" to candidate.sdpMLineIndex
                )
                ref.child(childName).push().setValue(map)
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {
                if (isVideo && stream != null && stream.videoTracks.isNotEmpty()) {
                    runOnUiThread { attachRemoteVideoTrack(stream.videoTracks[0]) }
                }
            }
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(dataChannel: DataChannel?) {}
            override fun onRenegotiationNeeded() {}

            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (isVideo && track is VideoTrack) {
                    runOnUiThread { attachRemoteVideoTrack(track) }
                }
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (isVideo && track is VideoTrack) {
                    runOnUiThread { attachRemoteVideoTrack(track) }
                }
            }
        })
    }

    private fun attachRemoteVideoTrack(track: VideoTrack) {
        if (isCleanedUp || !renderersInitialized) return
        if (remoteVideoTrack === track) return
        remoteVideoTrack?.removeSink(remoteVideoView)
        remoteVideoTrack = track
        track.setEnabled(true)
        track.addSink(remoteVideoView)
    }

    private fun setupLocalMedia(eglContext: EglBase.Context) {
        val factory = peerConnectionFactory ?: return
        val pc = peerConnection ?: return

        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
        }

        localAudioSource = factory.createAudioSource(audioConstraints)
        localAudioTrack = factory.createAudioTrack("ARDAMSa0", localAudioSource)
        localAudioTrack?.setEnabled(!isMicMuted)
        localAudioTrack?.let { pc.addTrack(it, listOf("ARDAMS")) }

        if (isVideo) {
            val capturer = createVideoCapturer()
            if (capturer != null) {
                videoCapturer = capturer
                surfaceTextureHelper = SurfaceTextureHelper.create("ChipCaptureThread", eglContext)
                localVideoSource = factory.createVideoSource(capturer.isScreencast)
                capturer.initialize(surfaceTextureHelper, applicationContext, localVideoSource!!.capturerObserver)
                capturer.startCapture(640, 480, 30)

                localVideoTrack = factory.createVideoTrack("ARDAMSv0", localVideoSource)
                localVideoTrack?.setEnabled(!isCameraOff)
                localVideoTrack?.addSink(localVideoView)
                localVideoTrack?.let { pc.addTrack(it, listOf("ARDAMS")) }
            } else {
                Toast.makeText(this, "Kamera açılamadı, sesli devam ediliyor.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun createVideoCapturer(): VideoCapturer? {
        val enumerator = if (Camera2Enumerator.isSupported(this)) {
            Camera2Enumerator(this)
        } else {
            Camera1Enumerator(true)
        }

        val names = enumerator.deviceNames
        for (name in names) {
            if (enumerator.isFrontFacing(name)) {
                val capturer = enumerator.createCapturer(name, null)
                if (capturer != null) return capturer
            }
        }
        for (name in names) {
            if (!enumerator.isFrontFacing(name)) {
                val capturer = enumerator.createCapturer(name, null)
                if (capturer != null) return capturer
            }
        }
        return null
    }

    private fun startCallerSignaling() {
        val ref = callRef ?: return
        val pc = peerConnection ?: return

        val timeout = Runnable {
            if (!isRinging && !isConnected && !isCleanedUp) {
                Toast.makeText(this, "Aradığınız kişiye şu an ulaşılamıyor.", Toast.LENGTH_LONG).show()
                endCallAndFinish(removeNode = true)
            }
        }
        offlineTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, 60_000L)

        callStateListener?.let { ref.removeEventListener(it) }
        val stateListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (isCleanedUp) return
                if (!snapshot.exists()) {
                    endCallAndFinish(removeNode = false)
                    return
                }
                val status = snapshot.child("status").value?.toString()
                if (status == "ringing" && !isRinging && !isConnected) {
                    isRinging = true
                    offlineTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                    setStatus("Çalıyor...")
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        }
        callStateListener = stateListener
        ref.addValueEventListener(stateListener)

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isVideo) "true" else "false"))
        }

        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp == null || isCleanedUp) return
                pc.setLocalDescription(object : SdpObserver {
                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onSetSuccess() {
                        if (isCleanedUp) return
                        val offerMap = mapOf("type" to sdp.type.canonicalForm(), "sdp" to sdp.description)
                        ref.child("offer").setValue(offerMap)
                        setStatus(if (isRinging) "Çalıyor..." else "Aranıyor...")
                    }
                    override fun onCreateFailure(error: String?) {}
                    override fun onSetFailure(error: String?) {}
                }, sdp)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {
                runOnUiThread {
                    Toast.makeText(this@CallActivity, "Offer hatası: $error", Toast.LENGTH_SHORT).show()
                    endCallAndFinish(removeNode = true)
                }
            }
            override fun onSetFailure(error: String?) {}
        }, constraints)

        val ansListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (answerHandled || isCleanedUp || !snapshot.exists()) return
                val typeStr = snapshot.child("type").value?.toString() ?: "answer"
                val sdpStr = snapshot.child("sdp").value?.toString() ?: return
                answerHandled = true

                val remoteDesc = SessionDescription(SessionDescription.Type.fromCanonicalForm(typeStr), sdpStr)
                pc.setRemoteDescription(object : SdpObserver {
                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onSetSuccess() { flushPendingIceCandidates() }
                    override fun onCreateFailure(error: String?) {}
                    override fun onSetFailure(error: String?) {}
                }, remoteDesc)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        answerListener = ansListener
        ref.child("answer").addValueEventListener(ansListener)

        listenRemoteCandidates("calleeCandidates")
    }

    private fun startCalleeSignaling() {
        val ref = callRef ?: return
        val pc = peerConnection ?: return

        val offListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (offerHandled || isCleanedUp || !snapshot.exists()) return
                val typeStr = snapshot.child("type").value?.toString() ?: "offer"
                val sdpStr = snapshot.child("sdp").value?.toString() ?: return
                offerHandled = true

                val remoteDesc = SessionDescription(SessionDescription.Type.fromCanonicalForm(typeStr), sdpStr)
                pc.setRemoteDescription(object : SdpObserver {
                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onSetSuccess() {
                        flushPendingIceCandidates()
                        val constraints = MediaConstraints().apply {
                            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isVideo) "true" else "false"))
                        }
                        pc.createAnswer(object : SdpObserver {
                            override fun onCreateSuccess(answerSdp: SessionDescription?) {
                                if (answerSdp == null || isCleanedUp) return
                                pc.setLocalDescription(object : SdpObserver {
                                    override fun onCreateSuccess(p0: SessionDescription?) {}
                                    override fun onSetSuccess() {
                                        if (isCleanedUp) return
                                        val answerMap = mapOf(
                                            "type" to answerSdp.type.canonicalForm(),
                                            "sdp" to answerSdp.description
                                        )
                                        ref.child("answer").setValue(answerMap)
                                        ref.child("status").setValue("answered")
                                    }
                                    override fun onCreateFailure(error: String?) {}
                                    override fun onSetFailure(error: String?) {}
                                }, answerSdp)
                            }
                            override fun onSetSuccess() {}
                            override fun onCreateFailure(error: String?) {
                                runOnUiThread {
                                    Toast.makeText(this@CallActivity, "Answer hatası: $error", Toast.LENGTH_SHORT).show()
                                    endCallAndFinish(removeNode = true)
                                }
                            }
                            override fun onSetFailure(error: String?) {}
                        }, constraints)
                    }
                    override fun onCreateFailure(error: String?) {}
                    override fun onSetFailure(error: String?) {}
                }, remoteDesc)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        offerListener = offListener
        ref.child("offer").addValueEventListener(offListener)

        listenRemoteCandidates("callerCandidates")
    }

    private fun listenRemoteCandidates(childPath: String) {
        val ref = callRef?.child(childPath) ?: return
        remoteCandidatesRef = ref
        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                if (isCleanedUp) return
                val sdp = snapshot.child("candidate").value?.toString() ?: return
                val sdpMid = snapshot.child("sdpMid").value?.toString() ?: ""
                val sdpMLineIndex = (snapshot.child("sdpMLineIndex").value as? Number)?.toInt() ?: 0
                val ice = IceCandidate(sdpMid, sdpMLineIndex, sdp)
                val pc = peerConnection
                if (pc != null && pc.remoteDescription != null) {
                    pc.addIceCandidate(ice)
                } else {
                    synchronized(pendingIceCandidates) {
                        pendingIceCandidates.add(ice)
                    }
                }
            }
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {}
        }
        remoteCandidateListener = listener
        ref.addChildEventListener(listener)
    }

    private fun flushPendingIceCandidates() {
        val pc = peerConnection ?: return
        val copy: List<IceCandidate>
        synchronized(pendingIceCandidates) {
            copy = pendingIceCandidates.toList()
            pendingIceCandidates.clear()
        }
        copy.forEach { pc.addIceCandidate(it) }
    }

    private fun startCallTimer() {
        callStartTimeMs = System.currentTimeMillis()
        callDurationRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (isCleanedUp) return
                val elapsedSec = ((System.currentTimeMillis() - callStartTimeMs) / 1000L).toInt()
                val mm = elapsedSec / 60
                val ss = elapsedSec % 60
                setStatus(String.format("%02d:%02d", mm, ss))
                mainHandler.postDelayed(this, 1000L)
            }
        }
        callDurationRunnable = r
        mainHandler.post(r)
    }

    private fun toggleMic() {
        isMicMuted = !isMicMuted
        localAudioTrack?.setEnabled(!isMicMuted)
        updateControlIcons()
    }

    private fun toggleSpeaker() {
        isSpeakerOn = !isSpeakerOn
        applyAudioOutputRoute()
        updateProximityLock()
        updateControlIcons()
    }

    private fun toggleCamera() {
        if (!isVideo) return
        isCameraOff = !isCameraOff
        localVideoTrack?.setEnabled(!isCameraOff)
        updateControlIcons()
    }

    private fun switchCamera() {
        val cam = videoCapturer as? CameraVideoCapturer ?: return
        cam.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                runOnUiThread {
                    if (renderersInitialized) localVideoView.setMirror(isFrontCamera)
                }
            }
            override fun onCameraSwitchError(errorDescription: String?) {}
        })
    }

    private fun updateControlIcons() {
        muteBtn.setImageResource(if (isMicMuted) R.drawable.ic_mic_off else R.drawable.ic_mic_on)
        muteBtn.setBackgroundResource(if (isMicMuted) R.drawable.bg_circle_active else R.drawable.bg_circle_dark)
        muteBtn.setColorFilter(if (isMicMuted) 0xFF111111.toInt() else 0xFFFFFFFF.toInt())

        speakerBtn.setImageResource(if (isSpeakerOn) R.drawable.ic_speaker_on else R.drawable.ic_speaker_off)
        speakerBtn.setBackgroundResource(if (isSpeakerOn) R.drawable.bg_circle_active else R.drawable.bg_circle_dark)
        speakerBtn.setColorFilter(if (isSpeakerOn) 0xFF111111.toInt() else 0xFFFFFFFF.toInt())

        cameraToggleBtn.setImageResource(if (isCameraOff) R.drawable.ic_cam_off else R.drawable.ic_cam_on)
        cameraToggleBtn.setBackgroundResource(if (isCameraOff) R.drawable.bg_circle_active else R.drawable.bg_circle_dark)
        cameraToggleBtn.setColorFilter(if (isCameraOff) 0xFF111111.toInt() else 0xFFFFFFFF.toInt())
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun findBluetoothOrWiredDevice(am: AudioManager): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = am.availableCommunicationDevices
            if (hasBluetoothConnectPermission()) {
                devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                }?.let { return it }
            }
            return devices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
            }
        } else {
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            return outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
            }
        }
    }

    private fun hasExternalAudioDevice(): Boolean {
        val am = audioManager ?: return false
        return findBluetoothOrWiredDevice(am) != null
    }

    private fun registerAudioRouteListeners(am: AudioManager) {
        if (audioDeviceCallback == null) {
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    if (!isCleanedUp && !isSpeakerOn) {
                        applyAudioOutputRoute()
                        updateProximityLock()
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    if (!isCleanedUp && !isSpeakerOn) {
                        applyAudioOutputRoute()
                        updateProximityLock()
                    }
                }
            }
            audioDeviceCallback = callback
            am.registerAudioDeviceCallback(callback, mainHandler)
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !scoReceiverRegistered) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (isCleanedUp) return
                    val state = intent?.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_DISCONNECTED
                    )
                    if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED && !isSpeakerOn) {
                        @Suppress("DEPRECATION")
                        am.isBluetoothScoOn = true
                        isBluetoothScoActive = true
                    } else if (state == AudioManager.SCO_AUDIO_STATE_DISCONNECTED) {
                        isBluetoothScoActive = false
                    }
                }
            }
            scoStateReceiver = receiver
            registerReceiver(receiver, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED))
            scoReceiverRegistered = true
        }
    }

    private fun unregisterAudioRouteListeners(am: AudioManager) {
        audioDeviceCallback?.let {
            try { am.unregisterAudioDeviceCallback(it) } catch (_: Exception) {}
        }
        audioDeviceCallback = null

        if (scoReceiverRegistered) {
            scoStateReceiver?.let {
                try { unregisterReceiver(it) } catch (_: Exception) {}
            }
            scoStateReceiver = null
            scoReceiverRegistered = false
        }
    }

    private fun setupAudioRouting() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager = am
        previousAudioMode = am.mode
        am.mode = AudioManager.MODE_IN_COMMUNICATION

        // Kulaklık bağlıysa görüntülü aramada da başlangıçta kulaklık kullanılsın
        if (hasExternalAudioDevice()) {
            isSpeakerOn = false
            runOnUiThread { updateControlIcons() }
        }

        registerAudioRouteListeners(am)
        applyAudioOutputRoute()
    }

    @Suppress("DEPRECATION")
    private fun applyAudioOutputRoute() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (isSpeakerOn) {
                val speaker = am.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) {
                    if (!am.setCommunicationDevice(speaker)) am.clearCommunicationDevice()
                } else {
                    am.clearCommunicationDevice()
                }
            } else {
                val external = findBluetoothOrWiredDevice(am)
                if (external != null) {
                    if (!am.setCommunicationDevice(external)) am.clearCommunicationDevice()
                } else {
                    val earpiece = am.availableCommunicationDevices
                        .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    if (earpiece != null) {
                        am.setCommunicationDevice(earpiece)
                    } else {
                        am.clearCommunicationDevice()
                    }
                }
            }
        } else {
            if (isSpeakerOn) {
                stopLegacyBluetoothSco(am)
                am.isSpeakerphoneOn = true
            } else {
                val hasBtSco = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                am.isSpeakerphoneOn = false
                if (hasBtSco) {
                    if (!isBluetoothScoActive) {
                        am.startBluetoothSco()
                    }
                } else {
                    stopLegacyBluetoothSco(am)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun stopLegacyBluetoothSco(am: AudioManager) {
        try {
            if (isBluetoothScoActive || am.isBluetoothScoOn) {
                am.isBluetoothScoOn = false
                am.stopBluetoothSco()
            }
        } catch (_: Exception) {}
        isBluetoothScoActive = false
    }

    @Suppress("DEPRECATION")
    private fun restoreAudioRouting() {
        val am = audioManager ?: return
        unregisterAudioRouteListeners(am)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                stopLegacyBluetoothSco(am)
                am.isSpeakerphoneOn = false
            }
            am.mode = previousAudioMode
        } catch (_: Exception) {}
        audioManager = null
    }

    @SuppressLint("WakelockTimeout")
    private fun updateProximityLock() {
        if (isVideo || isSpeakerOn || hasExternalAudioDevice()) {
            releaseProximityLock()
            return
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
        if (proximityWakeLock == null) {
            proximityWakeLock = pm.newWakeLock(
                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                "chip:call_proximity"
            )
        }
        if (proximityWakeLock?.isHeld == false) {
            proximityWakeLock?.acquire()
        }
    }

    private fun releaseProximityLock() {
        try {
            if (proximityWakeLock?.isHeld == true) {
                proximityWakeLock?.release()
            }
        } catch (_: Exception) {}
        proximityWakeLock = null
    }

    private fun endCallAndFinish(removeNode: Boolean) {
        if (isCleanedUp) return
        cleanup(removeNode)
        finish()
    }

    private fun cleanup(removeNode: Boolean) {
        if (isCleanedUp) return
        isCleanedUp = true

        callDurationRunnable?.let { mainHandler.removeCallbacks(it) }
        offlineTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        callerWaitTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }

		CallMessagingService.cancelIncomingCallNotification(this)
        CallForegroundService.stop(this)

        val ref = callRef
        if (ref != null) {
            callerWaitListener?.let { ref.removeEventListener(it) }
            callStateListener?.let { ref.removeEventListener(it) }
            answerListener?.let { ref.child("answer").removeEventListener(it) }
            offerListener?.let { ref.child("offer").removeEventListener(it) }
        }
        remoteCandidateListener?.let { remoteCandidatesRef?.removeEventListener(it) }

        if (removeNode && ref != null) {
            ref.removeValue()
        }

        try {
            videoCapturer?.stopCapture()
        } catch (_: Exception) {}
        try {
            videoCapturer?.dispose()
        } catch (_: Exception) {}
        videoCapturer = null

        try {
            remoteVideoTrack?.removeSink(remoteVideoView)
        } catch (_: Exception) {}
        try {
            localVideoTrack?.removeSink(localVideoView)
        } catch (_: Exception) {}

        if (renderersInitialized) {
            try { remoteVideoView.release() } catch (_: Exception) {}
            try { localVideoView.release() } catch (_: Exception) {}
            renderersInitialized = false
        }

        try { peerConnection?.close() } catch (_: Exception) {}
        try { peerConnection?.dispose() } catch (_: Exception) {}
        peerConnection = null

        try { localAudioTrack?.dispose() } catch (_: Exception) {}
        localAudioTrack = null
        try { localVideoTrack?.dispose() } catch (_: Exception) {}
        localVideoTrack = null
        remoteVideoTrack = null

        try { localAudioSource?.dispose() } catch (_: Exception) {}
        localAudioSource = null
        try { localVideoSource?.dispose() } catch (_: Exception) {}
        localVideoSource = null

        try { surfaceTextureHelper?.dispose() } catch (_: Exception) {}
        surfaceTextureHelper = null

        try { peerConnectionFactory?.dispose() } catch (_: Exception) {}
        peerConnectionFactory = null

        try { audioDeviceModule?.release() } catch (_: Exception) {}
        audioDeviceModule = null

        try { eglBase?.release() } catch (_: Exception) {}
        eglBase = null

        releaseProximityLock()
        restoreAudioRouting()
    }

    override fun onDestroy() {
        cleanup(removeNode = isConnected || isCaller)
        super.onDestroy()
    }
}
