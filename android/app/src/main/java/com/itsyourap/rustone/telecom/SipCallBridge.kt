package com.itsyourap.rustone.telecom

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import com.itsyourap.rustone.jio.JioProvisioningClient
import org.pjsip.pjsua2.*
import java.util.concurrent.atomic.AtomicBoolean

/** PJSUA2/JFC-pjproject bridge used directly by the RusTone dialer. */
object SipCallBridge {
    enum class State { REGISTERING, REGISTERED, INCOMING, RINGING, CONNECTED, FAILED, ENDED }

    private val started = AtomicBoolean(false)
    private val endpoint = Endpoint()
    private var account: JioAccount? = null
    private var activeCall: JioCall? = null
    private var callRecorder: AudioMediaRecorder? = null
    private var recordingCallMedia: AudioMedia? = null
    private var recordingMicConnected = false
    private var microphoneMedia: AudioMedia? = null
    private var microphoneConnected = false
    private var playbackMedia: AudioMedia? = null
    private var playbackConnected = false
    private var appContext: Context? = null
    private var stateListener: ((State, String?) -> Unit)? = null
    private var backgroundStateListener: ((State, String?) -> Unit)? = null
    @Volatile private var lastState: State = State.ENDED
    private var sipDomain = ""
    private var publicIdentity = ""
    private var lineNumberE164 = ""
    private var pendingDestination: String? = null
    @Volatile private var muted = false

    fun setApplicationContext(context: Context) { appContext = context.applicationContext }
    fun setStateListener(listener: (State, String?) -> Unit) { stateListener = listener }
    fun setBackgroundStateListener(listener: (State, String?) -> Unit) { backgroundStateListener = listener }
    fun currentState(): State = lastState
    private fun emitState(state: State, detail: String?) {
        lastState = state
        stateListener?.invoke(state, detail)
        backgroundStateListener?.invoke(state, detail)
    }

    @Synchronized
    fun start(credentials: JioProvisioningClient.SipCredentials) {
        if (started.get()) return
        var endpointCreated = false
        try {
            System.loadLibrary("pjsua2")
            endpoint.libCreate()
            endpointCreated = true
            val epConfig = EpConfig()
            epConfig.uaConfig.userAgent = "RusTone-JioAirFiber/1.1 Android"
            epConfig.uaConfig.maxCalls = 1L
            endpoint.libInit(epConfig)

            val transport = TransportConfig()
            transport.port = 0L
            endpoint.transportCreate(pjsip_transport_type_e.PJSIP_TRANSPORT_TLS, transport)
            // PJSUA2 requires libStart before account creation and registration.
            endpoint.libStart()

            val cfg = AccountConfig()
            sipDomain = credentials.homeDomain
            val lineDigits = credentials.number.filter(Char::isDigit).let {
                if (it.startsWith("91") && it.length == 12) it.drop(2) else it
            }
            lineNumberE164 = "+91$lineDigits"
            publicIdentity = "sip:$lineNumberE164@${credentials.homeDomain}"
            cfg.idUri = publicIdentity
            cfg.regConfig.registrarUri = "sip:${credentials.homeDomain};transport=tls"
            cfg.regConfig.timeoutSec = 3600L
            cfg.sipConfig.proxies.add("sip:${credentials.router}:5068;transport=tls;lr")
            cfg.sipConfig.contactParams = ";+sip.instance=" + "\"" + "<${credentials.instanceUuid}>" + "\""
            cfg.sipConfig.authCreds.add(
                AuthCredInfo("Digest", credentials.realm, credentials.username, 0, credentials.password)
            )
            val accessNetwork = SipHeader()
            accessNetwork.hName = "P-Access-Network-Info"
            accessNetwork.hValue = "GPON;PSAPId=$lineNumberE164"
            cfg.regConfig.headers.add(accessNetwork)

            runCatching { endpoint.codecSetPriority("AMR-WB", 255) }
            runCatching { endpoint.codecSetPriority("AMR/8000", 254) }
            account = JioAccount().also { it.create(cfg, true) }
            started.set(true)
            emitState(State.REGISTERING, "Connecting to Jio voice service…")
        } catch (e: Exception) {
            account = null
            if (endpointCreated) runCatching { endpoint.libDestroy() }
            started.set(false)
            throw e
        }
    }

    fun startOutgoing(destination: String, onState: (State, String?) -> Unit) {
        val acc = account ?: run { onState(State.FAILED, "Jio SIP account is not initialized."); return }
        val digits = destination.filter { it.isDigit() || it == '+' }
        if (digits.isBlank()) { onState(State.FAILED, "Enter a valid destination number."); return }
        stateListener = onState
        pendingDestination = digits
        if (runCatching { acc.info.regIsActive }.getOrDefault(false)) placePendingCall(acc)
        else onState(State.REGISTERING, "Waiting for Jio SIP registration")
    }

