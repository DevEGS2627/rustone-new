package com.itsyourap.rustone.telecom

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/** Routes PJSIP audio through Android's communication audio path. */
object CallAudioRouter {
    fun beginCall(context: Context) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val earpiece = audio.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            }
            if (earpiece != null) audio.setCommunicationDevice(earpiece)
            else audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            run { audio.isSpeakerphoneOn = false }
        }
    }

    fun setSpeaker(context: Context, enabled: Boolean) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val desiredType = if (enabled) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            val device = audio.availableCommunicationDevices.firstOrNull { it.type == desiredType }
            if (device != null) audio.setCommunicationDevice(device)
            else if (enabled) audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            run { audio.isSpeakerphoneOn = enabled }
        }
    }

    fun reset(context: Context) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.clearCommunicationDevice()
        @Suppress("DEPRECATION")
        run { audio.isSpeakerphoneOn = false }
        audio.mode = AudioManager.MODE_NORMAL
    }
}
