package com.itsyourap.rustone.telecom

import android.content.ComponentName
import android.content.Context
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/** Registers RusTone as a managed call provider so the device dialer can own the call UI. */
object RusTonePhoneAccount {
    const val ACCOUNT_ID = "rustone-sip"

    fun handle(context: Context) = PhoneAccountHandle(
        ComponentName(context, RusToneConnectionService::class.java), ACCOUNT_ID
    )

    fun register(context: Context) {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val account = PhoneAccount.builder(handle(context), "RusTone (SIP)")
            .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
            .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
            .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
            .setShortDescription("SIP calls through RusTone")
            .build()
        telecom.registerPhoneAccount(account)
    }
}
