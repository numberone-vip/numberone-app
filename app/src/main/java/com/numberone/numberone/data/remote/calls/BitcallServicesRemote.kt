package com.numberone.numberone.data.remote.calls

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import io.github.jan.supabase.functions.functions
import io.ktor.client.call.body
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** One eSIM data plan. [priceUsdt] is the wallet price, already converted on the server. */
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
 * Business failures arrive with ok = false, a [code], and a [detail] with the upstream reason.
 */
@Serializable
data class EsimOrderResponse(
    val ok: Boolean = false,
    val code: String? = null,
    val detail: String? = null,
    val status: String? = null,
    val orderId: String? = null,
    val iccid: String? = null,
    val activationCode: String? = null,
    val smdpAddress: String? = null,
    val appleInstallUrl: String? = null,
    val newPriceUsdt: Double? = null,
)

/** Normalized HLR result. [ported] and [roaming] are null when Bitcall did not return them. */
@Serializable
data class HlrResult(
    val number: String = "",
    val status: String = "unknown",
    val network: String? = null,
    val country: String? = null,
    val ported: Boolean? = null,
    val roaming: Boolean? = null,
    val mccmnc: String? = null,
)

@Serializable
data class HlrLookupResponse(
    val ok: Boolean = false,
    val code: String? = null,
    val detail: String? = null,
    val status: String? = null,
    val result: HlrResult? = null,
    val charged: Double? = null,
)

@Serializable
private data class EsimPlansResponse(
    val ok: Boolean = false,
    val code: String? = null,
    val detail: String? = null,
    val plans: List<EsimPlan> = emptyList(),
)

@Serializable
data class HlrConfigResponse(
    val ok: Boolean = false,
    val code: String? = null,
    val detail: String? = null,
    val priceUsdt: Double = 0.0,
)

/**
 * A business service failed. [code] and [detail] come from the server (or "TRANSPORT" when the call
 * never reached it), so the screen can show the real reason instead of a generic message.
 */
class BitcallServiceException(val code: String?, val detail: String? = null) :
    Exception("${code ?: "UNKNOWN"}${detail?.let { ": $it" } ?: ""}")

object BitcallServicesRemote {
    private val supabase = SupabaseClientProvider.client

    /** Plans for one region key: Europe, Turkey, UAE, Saudi Arabia or Global. */
    suspend fun esimPlans(region: String): List<EsimPlan> {
        val r: EsimPlansResponse = invoke(
            function = "telecom-gateway",
            body = buildJsonObject { put("action", "plans"); put("region", region) },
        )
        if (!r.ok) throw BitcallServiceException(r.code, r.detail)
        return r.plans
    }

    /**
     * Buys a plan. [requestKey] must be generated once per purchase attempt and reused on any
     * retry of that same attempt, so the server returns the existing order instead of debiting twice.
     */
    suspend fun buyEsim(plan: EsimPlan, requestKey: String): EsimOrderResponse =
        invoke(
            function = "telecom-gateway",
            body = buildJsonObject {
                put("action", "buy")
                put("planId", plan.planId)
                put("region", plan.region)
                put("expectedPriceUsdt", plan.priceUsdt)
                put("requestKey", requestKey)
            },
        )

    suspend fun esimStatus(orderId: String): EsimOrderResponse =
        invoke(
            function = "telecom-gateway",
            body = buildJsonObject { put("action", "status"); put("orderId", orderId) },
        )

    /** Looks up one international number. The server charges its fixed price once per [requestKey]. */
    suspend fun hlrLookup(number: String, requestKey: String): HlrLookupResponse =
        invoke(
            function = "telecom-gateway",
            body = buildJsonObject {
                put("action", "lookup")
                put("number", number)
                put("requestKey", requestKey)
            },
        )

    /** Live HLR lookup price in USDT, as configured on the server. */
    suspend fun hlrPrice(): Double {
        val r: HlrConfigResponse = invoke(
            function = "telecom-gateway",
            body = buildJsonObject { put("action", "config") },
        )
        if (!r.ok) throw BitcallServiceException(r.code, r.detail)
        return r.priceUsdt
    }

    fun newRequestKey(): String = UUID.randomUUID().toString()

    /** Calls an edge function and rethrows transport failures with their real message. */
    private suspend inline fun <reified T> invoke(function: String, body: JsonObject): T =
        try {
            supabase.functions.invoke(function = function, body = body).body<T>()
        } catch (e: Exception) {
            throw BitcallServiceException("TRANSPORT", e.message ?: e::class.java.simpleName)
        }
}

/** Arabic message for a machine code. Unknown codes fall back to a generic message. */
fun bitcallErrorMessage(code: String?): String = when (code) {
    "INSUFFICIENT_BALANCE" -> "رصيدك غير كافٍ. اشحن محفظتك ثم أعد المحاولة."
    "PRICE_CHANGED" -> "تغيّر سعر الباقة. راجع السعر الجديد ثم أكّد الشراء."
    "PLAN_NOT_FOUND", "PRODUCT_UNAVAILABLE" -> "هذه الباقة غير متاحة حالياً. اختر باقة أخرى."
    "PROVIDER_FUNDS" -> "خدمة الشراء غير متاحة مؤقتاً لدى المزوّد. لم يُخصم أي مبلغ."
    "INVALID_NUMBER" -> "صيغة الرقم غير صحيحة. أدخل الرقم بالصيغة الدولية."
    "LOOKUP_FAILED" -> "تعذّر فحص هذا الرقم، ولم يُخصم أي مبلغ."
    "ORDER_FAILED" -> "تعذّر تفعيل الباقة، وتم إرجاع المبلغ إلى محفظتك."
    "PROVIDER_TIMEOUT", "pending_verification" -> "الخدمة تستغرق وقتاً أطول من المعتاد. سنتحقق من طلبك تلقائياً."
    "UNAUTHENTICATED" -> "انتهت جلسة الدخول. سجّل الدخول مجدداً."
    "REGION_NOT_FOUND" -> "هذه المنطقة غير متاحة في الكتالوج حالياً."
    "PRICING_NOT_CONFIGURED" -> "إعداد التسعير ناقص على الخادم. تواصل مع الدعم."
    "CONFIG_MISSING" -> "إعداد المزوّد ناقص على الخادم. تواصل مع الدعم."
    "VALIDATION_ERROR" -> "بيانات الطلب غير صالحة."
    "TRANSPORT" -> "تعذّر الوصول إلى الخادم. تحقّق من الاتصال."
    else -> "تعذّر إتمام الطلب الآن. حاول لاحقاً."
}

/** The raw code and server detail, for showing under the friendly message while debugging. */
fun bitcallErrorDebug(code: String?, detail: String?): String =
    "رمز الخطأ: ${code ?: "UNKNOWN"}" + (detail?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: "")