    @Synchronized
    private fun placePendingCall(acc: Account) {
        val number = pendingDestination ?: return
        pendingDestination = null
        val dial = when {
            number.startsWith("0") -> number
            number.startsWith("+91") && number.removePrefix("+91").length == 10 -> "0" + number.removePrefix("+91")
            number.startsWith("91") && number.length == 12 -> "0" + number.removePrefix("91")
            number.length == 10 -> "0$number"
            else -> number
        }
        val target = "sip:$dial@$sipDomain?phone-context=$sipDomain&user=phone"
        try {
            val call = JioCall(acc, -1)
            activeCall = call
            val op = CallOpParam(true)
            val access = SipHeader()
            access.hName = "P-Access-Network-Info"
            access.hValue = "GPON;PSAPId=$lineNumberE164"
            op.txOption.headers.add(access)
            val identity = SipHeader()
            identity.hName = "P-Preferred-Identity"
            identity.hValue = "<$publicIdentity>"
            op.txOption.headers.add(identity)
            call.makeCall(target, op)
        } catch (e: Exception) {
            SipCallBridge.activeCall = null
            emitState(State.FAILED, e.message ?: "PJSIP could not start the call.")
        }
    }

    fun answer(callId: String) { runCatching { activeCall?.answer(CallOpParam(true)) } }
    fun reject(callId: String) { disconnect(callId) }
    fun disconnect(callId: String) {
        pendingDestination = null
        val call = activeCall
        if (call == null) emitState(State.ENDED, "Call cancelled")
        else runCatching { call.hangup(CallOpParam(true)) }
    }
    fun hold(callId: String, hold: Boolean) {
        runCatching { if (hold) activeCall?.setHold(CallOpParam(true)) else activeCall?.reinvite(CallOpParam(true)) }
    }

    /** Mute only the microphone uplink; keep the receive path untouched. */
    @Synchronized
    fun setMuted(value: Boolean) {
        muted = value
        val audio = microphoneMedia ?: return
        runCatching {
            val capture = endpoint.audDevManager().captureDevMedia
            if (value && microphoneConnected) {
                capture.stopTransmit(audio)
                microphoneConnected = false
            } else if (!value && !microphoneConnected) {
                capture.startTransmit(audio)
                microphoneConnected = true
            }
        }.onFailure { emitState(State.CONNECTED, "Microphone routing error: ${it.message ?: "audio unavailable"}") }
    }

    @Synchronized
    private fun connectCallAudio(audio: AudioMedia) {
        appContext?.let { CallAudioRouter.beginCall(it) }
        val capture = endpoint.audDevManager().captureDevMedia
        val playback = endpoint.audDevManager().playbackDevMedia
        if (microphoneMedia !== audio) {
            microphoneMedia?.let { old -> if (microphoneConnected) runCatching { capture.stopTransmit(old) } }
            microphoneMedia = audio
            microphoneConnected = false
        }
        if (!muted && !microphoneConnected) {
            capture.startTransmit(audio)
            microphoneConnected = true
        }
        if (playbackMedia !== audio) {
            playbackMedia?.let { old -> if (playbackConnected) runCatching { old.stopTransmit(playback) } }
            playbackMedia = audio
            playbackConnected = false
        }
        if (!playbackConnected) {
            audio.startTransmit(playback)
            playbackConnected = true
        }
        connectRecordingSources(activeCall ?: return)
    }

    @Synchronized
    private fun disconnectCallAudio() {
        val capture = runCatching { endpoint.audDevManager().captureDevMedia }.getOrNull()
        val playback = runCatching { endpoint.audDevManager().playbackDevMedia }.getOrNull()
        microphoneMedia?.let { media -> if (microphoneConnected && capture != null) runCatching { capture.stopTransmit(media) } }
        playbackMedia?.let { media -> if (playbackConnected && playback != null) runCatching { media.stopTransmit(playback) } }
        microphoneMedia = null
        microphoneConnected = false
        playbackMedia = null
        playbackConnected = false
    }

    /** Ask Android Telecom (including Samsung Phone) to present its native incoming-call UI. */
    private fun notifyTelecomIncoming(remoteUri: String?) {
        val context = appContext ?: return
        val extras = Bundle().apply {
            putParcelable(
                TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                remoteUri?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: Uri.fromParts("tel", "Unknown", null)
            )
        }
        runCatching {
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            telecom.addNewIncomingCall(RusTonePhoneAccount.handle(context), extras)
        }.onFailure {
            emitState(State.INCOMING, "Incoming SIP call. Open RusTone to answer.")
        }
    }

