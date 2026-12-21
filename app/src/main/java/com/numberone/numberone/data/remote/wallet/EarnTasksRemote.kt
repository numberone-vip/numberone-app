package com.numberone.numberone.data.remote.wallet

import com.numberone.numberone.data.remote.supabase.rpcRaw

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import com.numberone.numberone.core.localization.tr
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.OffsetDateTime

/** One row of public.earn_tasks, as returned to the app (active tasks only, per RLS). */
@Serializable
data class EarnTask(
    val id: String,
    val title: String,
    val platform: String,
    @SerialName("target_url") val targetUrl: String,
    @SerialName("reward_usdt") val rewardUsdt: Double,
    @SerialName("max_completions") val maxCompletions: Int,
    @SerialName("current_completions") val currentCompletions: Int,
    @SerialName("is_active") val isActive: Boolean = true
) {
    val remaining: Int get() = (maxCompletions - currentCompletions).coerceAtLeast(0)
}

/** One row of public.earn_task_claims for the signed-in user (RLS limits it to their own rows). */
@Serializable
data class EarnClaimRow(
    @SerialName("task_id") val taskId: String,
    @SerialName("claimed_at") val claimedAt: String? = null
)

/**
 * Thin wrapper over the Earn Tasks database functions.
 * All writes happen server-side: the client only asks to start a task and to claim it.
 */
class EarnTasksRemote {
    private val supabase get() = SupabaseClientProvider.client

    suspend fun listActiveTasks(): List<EarnTask> = SupabaseClientProvider.withAuth {
        supabase.postgrest.from("earn_tasks")
            .select {
                filter { eq("is_active", true) }
                order("created_at", Order.DESCENDING)
            }
            .decodeList<EarnTask>()
    }

    suspend fun myClaims(): List<EarnClaimRow> = SupabaseClientProvider.withAuth {
        supabase.postgrest.from("earn_task_claims")
            .select(columns = Columns.list("task_id", "claimed_at"))
            .decodeList<EarnClaimRow>()
    }

    /** Records the server-side start time. Returns the start timestamp as text. */
    suspend fun startTask(taskId: String): String = SupabaseClientProvider.withAuth {
        supabase.postgrest.rpcRaw("start_earn_task", buildJsonObject { put("p_task_id", taskId) }).trim().trim('"')
    }

    /** Claims the reward. The server enforces the wait, the daily cap, and one claim per task. */
    suspend fun claimTask(taskId: String): Double = SupabaseClientProvider.withAuth {
        supabase.postgrest.rpcRaw("claim_earn_task", buildJsonObject { put("p_task_id", taskId) })
            .trim().trim('"').toDoubleOrNull() ?: 0.0
    }
}

/** Number of claims completed in the last 24 hours (display only; the server is the authority). */
fun claimsInLast24h(rows: List<EarnClaimRow>, now: OffsetDateTime = OffsetDateTime.now()): Int {
    val since = now.minusHours(24)
    return rows.count { row ->
        val at = row.claimedAt?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
        at != null && !at.isBefore(since)
    }
}

/** Maps server error codes from the earn functions to Arabic messages. */
fun earnErrorMessage(e: Throwable): String {
    val m = e.message.orEmpty()
    return when {
        "too_early" in m -> tr("انتظر حتى تكتمل المدة قبل الاستلام")
        "daily_limit_reached" in m -> tr("وصلت للحد اليومي (10 مهام خلال 24 ساعة)")
        "task_full" in m -> tr("اكتملت هذه المهمة")
        "already_claimed" in m -> tr("سبق أن استلمت مكافأة هذه المهمة")
        "task_inactive" in m -> tr("هذه المهمة متوقفة حالياً")
        "not_started" in m -> tr("ابدأ المهمة أولاً")
        else -> tr("تعذّر تنفيذ الطلب، حاول لاحقاً")
    }
}
