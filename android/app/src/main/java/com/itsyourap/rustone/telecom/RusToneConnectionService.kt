package com.itsyourap.rustone.telecom

import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.itsyourap.rustone.jio.SipCredentialsStore
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

class RusToneConnectionService : ConnectionService() {
    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest
    ): Connection {
        val address = request.address?.schemeSpecificPart.orEmpty()
        val connection = RusToneConnection(address)
        connection.setAddress(request.address ?: Uri.fromParts("tel", address, null), TelecomManager.PRESENTATION_ALLOWED)
        connection.setCallerDisplayName("Jio AirFiber", TelecomManager.PRESENTATION_ALLOWED)
        connection.setAudioModeIsVoip(true)
        connection.setConnectionCapabilities(Connection.CAPABILITY_SUPPORT_HOLD or Connection.CAPABILITY_HOLD)
        connection.setInitializing()
        val credentials = SipCredentialsStore(applicationContext).load()
        if (credentials == null) {
            connection.setDisconnected(DisconnectCause(DisconnectCause.ERROR, "Complete Jio voice setup in RusTone first."))
            return connection
        }
        Thread {
            try {
                SipCallBridge.setApplicationContext(applicationContext)
                SipCallBridge.start(credentials)
                SipCallBridge.startOutgoing(address) { state, error ->
                    Handler(Looper.getMainLooper()).post {
                        when (state) {
                            SipCallBridge.State.RINGING -> connection.setDialing()
                            SipCallBridge.State.CONNECTED -> connection.setActive()
                            SipCallBridge.State.FAILED -> connection.setDisconnected(
                                DisconnectCause(DisconnectCause.ERROR, error ?: "SIP call failed")
                            )
                            SipCallBridge.State.ENDED -> connection.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                            SipCallBridge.State.REGISTERING, SipCallBridge.State.REGISTERED -> Unit
                            SipCallBridge.State.INCOMING -> Unit
                        }
                    }
                }
            } catch (e: Exception) {
                Handler(Looper.getMainLooper()).post {
                    connection.setDisconnected(DisconnectCause(DisconnectCause.ERROR, e.message ?: "Could not start SIP service"))
                }
            }
        }.start()
        return connection
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest
    ): Connection {
        val address = request.address?.schemeSpecificPart.orEmpty()
        val connection = RusToneConnection(address)
        connection.setAddress(request.address ?: Uri.fromParts("tel", address, null), TelecomManager.PRESENTATION_ALLOWED)
        connection.setCallerDisplayName("RusTone SIP", TelecomManager.PRESENTATION_ALLOWED)
        connection.setAudioModeIsVoip(true)
        connection.setRinging()
        // Incoming SIP INVITE -> Telecom.addNewIncomingCall() must be wired by the native engine.
        return connection
    }

    private class RusToneConnection(private val destination: String) : Connection() {
        override fun onAnswer() { SipCallBridge.answer(destination) }
        override fun onReject() { SipCallBridge.reject(destination); setDisconnected(DisconnectCause(DisconnectCause.REJECTED)); destroy() }
        override fun onDisconnect() { SipCallBridge.disconnect(destination); setDisconnected(DisconnectCause(DisconnectCause.LOCAL)); destroy() }
        override fun onHold() { SipCallBridge.hold(destination, true); setOnHold() }
        override fun onUnhold() { SipCallBridge.hold(destination, false); setActive() }
    }
}
