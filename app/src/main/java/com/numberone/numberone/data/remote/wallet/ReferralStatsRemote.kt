package com.numberone.numberone.data.remote.wallet

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import com.numberone.numberone.data.remote.supabase.rpcRaw

import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.*

/** Referral statistics for the signed-in user. Computed on the server. */
data class ReferralStats(val invited: Int, val activated: Int, val totalEarned: Double)

object ReferralStatsRemote {
    suspend fun fetch(): ReferralStats {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw("get_my_referral_stats", buildJsonObject {})
        val o = Json.parseToJsonElement(raw).jsonObject
        return ReferralStats(
            invited = o["invited"]?.jsonPrimitive?.int ?: 0,
            activated = o["activated"]?.jsonPrimitive?.int ?: 0,
            totalEarned = o["total_earned"]?.jsonPrimitive?.double ?: 0.0
        )
    }
}
