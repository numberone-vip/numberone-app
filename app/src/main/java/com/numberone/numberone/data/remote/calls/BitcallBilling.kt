package com.numberone.numberone.data.remote.calls

import com.numberone.numberone.data.remote.supabase.rpcRaw

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.core.localization.tr
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.*
import java.util.UUID

/**
 * Server-side billing for Bitcall calls. The server decides rates, talk time and charges.
 * The app only reports the lifecycle: start -> answer -> heartbeat (every 30s) -> settle.
 */
object BitcallBilling {

    /** Result of starting a call: the server's rate and the talk-time limit at that moment. */
    data class Start(
        val ratePerMin: Double,
        val maxSeconds: Int,
        /** Fee charged only if this attempt goes unanswered (0.00 for the first attempt of the day). */
        val noAnswerFee: Double = 0.0,
        /** Which attempt this is for the number today (Damascus day). */
        val attemptNo: Int = 1,
        /** True for the one-time free 10-second trial. */
        val isTrial: Boolean = false,
    )

    /** Display-only rate quote. Never used for billing. */
    suspend fun quote(destination: String): Double? = runCatching {
        SupabaseClientProvider.client.postgrest
            .rpcRaw("bitcall_quote", buildJsonObject { put("p_destination", destination) })
            .trim().trim('"').toDoubleOrNull()
    }.getOrNull()

    /** Must be called before dialing. Throws with a server message if the call cannot start. */
    suspend fun start(destination: String, callRef: UUID): Start {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw(
            "bitcall_start_call",
            buildJsonObject {
                put("p_destination", destination)
                put("p_call_ref", callRef.toString())
            }
        )
        val obj = Json.parseToJsonElement(raw).jsonObject
        return Start(
            ratePerMin = obj.getValue("rate_per_min").jsonPrimitive.double,
            maxSeconds = obj.getValue("max_seconds").jsonPrimitive.int,
            noAnswerFee = obj["no_answer_fee"]?.jsonPrimitive?.double ?: 0.0,
            attemptNo = obj["attempt_no"]?.jsonPrimitive?.int ?: 1
        )
    }

    /** Why this account and device can or cannot use the free trial. "ok"means eligible. */
    suspend fun trialReason(deviceId: String): String {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw(
            "bitcall_trial_status",
            buildJsonObject { put("p_device_id", deviceId) }
        )
        val obj = Json.parseToJsonElement(raw).jsonObject
        val eligible = obj["eligible"]?.jsonPrimitive?.content == "true"
        return if (eligible) "ok" else obj["reason"]?.jsonPrimitive?.content ?: "unknown"
    }

    /** Whether this account and device may use the one-time free trial right now. */
    suspend fun trialEligible(deviceId: String): Boolean = trialReason(deviceId) == "ok"

    /** Records the share unlock. Returns true when the unlock is recorded. */
    suspend fun unlockTrialShare(deviceId: String): Boolean {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw(
            "bitcall_unlock_trial_share",
            buildJsonObject { put("p_device_id", deviceId) }
        )
        return Json.parseToJsonElement(raw).jsonObject["ok"]?.jsonPrimitive?.content == "true"
    }

    /** Starts the free trial. The server enforces every rule; this only reports the result. */
    suspend fun startTrial(destination: String, callRef: UUID, deviceId: String): Start {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw(
            "bitcall_start_trial_call",
            buildJsonObject {
                put("p_destination", destination)
                put("p_call_ref", callRef.toString())
                put("p_device_id", deviceId)
            }
        )
        val obj = Json.parseToJsonElement(raw).jsonObject
        return Start(
            ratePerMin = 0.0,
            maxSeconds = obj["max_seconds"]?.jsonPrimitive?.int ?: 10,
            isTrial = true
        )
    }

    /** Called when the callee answers. Returns the talk-time limit the app must enforce. */
    suspend fun answer(callRef: UUID): Int {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw(
            "bitcall_answer_call",
            buildJsonObject { put("p_call_ref", callRef.toString()) }
        )
        return Json.parseToJsonElement(raw).jsonObject.getValue("max_seconds").jsonPrimitive.int
    }

    /** Keeps an answered call alive on the server. Failures are tolerated. */
    suspend fun heartbeat(callRef: UUID): Boolean =
        SupabaseClientProvider.client.postgrest.rpcRaw(
            "bitcall_heartbeat",
            buildJsonObject { put("p_call_ref", callRef.toString()) }
        ).trim() == "true"

    /** Ends the call and returns the wallet balance after charging. Idempotent on the server. */
    suspend fun settle(callRef: UUID, hangupReason: String? = null): Double =
        SupabaseClientProvider.client.postgrest.rpcRaw(
            "bitcall_settle_call",
            buildJsonObject {
                put("p_call_ref", callRef.toString())
                hangupReason?.let { put("p_hangup_reason", it) }
            }
        ).trim().trim('"').toDouble()

    /** Turns a server error into a message the user can act on. */
    fun friendly(error: Throwable?): String {
        val raw = error?.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            "insufficient balance" in lower || "is required" in lower || "required_balance" in lower ->
                tr("رصيدك غير كافٍ لإجراء المكالمة، يرجى شحن المحفظة والمحاولة مرة أخرى.")
            "another call is still active" in lower ->
                tr("توجد مكالمة نشطة بالفعل، حاول بعد قليل")
            "no rate configured" in lower ->
                tr("التعرفة غير متاحة لهذه الوجهة حالياً")
            else -> {
                val jsonErr = Regex(""""error"\s*:\s*"([^"]+)"""").find(raw)?.groupValues?.getOrNull(1)
                if (!jsonErr.isNullOrBlank() && jsonErr.any { it in '\u0600'..'\u06FF' }) jsonErr else ErrorMapper.toUserMessage(error)
            }
        }
    }
}
