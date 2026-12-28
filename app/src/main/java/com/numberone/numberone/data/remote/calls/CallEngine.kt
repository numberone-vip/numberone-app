package com.numberone.numberone.data.remote.calls

import com.numberone.numberone.data.repository.SipCredentials
import com.numberone.numberone.data.repository.SipCredentialsRepository

import android.content.Context
import android.media.AudioManager
import android.provider.ContactsContract
import androidx.compose.runtime.*
import com.numberone.numberone.calls.CallForegroundService
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.*
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.core.util.DeviceId
import com.numberone.numberone.calls.inbound.InboundCallController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal const val BILLING_TAG = "BitcallBilling"
private const val CALL_PREFS = "no_calls"

data class PhoneContactItem(val name: String, val phone: String)

enum class CallPhase { IDLE, CONNECTING, RINGING, ACTIVE }

/** Everything the calls screen renders. Plain observable fields, no logic. */
class CallUiState {
    var phase by mutableStateOf(CallPhase.IDLE)
    var dial by mutableStateOf("+963")
    var statusText by mutableStateOf<String?>(null)
    var endedSummary by mutableStateOf<String?>(null)
    var elapsedSec by mutableIntStateOf(0)
    var maxSecServer by mutableIntStateOf(0)
    var muted by mutableStateOf(false)
    var speaker by mutableStateOf(false)
    var activeDest by mutableStateOf("")
    var activeCallRef by mutableStateOf<UUID?>(null)
    var activeIsTrial by mutableStateOf(false)
    var trialEnded by mutableStateOf(false)
    var walletBalance by mutableDoubleStateOf(0.0)
    var rateQuote by mutableStateOf<Double?>(null)
    var localLogs by mutableStateOf<List<String>>(emptyList())

    val isIdle: Boolean get() = phase == CallPhase.IDLE
    val isActive: Boolean get() = phase == CallPhase.ACTIVE
}

/** Thread-safe busy flag: true while an outbound call is in progress. Written on Main, read from any thread. */
object OutboundCallBusy {
    @Volatile var active: Boolean = false
}

/**
 * Owns the call lifecycle: start, answer, settle and hang-up.
 * Settlement runs on its own scope so it finishes even if the screen was left mid-call.
 */
