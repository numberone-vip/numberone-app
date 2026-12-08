package com.numberone.numberone.calls.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/** Audio focus, mode and speaker routing of an inbound call. */
object CallAudioSession {
    private var focusRequest: AudioFocusRequest? = null
    private var modeChanged = false

    /** Safe to call while ringing: it pauses other media without changing the audio mode. */
    @Synchronized
    fun requestFocus(context: Context) {
        if (focusRequest != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener { }
            .build()
        val result = runCatching { audio(context).requestAudioFocus(request) }.getOrNull()
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focusRequest = request
    }

    /** Call on answer. */
    @Synchronized
    fun activate(context: Context) {
        requestFocus(context)
        runCatching {
            audio(context).mode = AudioManager.MODE_IN_COMMUNICATION
            modeChanged = true
        }
    }

    /** Restores the mode and speaker but keeps focus (a waiting caller starts ringing). */
    @Synchronized
    fun deactivate(context: Context) {
        if (!modeChanged) return
        routeToSpeaker(context, false)
        runCatching { audio(context).mode = AudioManager.MODE_NORMAL }
        modeChanged = false
    }

    /** Call when no call is left. */
    @Synchronized
    fun release(context: Context) {
        deactivate(context)
        focusRequest?.let { runCatching { audio(context).abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    fun routeToSpeaker(context: Context, on: Boolean): Boolean = runCatching {
        val audio = audio(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (on) {
                val speaker = audio.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                speaker != null && audio.setCommunicationDevice(speaker)
            } else {
                audio.clearCommunicationDevice()
                true
            }
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = on
            true
        }
    }.getOrDefault(false)

    private fun audio(context: Context): AudioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
}
