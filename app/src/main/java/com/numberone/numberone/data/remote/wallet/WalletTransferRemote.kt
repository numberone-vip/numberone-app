package com.numberone.numberone.data.remote.wallet

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import com.numberone.numberone.data.remote.supabase.rpcRaw

import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.util.MoneyFormat
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.*

/** Peer-to-peer balance transfer. All rules are enforced by the server function. */
object WalletTransferRemote {
    /** [requestId] must stay the same across retries of one transfer, so it can never run twice. */
    suspend fun transfer(recipient: String, amount: Double, requestId: String): Result<Unit> = runCatching {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw(
            "transfer_wallet_balance",
            buildJsonObject {
                put("p_recipient", recipient)
                put("p_amount", amount)
                put("p_request_id", requestId)
            }
        )
        if (raw.contains("\"error\"")) error(raw)
        Unit
    }

    fun friendly(error: Throwable?): String {
        val text = error?.message.orEmpty()
        return when {
            "minimum transfer" in text -> tr("الحد الأدنى للتحويل 1.00 USDT")
            "insufficient transferable" in text -> tr("رصيدك القابل للتحويل لا يكفي (المبلغ + رسم 0.25 USDT)")
            "recipient not found" in text -> tr("لم نجد مستخدماً بهذا البريد أو الكود")
            "yourself" in text -> tr("لا يمكنك التحويل لنفسك")
            "confirm your email" in text -> tr("أكّد بريدك الإلكتروني أولاً")
            else -> ErrorMapper.toUserMessage(error)
        }
    }
}