class CallEngine(
    private val ctx: Context,
    private val state: CallUiState,
    private val sipEngine: BitcallSipEngine,
    private val sipCreds: SipCredentialsRepository,
    private val audio: AudioManager,
    private val onRefreshAll: () -> Unit
) {
    private val bg = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs get() = ctx.getSharedPreferences(CALL_PREFS, Context.MODE_PRIVATE)

    init {
        // Lets inbound calls get 486 Busy while an outbound call is active.
        InboundCallController.setOutboundBusyProvider { OutboundCallBusy.active }
    }

    fun loadLogs() {
        state.localLogs = prefs.getStringSet("list", emptySet())?.toList()?.sortedDescending().orEmpty()
    }

    fun start(
        target: String,
        callerId: String,
        trialEligible: Boolean,
        hasMic: Boolean,
        requestMic: () -> Unit
    ) {
        val clean = normalizeDialTarget(target)
        if (!hasMic) { requestMic(); return }
        if (clean.length < 8) {
            state.statusText = tr("أدخل الرقم كاملاً مع رمز الدولة مثل +9639...")
            return
        }

        state.dial = clean
        state.endedSummary = null
        state.phase = CallPhase.CONNECTING
        OutboundCallBusy.active = true
        state.elapsedSec = 0
        state.maxSecServer = 0
        state.activeDest = clean
        state.statusText = tr("جارٍ تأمين قناة الاتصال الدولية…")
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.isSpeakerphoneOn = false

        bg.launch {
            val callRef = UUID.randomUUID()
            val useTrial = trialEligible
            // 1) The server checks the balance and opens the session before anything is dialed.
            val started = runCatching {
                if (useTrial) BitcallBilling.startTrial(clean, callRef, DeviceId.get(ctx))
                else BitcallBilling.start(clean, callRef)
            }
            state.activeIsTrial = useTrial && started.isSuccess
            if (started.isFailure) {
                settle(BitcallBilling.friendly(started.exceptionOrNull()))
                return@launch
            }
            state.activeCallRef = callRef
            CallForegroundService.start(ctx, clean)

            // Shown while ringing: what this attempt costs if the callee does not answer.
            val feeNotice = "يرجى إطفاء الـ VPN لضمان جودة الصوت والاتصال"

            val creds = sipCreds.fetch(callerId, clean).getOrElse { e ->
                CallFailureReason.log(CallFailureReason.CREDS_PREFIX + (e::class.simpleName ?: "Err") + ": " + e.message.orEmpty().take(120), clean, 0)
                settle(callErrorMessage(e.message), reason = CallFailureReason.describe(CallFailureReason.CREDS_PREFIX))
                return@launch
            }

            sipEngine.startCall(clean, creds, bg) { st, err ->
                when (st) {
                    BitcallSipEngine.CallState.DIALING -> {
                        state.phase = CallPhase.CONNECTING
                        state.statusText = trf("جارٍ الاتصال بـ {0}…", ltr(clean)) +
                            if (feeNotice.isNotEmpty()) " • $feeNotice" else ""
                    }
                    BitcallSipEngine.CallState.RINGING -> {
                        state.phase = CallPhase.RINGING
                        state.statusText = trf("يرن الآن: {0}", ltr(clean))
                    }
                    BitcallSipEngine.CallState.CONNECTED -> bg.launch { onAnswered(callRef, clean) }
                    BitcallSipEngine.CallState.ENDED -> settle(null, reason = "أنهى الطرف الآخر المكالمة")
                    BitcallSipEngine.CallState.ERROR -> settleFailed(err, clean)
                    else -> Unit
                }
            }
        }
    }

    /** Server fixes the talk-time limit at the moment of answer. */
    private suspend fun onAnswered(callRef: UUID, clean: String) {
        val limit = runCatching { BitcallBilling.answer(callRef) }
        val seconds = limit.getOrNull()
        // The call may have ended while the answer request was in flight.
        if (state.isIdle || state.activeCallRef != callRef) return
        if (seconds == null) {
            settle(BitcallBilling.friendly(limit.exceptionOrNull()))
        } else {
            state.maxSecServer = seconds.coerceAtMost(180)
            state.elapsedSec = 0
            state.phase = CallPhase.ACTIVE
            state.statusText = trf("مكالمة نشطة • {0}", ltr(clean))
        }
    }

    fun hangup() {
        val reason = if (state.isActive) "أنهى المستخدم المكالمة بعد الرد"
        else "ألغى المستخدم المكالمة قبل الرد"
        settle(tr("تم إنهاء المكالمة"), reason = reason)
    }

    /** Records a failed attempt in AppBlackBox, then ends the call with the real reason. */
    private fun settleFailed(err: String?, destination: String) {
        CallFailureReason.log(err, destination, state.elapsedSec)
        val userMessage = when {
            err == "no answer" -> tr("لم يرد الطرف الآخر")
            else -> callErrorMessage(CallFailureReason.userText(err))
        }
        settle(userMessage, reason = CallFailureReason.describe(err))
    }

    fun toggleMute() {
        state.muted = !state.muted
        sipEngine.muted.set(state.muted)
    }

    fun toggleSpeaker() {
        state.speaker = !state.speaker
        audio.isSpeakerphoneOn = state.speaker
    }

    /** Sends DTMF while in a call, otherwise plays the key tone. */
    fun keyPress(digit: String) {
        if (state.isActive) sipEngine.sendDtmf(digit) else sipEngine.playKeyTone(digit)
    }

    /**
     * Ends the call. [msg] is the text shown to the user; [reason] is what is stored in hangup_reason.
     * When [reason] is omitted, [msg] is used, so no call site can silently store a generic text.
     */
    fun settle(msg: String?, reason: String? = null) {
        val dur = state.elapsedSec
        val destNum = state.activeDest
        val refId = state.activeCallRef
        val balanceBefore = state.walletBalance

        sipEngine.stopCall()
        CallForegroundService.stop(ctx)
        state.phase = CallPhase.IDLE
        OutboundCallBusy.active = false
        state.muted = false
        state.speaker = false
        state.elapsedSec = 0
        state.maxSecServer = 0
        state.activeDest = ""
        state.activeCallRef = null
        state.activeIsTrial = false
        state.statusText = null
        runCatching { audio.isSpeakerphoneOn = false; audio.mode = AudioManager.MODE_NORMAL }
        state.endedSummary = summarize(msg, dur)

        if (refId == null) { onRefreshAll(); return }

        bg.launch {
            var newBalance: Double? = null
            for (attempt in 1..3) {
                val hangupReason = (reason?.takeIf { it.isNotBlank() }
                    ?: msg?.takeIf { it.isNotBlank() }
                    ?: "انتهت المكالمة بدون سبب محدد").take(120)
                val result = runCatching { BitcallBilling.settle(refId, hangupReason) }
                newBalance = result.getOrNull()
                if (newBalance != null) break
                AppLog.warn(BILLING_TAG, "call settlement attempt $attempt failed", result.exceptionOrNull())
                delay(1500L * attempt)
            }
            val settled = newBalance
            if (settled != null) {
                val charged = (balanceBefore - settled).coerceAtLeast(0.0)
                state.walletBalance = settled
                if (destNum.isNotBlank()) {
                    val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
                    val entry = "$stamp|$destNum|$dur|${formatAmount(charged)}"
                    val updated = (listOf(entry) + state.localLogs).distinct().take(40)
                    state.localLogs = updated
                    prefs.edit().putStringSet("list", updated.toSet()).apply()
                }
            } else {
                // Not lost: the server finalizes this session automatically on the next call.
                AppLog.error(BILLING_TAG, "call $refId not settled; server will finalize it")
            }
            onRefreshAll()
        }
    }

    private fun summarize(msg: String?, dur: Int): String {
        val base = msg ?: tr("انتهت المكالمة")
        return if (dur > 0) "$base • ${formatTimer(dur)}" else base
    }
}

internal fun normalizeDialTarget(target: String): String {
    var clean = target.replace(Regex("[^+0-9]"), "")
    if (clean.startsWith("00")) clean = "+" + clean.substring(2)
    else if (clean.startsWith("09") && clean.length == 10) clean = "+963" + clean.substring(1)
    if (!clean.startsWith("+")) clean = "+$clean"
    return clean
}

internal fun formatTimer(sec: Int): String = java.lang.String.format(java.util.Locale.US, "%d:%02d", sec / 60, sec % 60)

suspend fun loadDeviceContacts(ctx: Context): List<PhoneContactItem> = withContext(Dispatchers.IO) {
    val list = mutableListOf<PhoneContactItem>()
    val seen = mutableSetOf<String>()
    runCatching {
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )?.use { c ->
            val ni = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val pi = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext() && list.size < 400) {
                val n = if (ni >= 0) c.getString(ni)?.trim().orEmpty() else ""
                val raw = if (pi >= 0) c.getString(pi)?.replace(Regex("[^+0-9]"), "").orEmpty() else ""
                if (n.isNotBlank() && raw.length >= 6 && seen.add("$n|$raw")) list += PhoneContactItem(n, raw)
            }
        }
    }
    list
}

