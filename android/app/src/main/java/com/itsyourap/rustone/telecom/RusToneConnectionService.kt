package com.itsyourap.rustone.telecom

import android.net.Uri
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
        connection.setCallerDisplayName("RusTone SIP", TelecomManager.PRESENTATION_ALLOWED)
        connection.setAudioModeIsVoip(true)
        connection.setConnectionCapabilities(Connection.CAPABILITY_SUPPORT_HOLD or Connection.CAPABILITY_HOLD)
        connection.setInitializing()
        SipCallBridge.startOutgoing(address) { state, error ->
            when (state) {
                SipCallBridge.State.RINGING -> connection.setDialing()
                SipCallBridge.State.CONNECTED -> connection.setActive()
                SipCallBridge.State.FAILED -> connection.setDisconnected(
                    DisconnectCause(DisconnectCause.ERROR, error ?: "SIP call failed")
                )
                SipCallBridge.State.ENDED -> connection.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                SipCallBridge.State.REGISTERING -> Unit
                SipCallBridge.State.REGISTERED -> Unit
                SipCallBridge.State.INCOMING -> Unit
            }
        }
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
