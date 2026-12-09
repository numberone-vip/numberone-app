package com.numberone.numberone.data.remote

import io.github.jan.supabase.functions.functions
import io.ktor.client.call.body
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** One eSIM data plan at the selling price in USDT (1 USD = 1 USDT). */
@Serializable
data class EsimPlan(
    val planId: String = "",
    val name: String = "",
    val region: String = "",
    val dataGb: Double = 0.0,
    val validityDays: Int = 0,
    val priceUsdt: Double = 0.0,
)

/**
 * Response of bitcall-esim buy/status. [status] is one of:
 * delivered | provisioning | pending_verification | review.
 * Business failures arrive with ok = false and a [code].
 */
@Serializable
data class EsimOrderResponse(
    val ok: Boolean = false,
    val code: String? = null,
    val status: String? = null,
    val orderId: String? = null,
    val iccid: String? = null,
    val activationCode: String? = null,
    val smdpAddress: String? = null,
    val appleInstallUrl: String? = null,
    val newPriceUsdt: Double? = null,
)

/** Normalized HLR result. [roaming] and [ported] are null when the network did not answer. */
@Serializable
data class HlrResult(
    val number: String = "",
    val status: String = "unknown",
    val network: String? = null,
    val country: String? = null,
    val ported: Boolean? = null,
    val roaming: Boolean? = null,
)

@Serializable
data class HlrLookupResponse(
    val ok: Boolean = false,
    val code: String? = null,
    val status: String? = null,
    val result: HlrResult? = null,
    val charged: Double? = null,
)

@Serializable
private data class EsimPlansResponse(
    val ok: Boolean = false,
    val code: String? = null,
    val plans: List<EsimPlan> = emptyList(),
)

/** Thrown when a business service refuses or cannot complete a request. [code] is machine-readable. */
class BitcallServiceException(val code: String?) : Exception(code)

object BitcallServicesRemote {
    private val supabase = SupabaseClientProvider.client

    /** Plans for one region: Europe, Turkey, UAE, Saudi Arabia or Global. */
    suspend fun esimPlans(region: String): List<EsimPlan> {
        val r = supabase.functions.invoke(
            function = "bitcall-esim",
            body = buildJsonObject { put("action", "plans"); put("region", region) },
        ).body<EsimPlansResponse>()
        if (!r.ok) throw BitcallServiceException(r.code)
        return r.plans
    }

    /**
     * Buys a plan. [requestKey] must be generated once per purchase attempt and reused on any
     * retry of that same attempt, so the server can return the existing order instead of debiting twice.
     */
    suspend fun buyEsim(plan: EsimPlan, requestKey: String): EsimOrderResponse {
        val r = supabase.functions.invoke(
            function = "bitcall-esim",
            body = buildJsonObject {
                put("action", "buy")
                put("planId", plan.planId)
                put("region", plan.region)
                put("expectedPriceUsdt", plan.priceUsdt)
                put("requestKey", requestKey)
            },
        ).body<EsimOrderResponse>()
        return r
    }

    suspend fun esimStatus(orderId: String): EsimOrderResponse =
        supabase.functions.invoke(
            function = "bitcall-esim",
            body = buildJsonObject { put("action", "status"); put("orderId", orderId) },
        ).body()

    /** Looks up one international number. Charges the server-side price once per [requestKey]. */
    suspend fun hlrLookup(number: String, requestKey: String = UUID.randomUUID().toString()): HlrLookupResponse {
        val r = supabase.functions.invoke(
            function = "bitcall-hlr",
            body = buildJsonObject {
                put("action", "lookup")
                put("number", number)
                put("requestKey", requestKey)
            },
        ).body<HlrLookupResponse>()
        return r
    }

    fun newRequestKey(): String = UUID.randomUUID().toString()
}

/** Arabic message for a machine code. Unknown codes fall back to a generic message. */
fun bitcallErrorMessage(code: String?): String = when (code) {
    "INSUFFICIENT_BALANCE" -> "رصيدك غير كافٍ. اشحن محفظتك ثم أعد المحاولة."
    "PRICE_CHANGED" -> "تغيّر سعر الباقة. راجع السعر الجديد ثم أكّد الشراء."
    "PLAN_NOT_FOUND", "PRODUCT_UNAVAILABLE" -> "هذه الباقة غير متاحة حالياً. اختر باقة أخرى."
    "INVALID_NUMBER" -> "صيغة الرقم غير صحيحة. أدخل الرقم بالصيغة الدولية."
    "LOOKUP_FAILED" -> "تعذّر فحص هذا الرقم، ولم يُخصم أي مبلغ."
    "ORDER_FAILED" -> "تعذّر تفعيل الباقة، وتم إرجاع المبلغ إلى محفظتك."
    "PROVIDER_TIMEOUT", "pending_verification" -> "الخدمة تستغرق وقتاً أطول من المعتاد. سنتحقق من طلبك تلقائياً."
    "UNAUTHENTICATED" -> "انتهت جلسة الدخول. سجّل الدخول مجدداً."
    else -> "تعذّر إتمام الطلب الآن. حاول لاحقاً."
}