    /** Records both the remote call stream and the local microphone into a WAV file. */
    @Synchronized
    fun startRecording(filePath: String) {
        check(activeCall != null) { "There is no active call to record." }
        check(callRecorder == null) { "Call recording is already active." }
        val recorder = AudioMediaRecorder()
        recorder.createRecorder(filePath)
        callRecorder = recorder
        connectRecordingSources(activeCall!!)
    }

    @Synchronized
    fun stopRecording() {
        val recorder = callRecorder ?: return
        runCatching {
            recordingCallMedia?.stopTransmit(recorder)
        }
        runCatching {
            if (recordingMicConnected) endpoint.audDevManager().captureDevMedia.stopTransmit(recorder)
        }
        recordingCallMedia = null
        recordingMicConnected = false
        callRecorder = null
        runCatching { recorder.delete() }
    }

    @Synchronized
    private fun connectRecordingSources(call: JioCall) {
        val recorder = callRecorder ?: return
        runCatching {
            if (!recordingMicConnected) {
                endpoint.audDevManager().captureDevMedia.startTransmit(recorder)
                recordingMicConnected = true
            }
            val info = call.info
            for (i in info.media.indices) {
                val media = info.media[i]
                if (media.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                    media.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                    val audio = call.getAudioMedia(i)
                    if (recordingCallMedia == null) {
                        audio.startTransmit(recorder)
                        recordingCallMedia = audio
                    }
                    break
                }
            }
        }.onFailure {
            emitState(State.CONNECTED, "Recording error: ${it.message ?: "could not attach audio"}")
            stopRecording()
        }
    }

    /** Send keypad tones during an established call. */
    fun sendDtmf(digit: String) {
        if (digit.length != 1 || digit[0] !in "0123456789*#") return
        runCatching { activeCall?.dialDtmf(digit) }
    }

    @Synchronized
    fun stop() {
        if (!started.get()) return
        stopRecording()
        runCatching { endpoint.hangupAllCalls() }
        disconnectCallAudio()
        appContext?.let { runCatching { CallAudioRouter.reset(it) } }
        runCatching { endpoint.libDestroy() }
        activeCall = null
        account = null
        sipDomain = ""
        publicIdentity = ""
        lineNumberE164 = ""
        pendingDestination = null
        muted = false
        started.set(false)
    }

    private class JioAccount : Account() {
        override fun onRegState(prm: OnRegStateParam?) {
            val current = runCatching { info }.getOrNull() ?: return
            if (current.regIsActive) {
                SipCallBridge.emitState(State.REGISTERED, current.regStatusText)
                SipCallBridge.placePendingCall(this)
            } else if ((prm?.code ?: 0) >= 300) {
                SipCallBridge.emitState(State.FAILED, "SIP registration ${current.regStatus}: ${current.regStatusText}")
            }
        }

        override fun onIncomingCall(prm: OnIncomingCallParam) {
            val incoming = JioCall(this, prm.callId)
            SipCallBridge.activeCall = incoming
            SipCallBridge.notifyTelecomIncoming(runCatching { incoming.info.remoteUri }.getOrNull())
            SipCallBridge.emitState(State.INCOMING, null)
        }
    }

    private class JioCall(account: Account, callId: Int) : Call(account, callId) {
        override fun onCallState(prm: OnCallStateParam?) {
            val callInfo = runCatching { info }.getOrNull() ?: return
            when (callInfo.state) {
                pjsip_inv_state.PJSIP_INV_STATE_CONFIRMED -> SipCallBridge.emitState(State.CONNECTED, null)
                pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED -> {
                    SipCallBridge.stopRecording()
                    SipCallBridge.disconnectCallAudio()
                    SipCallBridge.appContext?.let { CallAudioRouter.reset(it) }
                    val reason = callInfo.lastReason?.takeIf { it.isNotBlank() }
                    val detail = if (callInfo.lastStatusCode > 0) "Call ended (SIP ${callInfo.lastStatusCode}${reason?.let { ": $it" } ?: ""})" else "Call ended"
                    SipCallBridge.emitState(State.ENDED, detail)
                    SipCallBridge.activeCall = null
                }
                pjsip_inv_state.PJSIP_INV_STATE_EARLY -> SipCallBridge.emitState(State.RINGING, null)
                else -> Unit
            }
        }

        override fun onCallMediaState(prm: OnCallMediaStateParam?) {
            val callInfo = runCatching { info }.getOrNull() ?: return
            for (i in callInfo.media.indices) {
                val media = callInfo.media[i]
                if (media.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                    media.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) {
                    runCatching { SipCallBridge.connectCallAudio(getAudioMedia(i)) }
                        .onFailure {
                            SipCallBridge.emitState(State.CONNECTED, "Audio setup failed: ${it.message ?: "check microphone permission"}")
                        }
                }
            }
        }
    }
}
