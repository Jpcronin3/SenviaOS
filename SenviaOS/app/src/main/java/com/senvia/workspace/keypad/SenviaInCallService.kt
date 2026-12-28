package com.senvia.workspace.keypad

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.OutcomeReceiver
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import com.senvia.workspace.log.SenviaActivityLog
import java.lang.Void
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Native Android `InCallService` making SenviaOS a functional Default Phone App capable of
 * answering, hanging up, API 34+ `CallEndpoint` speaker/earpiece routing (with API 28-33 fallback),
 * API 31+ `Call.details.state` resolution, and live DTMF tones.
 */
class SenviaInCallService : InCallService() {

    fun interface CallStateListener {
        fun onCallUpdated()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var cachedEndpoints: List<CallEndpoint> = emptyList()

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            SenviaActivityLog.emit(SenviaActivityLog.Tag.MSG, "Call state -> ${stateLabel(state)} (${extractHandleNumber(call)})")
            notifyListeners()
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        instance = this
        activeCall = call
        call.registerCallback(callCallback)
        val num = extractHandleNumber(call)
        SenviaActivityLog.emit(SenviaActivityLog.Tag.MSG, "Call connected to InCallService: $num (${stateLabel(callStateOf(call))})")
        notifyListeners()

        // Bring Senvia Phone Dialer UI forward on incoming or newly placed calls
        runCatching {
            startActivity(
                Intent(this, SenviaKeypadActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(SenviaKeypadActivity.EXTRA_FORCE_DIALER, true),
            )
        }
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callCallback)
        if (activeCall === call) {
            activeCall = calls.lastOrNull()
        }
        SenviaActivityLog.emit(SenviaActivityLog.Tag.MSG, "Call ended (${extractHandleNumber(call)})")
        notifyListeners()
        super.onCallRemoved(call)
    }

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        super.onCallEndpointChanged(callEndpoint)
        if (Build.VERSION.SDK_INT >= 34) {
            speakerOn = callEndpoint.endpointType == CallEndpoint.TYPE_SPEAKER
            notifyListeners()
        }
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        super.onAvailableCallEndpointsChanged(availableEndpoints)
        if (Build.VERSION.SDK_INT >= 34) {
            cachedEndpoints = availableEndpoints
        }
    }

    @Suppress("DEPRECATION")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        if (Build.VERSION.SDK_INT < 34) {
            speakerOn = audioState?.route == CallAudioState.ROUTE_SPEAKER
        }
        micMuted = audioState?.isMuted == true
        notifyListeners()
    }

    private fun notifyListeners() {
        mainHandler.post {
            for (l in listeners) runCatching { l.onCallUpdated() }
        }
    }

    private fun applySpeakerRouteModernOrLegacy(enableSpeaker: Boolean) {
        if (Build.VERSION.SDK_INT >= 34) {
            val endpoints = cachedEndpoints
            val target = if (enableSpeaker) {
                endpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_SPEAKER }
            } else {
                endpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_WIRED_HEADSET }
                    ?: endpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_EARPIECE }
                    ?: endpoints.firstOrNull { it.endpointType != CallEndpoint.TYPE_SPEAKER }
            }
            if (target != null) {
                this.requestCallEndpointChange(
                    target,
                    this.mainExecutor,
                    object : OutcomeReceiver<Void, CallEndpointException> {
                        override fun onResult(result: Void?) {
                            speakerOn = enableSpeaker
                            notifyListeners()
                        }

                        override fun onError(error: CallEndpointException) {
                            notifyListeners()
                        }
                    },
                )
                return
            }
        }
        @Suppress("DEPRECATION")
        this.setAudioRoute(if (enableSpeaker) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE)
    }

    companion object {
        @Volatile private var instance: SenviaInCallService? = null
        @Volatile var activeCall: Call? = null
            private set
        @Volatile var speakerOn: Boolean = false
            private set
        @Volatile var micMuted: Boolean = false
            private set

        private val listeners = CopyOnWriteArrayList<CallStateListener>()

        fun addListener(l: CallStateListener) { listeners.addIfAbsent(l) }
        fun removeListener(l: CallStateListener) { listeners.remove(l) }

        fun callStateOf(call: Call?): Int {
            if (call == null) return -1
            return if (Build.VERSION.SDK_INT >= 31) {
                call.details.state
            } else {
                @Suppress("DEPRECATION")
                call.state
            }
        }

        fun extractHandleNumber(call: Call?): String =
            call?.details?.handle?.schemeSpecificPart?.ifBlank { "Unknown" } ?: ""

        fun stateLabel(state: Int): String = when (state) {
            Call.STATE_RINGING -> "INCOMING RINGING"
            Call.STATE_DIALING -> "DIALING..."
            Call.STATE_CONNECTING -> "CONNECTING..."
            Call.STATE_ACTIVE -> "IN CALL (ACTIVE)"
            Call.STATE_HOLDING -> "ON HOLD"
            Call.STATE_DISCONNECTING -> "ENDING..."
            Call.STATE_DISCONNECTED -> "ENDED"
            else -> "STANDBY"
        }

        fun answerRingingCall(context: Context): Boolean {
            val c = activeCall
            if (c != null && callStateOf(c) == Call.STATE_RINGING) {
                c.answer(VideoProfile.STATE_AUDIO_ONLY)
                return true
            }
            return runCatching {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                @Suppress("DEPRECATION")
                tm?.acceptRingingCall()
                tm != null
            }.getOrDefault(false)
        }

        fun hangUpCall(context: Context): Boolean {
            val c = activeCall
            if (c != null) {
                c.disconnect()
                return true
            }
            return runCatching {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                @Suppress("DEPRECATION")
                tm?.endCall() ?: false
            }.getOrDefault(false)
        }

        fun toggleSpeakerphone(context: Context): Boolean {
            val next = !speakerOn
            val svc = instance
            if (svc != null) {
                svc.applySpeakerRouteModernOrLegacy(next)
            } else {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                @Suppress("DEPRECATION")
                if (am != null) am.isSpeakerphoneOn = next
            }
            speakerOn = next
            return next
        }

        fun toggleMicMute(context: Context): Boolean {
            val next = !micMuted
            val svc = instance
            if (svc != null) {
                svc.setMuted(next)
            } else {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null) am.isMicrophoneMute = next
            }
            micMuted = next
            return next
        }

        fun sendCallDtmf(digit: Char) {
            val c = activeCall ?: return
            runCatching {
                c.playDtmfTone(digit)
                Handler(Looper.getMainLooper()).postDelayed({ runCatching { c.stopDtmfTone() } }, 110L)
            }
        }
    }
}
