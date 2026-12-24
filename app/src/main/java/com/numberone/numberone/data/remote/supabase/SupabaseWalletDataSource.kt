package com.numberone.numberone.data.remote.supabase

import android.util.Base64
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.data.remote.wallet.WalletDataSource
import com.numberone.numberone.domain.model.CreateWalletTopUp
import com.numberone.numberone.domain.model.Order as OrderModel
import com.numberone.numberone.domain.model.PaymentOrderCreation
import com.numberone.numberone.domain.model.Service
import com.numberone.numberone.domain.model.ShamCashTopUp
import com.numberone.numberone.domain.model.Wallet
import com.numberone.numberone.domain.model.WalletOrderResult
import com.numberone.numberone.domain.model.WalletTopUp
import com.numberone.numberone.domain.model.WalletTransaction
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import io.ktor.client.call.body
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SupabaseWalletDataSource : WalletDataSource {
    private val supabase = SupabaseClientProvider.client

    @Serializable
    private data class GatewayEnvelope(
        @SerialName("ok") val ok: Boolean? = null,
        @SerialName("status") val status: String? = null,
        @SerialName("state") val state: String? = null,
        @SerialName("message") val message: String? = null,
        @SerialName("error") val error: String? = null,
        @SerialName("order_id") val orderId: String? = null,
        @SerialName("request_id") val requestId: String? = null,
        @SerialName("amount_to_send") val amountToSend: Double? = null,
        @SerialName("wallet") val wallet: JsonElement? = null,
        @SerialName("transactions") val transactions: JsonElement? = null,
        @SerialName("orders") val orders: JsonElement? = null,
        @SerialName("deposits") val deposits: JsonElement? = null
    )

    @Serializable
    private data class CreateShamCashResponse(
        val ok: Boolean = false,
        val id: String = "",
        val error: String? = null
    )

    @Serializable
    private data class SubmitShamCashResponse(
        val ok: Boolean = false,
        val error: String? = null
    )

    @Serializable
    private data class ShamCashTopUpsResponse(
        val topups: List<ShamCashTopUp> = emptyList()
    )

    private suspend fun invokeGateway(function: String, payload: JsonObject): GatewayEnvelope =
        SupabaseClientProvider.withAuth {
            supabase.functions.invoke(function = function, body = payload).body<GatewayEnvelope>()
        }

    override suspend fun getWallet(userId: String): Wallet {
        val env = invokeGateway(
            "wallet-engine",
            buildJsonObject { put("action", "summary"); put("user_id", userId) }
        )
        val raw = env.wallet?.toString()
        if (!raw.isNullOrBlank() && raw != "null") {
            return runCatching { rpcJson.decodeFromString<Wallet>(raw) }
                .getOrElse { Wallet(userId = userId) }
        }
        return Wallet(userId = userId)
    }

    override suspend fun getTransactions(userId: String): List<WalletTransaction> {
        val env = invokeGateway(
            "wallet-engine",
            buildJsonObject { put("action", "transactions"); put("user_id", userId); put("limit", 50) }
        )
        val raw = env.transactions?.toString() ?: return emptyList()
        return runCatching { rpcJson.decodeFromString<List<WalletTransaction>>(raw) }.getOrDefault(emptyList())
    }

    override suspend fun createTopUpRequest(userId: String, request: CreateWalletTopUp): WalletTopUp {
        val idemKey = "topup:${userId}:${UUID.randomUUID()}"
        val env = invokeGateway(
            "wallet-engine",
            buildJsonObject {
                put("action", "deposit_request")
                put("user_id", userId)
                put("amount", request.amount)
                put("network", request.network)
                put("idempotency_key", idemKey)
            }
        )
        if (env.ok == false && !env.error.isNullOrBlank()) {
            error(env.error)
        }
        val reqId = env.requestId ?: UUID.randomUUID().toString()
        return WalletTopUp(
            id = reqId,
            requestedAmount = env.amountToSend ?: request.amount
        )
    }

    override suspend fun getMyTopUpRequests(userId: String): List<WalletTopUp> {
        val env = invokeGateway(
            "wallet-engine",
            buildJsonObject { put("action", "deposits"); put("user_id", userId); put("limit", 30) }
        )
        val raw = env.deposits?.toString() ?: return emptyList()
        return runCatching { rpcJson.decodeFromString<List<WalletTopUp>>(raw) }.getOrDefault(emptyList())
    }

    override suspend fun submitDepositTransaction(requestId: String, transactionHash: String): Boolean {
        val env = invokeGateway(
            "wallet-engine",
            buildJsonObject {
                put("action", "submit_deposit")
                put("request_id", requestId)
                put("tx_hash", transactionHash.trim())
                put("idempotency_key", "submit:$requestId:${transactionHash.trim()}")
            }
        )
        return env.ok != false
    }

    override suspend fun verifyDeposit(requestId: String, transactionHash: String): String {
        val env = invokeGateway(
            "wallet-engine",
            buildJsonObject {
                put("action", "verify_deposit")
                put("request_id", requestId)
                put("tx_id", transactionHash.trim())
                put("asset", "USDT")
            }
        )
        return env.error
            ?: env.message
            ?: env.state
            ?: env.status
            ?: if (env.ok == true) tr("تم التحقق من الإيداع بنجاح") else tr("تم إرسال طلب التحقق")
    }

    override suspend fun getServices(): List<Service> {
        val raw = supabase.postgrest.from("services_catalog").select().data
        val services = runCatching { rpcJson.decodeFromString<List<Service>>(raw) }.getOrDefault(emptyList())
        return services.sortedWith(compareBy<Service> { it.price }.thenBy { it.name.lowercase() })
    }

    override suspend fun getMyOrders(userId: String): List<OrderModel> {
        val env = invokeGateway(
            "orders-gateway",
            buildJsonObject { put("action", "list"); put("user_id", userId) }
        )
        val raw = env.orders?.toString() ?: return emptyList()
        return runCatching { rpcJson.decodeFromString<List<OrderModel>>(raw) }.getOrDefault(emptyList())
    }

    override suspend fun createOrder(serviceId: String): PaymentOrderCreation =
        createOrderWithMonths(serviceId, 1)

    override suspend fun createOrderWithMonths(serviceId: String, months: Int): PaymentOrderCreation {
        require(months == 1) { tr("الاشتراك السنوي اليدوي غير متاح حالياً. استخدم الدفع من الرصيد.") }
        val env = invokeGateway(
            "orders-gateway",
            buildJsonObject {
                put("action", "create")
                put("service_id", serviceId)
                put("months", months)
                put("request_id", "ord:${UUID.randomUUID()}")
            }
        )
        if (env.ok == false && !env.error.isNullOrBlank()) {
            error(env.error)
        }
        return PaymentOrderCreation(orderId = env.orderId ?: UUID.randomUUID().toString())
    }

    override suspend fun uploadReceipt(orderId: String, bytes: ByteArray, mimeType: String, extension: String): String {
        require(bytes.isNotEmpty() && bytes.size <= 5 * 1024 * 1024) { tr("إيصال الدفع يجب ألا يتجاوز 5 ميغابايت") }
        require(mimeType in setOf("image/jpeg", "image/png", "image/webp")) { tr("صيغة الإيصال غير مدعومة") }
        require(matchesImageSignature(bytes, mimeType)) { tr("ملف الإيصال ليس صورة صالحة") }
        val userId = supabase.auth.currentUserOrNull()?.id ?: error(tr("يرجى تسجيل الدخول"))
        val ext = when (mimeType) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
        val path = "$userId/$orderId/${UUID.randomUUID()}.$ext"
        val type = when (mimeType) {
            "image/png" -> ContentType.Image.PNG
            "image/webp" -> ContentType.parse("image/webp")
            else -> ContentType.Image.JPEG
        }
        supabase.storage["payment-receipts"].upload(path, bytes) { contentType = type }
        return path
    }

    private fun matchesImageSignature(b: ByteArray, mime: String): Boolean = when (mime) {
        "image/jpeg" -> b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()
        "image/png" -> b.size > 8 && b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte()
        "image/webp" -> b.size > 12 && String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP"
        else -> false
    }

    override suspend fun submitOrderPayment(orderId: String, transactionHash: String, receiptPath: String): Boolean {
        val env = invokeGateway(
            "orders-gateway",
            buildJsonObject {
                put("action", "submit_payment")
                put("order_id", orderId)
                put("tx_ref", transactionHash.trim())
                put("receipt_path", receiptPath)
            }
        )
        return env.ok != false
    }

    override suspend fun purchaseServiceWithWallet(serviceId: String, requestId: String): WalletOrderResult =
        purchaseServiceWithWalletMonths(serviceId, requestId, 1)

    override suspend fun purchaseServiceWithWalletMonths(serviceId: String, requestId: String, months: Int): WalletOrderResult {
        require(months == 1 || months == 12) { tr("مدة الاشتراك غير مدعومة") }
        val env = invokeGateway(
            "orders-gateway",
            buildJsonObject {
                put("action", "create_wallet_order")
                put("service_id", serviceId)
                put("request_id", requestId)
                put("months", months)
            }
        )
        if (env.ok == false && !env.error.isNullOrBlank()) {
            error(env.error)
        }
        return WalletOrderResult(orderId = env.orderId ?: requestId)
    }

    @Serializable
    data class LiveDepositConfig(
        val usdtAddress: String? = null,
        val binanceAddresses: Map<String, String> = emptyMap(),
        val binanceNetwork: String? = null,
        val minDeposit: Double? = null,
        val networkWarning: String? = null,
        val shamAccount: String? = null,
        val shamName: String? = null,
        val loadError: String? = null
    )

    suspend fun getLiveDepositConfig(): LiveDepositConfig = runCatching {
        LiveDepositConfig(
            binanceNetwork = "BEP20 (BSC)",
            networkWarning = "الشبكة المتاحة للإيداع حالياً: BEP20 (BSC). أي شبكة أخرى ستؤدي لفقدان الأموال."
        )
    }.getOrElse { e ->
        AppLog.warn("Wallet", "deposit settings unavailable: ${e.javaClass.simpleName}", e)
        LiveDepositConfig(loadError = e.javaClass.simpleName)
    }

    override suspend fun createShamCashTopUp(paymentMethod: String, paidAmount: Double): String {
        val resp = SupabaseClientProvider.withAuth {
            supabase.functions.invoke(
                function = "shamcash-gateway",
                body = buildJsonObject {
                    put("action", "create_topup")
                    put("payment_method", paymentMethod)
                    put("paid_amount", paidAmount)
                }
            )
        }
        val parsed = rpcJson.decodeFromString<CreateShamCashResponse>(resp.bodyAsText())
        if (!parsed.ok || parsed.id.isBlank()) {
            error(parsed.error ?: tr("تعذر إنشاء طلب الشحن"))
        }
        return parsed.id
    }

    override suspend fun submitShamCashReceipt(
        requestId: String,
        bytes: ByteArray,
        mimeType: String,
        extension: String
    ): Boolean {
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val resp = SupabaseClientProvider.withAuth {
            supabase.functions.invoke(
                function = "shamcash-gateway",
                body = buildJsonObject {
                    put("action", "submit_receipt")
                    put("request_id", requestId)
                    put("receipt_base64", encoded)
                    put("mime_type", mimeType)
                    put("extension", extension)
                }
            )
        }
        return rpcJson.decodeFromString<SubmitShamCashResponse>(resp.bodyAsText()).ok
    }

    override suspend fun getMyShamCashTopUps(): List<ShamCashTopUp> {
        val resp = SupabaseClientProvider.withAuth {
            supabase.functions.invoke(
                function = "shamcash-gateway",
                body = buildJsonObject { put("action", "get_my_topups") }
            )
        }
        return rpcJson.decodeFromString<ShamCashTopUpsResponse>(resp.bodyAsText()).topups
    }
}
