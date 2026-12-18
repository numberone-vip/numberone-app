package com.numberone.numberone.presentation.viewmodel

import com.numberone.numberone.core.session.SessionEvents
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import com.numberone.numberone.core.error.AppError
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.di.AppContainer
import com.numberone.numberone.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class AppViewModel : ViewModel() {
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null); private set
    var wallet by mutableStateOf(Wallet()); private set
    var transactions by mutableStateOf<List<WalletTransaction>>(emptyList()); private set
    var deposits by mutableStateOf<List<WalletTopUp>>(emptyList()); private set
    var services by mutableStateOf<List<Service>>(emptyList()); private set
    var subscriptions by mutableStateOf<List<Subscription>>(emptyList()); private set
    var sms by mutableStateOf<List<SmsMessage>>(emptyList()); private set
    /** How many messages the user had seen when the inbox was last open. */
    var smsSeenCount by mutableStateOf(0); private set
    val unreadSmsCount: Int get() = (sms.size - smsSeenCount).coerceAtLeast(0)
    fun markSmsSeen() { smsSeenCount = sms.size }
    var history by mutableStateOf<List<Order>>(emptyList()); private set
    var selectedDeposit by mutableStateOf(""); private set
    var pendingOrder by mutableStateOf<PaymentOrderCreation?>(null); private set
    var shamTopUps by mutableStateOf<List<ShamCashTopUp>>(emptyList()); private set
    var shamSelected by mutableStateOf(""); private set

    // Input fields keep private backing properties. Public accessors are plain getters and
    // the setters are explicit functions, so no JVM setX() declaration can clash.
    private var _accessCode by mutableStateOf("")
    private var _amount by mutableStateOf("")
    private var _txHash by mutableStateOf("")
    private var _shamMethod by mutableStateOf("SHAM_CASH_SYP")
    private var _shamAmount by mutableStateOf("")

    val accessCode: String get() = _accessCode
    val amount: String get() = _amount
    val txHash: String get() = _txHash
    val shamMethod: String get() = _shamMethod
    val shamAmount: String get() = _shamAmount

    /** Idempotency keys for wallet purchases: reused on retry so a lost response can never double-charge. */
    private val walletRequestIds = mutableMapOf<String, String>()
    private val txHashRegex = Regex("^(0[xX])?[0-9a-fA-F]{64}$")

    /**
     * Background reads that are currently running, keyed by name. A new read with the same key is
     * skipped while the previous one is still in flight, so a slow network cannot pile up requests
     * from the wallet poll, resume refreshes and manual refreshes.
     */
    private val inFlight = mutableMapOf<String, Job>()

    fun fail(msg: String) { error = msg; message = null }

    /** Wipes every piece of per-user state (called on sign-out so the next account never sees it). */
    private fun clearSessionState() {
        // Cancel background reads first: a response that arrives after sign-out must not refill the next account's screens.
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        _shamMethod = "SHAM_CASH_SYP"; _shamAmount = ""; shamTopUps = emptyList(); shamSelected = ""
        wallet = Wallet(); transactions = emptyList(); deposits = emptyList(); services = emptyList()
        subscriptions = emptyList(); sms = emptyList(); smsSeenCount = 0; history = emptyList()
        _accessCode = ""; _amount = ""; _txHash = ""; selectedDeposit = ""; pendingOrder = null
        walletRequestIds.clear(); error = null; message = null
    }

    fun setAccessCode(v: String) { _accessCode = v }
    private fun normNum(v: String): String = com.numberone.numberone.presentation.util.normalizeDigits(v).replace('،', '.').replace(',', '.')
    fun setAmount(v: String) { _amount = normNum(v) }
    fun setShamMethod(v: String) { _shamMethod = v }
    fun setShamAmount(v: String) { _shamAmount = normNum(v) }
    fun selectSham(v: String) { shamSelected = v }
    fun setTxHash(v: String) { _txHash = v }
    fun selectDeposit(v: String) { selectedDeposit = v }

    /**
     * Silent background read with single-flight protection. If a read with [key] is already running,
     * this call is ignored: the running one will deliver fresh data, and the next poll tick will
     * start a new one once it finishes. The 20 s cap frees the slot even on a stalled connection.
     */
    private fun runSingleFlight(key: String, task: suspend () -> Unit) {
        if (inFlight[key]?.isActive == true) return
        inFlight[key] = viewModelScope.launch {
            try {
                withTimeout(20_000) { task() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.numberone.numberone.core.log.AppLog.warn("AppViewModel", "background read '$key' failed", e)
            }
        }
    }

    private fun run(timeoutMs: Long = 25_000L, task: suspend () -> Unit) {
        if (loading) { message = tr("جاري تنفيذ عملية حالياً، انتظر لحظة…"); return }
        // Set synchronously, before the coroutine starts: two taps in the same frame cannot both pass the check.
        loading = true; error = null; message = null
        viewModelScope.launch {
            try {
                withTimeout(timeoutMs) { task() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = ErrorMapper.toUserMessage(e)
                if (ErrorMapper.classify(e) == AppError.SessionExpired) SessionEvents.markExpired()
            } finally {
                loading = false
            }
        }
    }

    /** Read-only loads: they do not touch the shared busy flag, so opening a screen never blocks a user action. */
    private fun runRead(task: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withTimeout(25_000) { task() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = ErrorMapper.toUserMessage(e)
                if (ErrorMapper.classify(e) == AppError.SessionExpired) SessionEvents.markExpired()
            }
        }
    }

    fun refresh() = runSingleFlight("refresh") {
        val repo = AppContainer.walletRepository
        coroutineScope {
            val w = async { repo.getWallet().getOrThrow() }
            val t = async { repo.getTransactions().getOrThrow() }
            val d = async { repo.getMyTopUpRequests().getOrThrow() }
            val s = async { repo.getServices().getOrThrow() }
            val h = async { repo.getMyOrders().getOrThrow() }
            // Results are assigned together after every request succeeded, so the screen never shows a half-updated state.
            wallet = w.await(); transactions = t.await(); deposits = d.await(); services = s.await(); history = h.await()
        }
    }

    /**
     * Wallet data for the polling loop and resume refreshes. The four requests run in parallel
     * (a slow network costs one round-trip, not four), and a new call is skipped while one is in flight.
     */
    private fun syncTopUpBannerMessage(
        list: List<com.numberone.numberone.domain.model.ShamCashTopUp>
    ) {
        val currentMsg = message ?: return
        val low = currentMsg.lowercase()
        val isShamHint = "ارفع صورة الإيصال" in currentMsg || "upload the receipt image" in low || "تم رفع الإيصال" in currentMsg || "receipt uploaded" in low
        val isUsdtHint = "usdt" in low || "bep20" in low || "txhash" in low || "معاملة" in currentMsg || "قيد المراجعة" in currentMsg || "pending" in low
        if (!isShamHint && !isUsdtHint) return

        val latestSham = list.firstOrNull()
        val shamSt = latestSham?.status?.lowercase()?.trim().orEmpty()
        val latestDep = deposits.firstOrNull()
        val depSt = latestDep?.status?.lowercase()?.trim().orEmpty()

        val activeSt = if (isShamHint) shamSt else depSt
        if (activeSt in setOf("rejected", "declined")) {
            message = tr("تم رفض طلب الشحن. يمكنك إنشاء طلب جديد.")
        } else if (activeSt in setOf("cancelled", "approved", "completed", "confirmed", "credited")) {
            message = null
        }
    }

    fun loadWallet() = runSingleFlight("wallet") {
        val repo = AppContainer.walletRepository
        coroutineScope {
            val w = async { repo.getWallet().getOrThrow() }
            val t = async { repo.getTransactions().getOrThrow() }
            val d = async { repo.getMyTopUpRequests().getOrThrow() }
            val s = async { repo.getMyShamCashTopUps().getOrThrow() }
            val newTopUps = s.await(); val newDeps = d.await(); wallet = w.await(); transactions = t.await(); deposits = newDeps; shamTopUps = newTopUps; syncTopUpBannerMessage(newTopUps)
        }
    }

    /**
     * Immediate balance refresh after a deposit, purchase or call. A stale background poll is
     * cancelled first, so the fresh balance is never queued behind an old request.
     */
    fun refreshBalanceNow() {
        inFlight["wallet"]?.cancel()
        inFlight["wallet"] = viewModelScope.launch {
            try {
                withTimeout(15_000) { wallet = AppContainer.walletRepository.getWallet().getOrThrow() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.numberone.numberone.core.log.AppLog.warn("AppViewModel", "balance refresh failed", e)
            }
        }
    }

    /** Everything the main dashboard needs in one request (wallet, history and purchased numbers). */
    fun loadDashboard() = runSingleFlight("dashboard") {
        val repo = AppContainer.walletRepository
        coroutineScope {
            val w = async { repo.getWallet().getOrThrow() }
            val t = async { repo.getTransactions().getOrThrow() }
            val d = async { repo.getMyTopUpRequests().getOrThrow() }
            val s = async { repo.getMyShamCashTopUps().getOrThrow() }
            val h = async { repo.getMyOrders().getOrThrow() }
            val newTopUps = s.await(); val newDeps = d.await(); wallet = w.await(); transactions = t.await(); deposits = newDeps; shamTopUps = newTopUps; history = h.await(); syncTopUpBannerMessage(newTopUps)
        }
    }

    fun loadStore() { runRead { services = AppContainer.walletRepository.getServices().getOrThrow() } }

        var depositNetwork by mutableStateOf("BEP20")
        private set

    fun updateDepositNetwork(value: String) {
        depositNetwork = value
    }

    fun topUp() {
        val value = amount.trim().toDoubleOrNull()
        if (value == null || !value.isFinite() || value <= 0 || value > 100000) {
            error = tr("أدخل مبلغاً صحيحاً، بحد أقصى 100000 USDT"); return
        }
        run {
            val req = AppContainer.walletRepository.createTopUpRequest(com.numberone.numberone.domain.model.CreateWalletTopUp(amount = value, network = depositNetwork)).getOrThrow()
            selectedDeposit = req.id
            deposits = AppContainer.walletRepository.getMyTopUpRequests().getOrThrow()
            message = tr("أرسل المبلغ بالضبط كما يظهر، عبر شبكة BEP20، ثم اضغط «تحقق من الإيداع».")
        }
    }

    /** Automatic matching: the server finds the Binance deposit by unique amount, so no TXID is needed. */
    fun checkDeposit() {
        val id = selectedDeposit
        if (id.isBlank()) { error = tr("اختر طلب الإيداع أولاً"); return }
        run {
            val response = AppContainer.walletRepository.verifyDeposit(id, "").getOrThrow()
            message = response
            coroutineScope {
                val d = async { AppContainer.walletRepository.getMyTopUpRequests().getOrThrow() }
                val w = async { AppContainer.walletRepository.getWallet().getOrThrow() }
                deposits = d.await(); wallet = w.await()
            }
        }
    }

    fun submitDeposit() {
        val id = selectedDeposit
        if (id.isBlank()) { error = tr("اختر طلب الإيداع أولاً"); return }
        if (!txHashRegex.matches(txHash.trim())) { error = tr("أدخل رقم معاملة صالحاً من 64 خانة"); return }
        run {
            AppContainer.walletRepository.submitDepositTransaction(id, txHash).getOrThrow()
            val response = AppContainer.walletRepository.verifyDeposit(id, txHash).getOrThrow()
            message = response
            coroutineScope {
                val d = async { AppContainer.walletRepository.getMyTopUpRequests().getOrThrow() }
                val w = async { AppContainer.walletRepository.getWallet().getOrThrow() }
                deposits = d.await(); wallet = w.await()
            }
        }
    }

    fun createShamTopUp() {
        val v = shamAmount.trim().toDoubleOrNull()
        if (v == null || !v.isFinite() || v <= 0) {
            error = tr("أدخل مبلغاً صحيحاً")
            return
        }

        val method = shamMethod
        run {
            try {
                val repo = AppContainer.walletRepository
                val id = repo.createShamCashTopUp(method, v).getOrThrow()
                shamSelected = id
                _shamAmount = ""
                shamTopUps = repo.getMyShamCashTopUps().getOrThrow()
                message = tr("تم إنشاء الطلب. حوّل المبلغ عبر شام كاش ثم ارفع صورة الإيصال لهذا الطلب.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.numberone.numberone.core.log.AppLog.error(
                    "Wallet",
                    "Sham Cash top-up flow failed",
                    e
                )
                throw e
            }
        }
    }

    fun submitShamReceipt(bytes: ByteArray, mimeType: String, extension: String) {
        val id = shamSelected
        if (id.isBlank()) { error = tr("اختر طلب شام كاش أولاً"); return }
        run {
            val repo = AppContainer.walletRepository
            repo.submitShamCashReceipt(id, bytes, mimeType, extension).getOrThrow()
            shamSelected = ""
            shamTopUps = repo.getMyShamCashTopUps().getOrThrow()
            message = tr("تم إرسال الإيصال. الطلب قيد المراجعة من الإدارة.")
        }
    }

    fun buy(serviceId: String, months: Int = 1) {
        // Longer limit: 5SIM purchases can take a while on slow networks; the server may complete them.
        run(timeoutMs = 55_000L) {
            val reqKey = "$serviceId:$months"
            val requestId = walletRequestIds.getOrPut(reqKey) { java.util.UUID.randomUUID().toString() }
            val result = try {
                AppContainer.walletRepository.purchaseServiceWithWalletMonths(serviceId, requestId, months).getOrThrow()
            } catch (e: Exception) {
                // Insufficient balance is a final outcome for this attempt: the next try is a new purchase.
                if (ErrorMapper.classify(e) == AppError.InsufficientBalance) walletRequestIds.remove(reqKey)
                throw e
            }
            walletRequestIds.remove(reqKey)
            message = trf("تم إنشاء الطلب {0} وخُصم المبلغ من محفظتك بنجاح", result.orderId)
            coroutineScope {
                val w = async { AppContainer.walletRepository.getWallet().getOrThrow() }
                val t = async { AppContainer.walletRepository.getTransactions().getOrThrow() }
                wallet = w.await(); transactions = t.await()
            }
        }
    }

    fun cancelPendingOrder() { pendingOrder = null; _txHash = ""; message = tr("تم إلغاء الطلب") }
    fun cancelSelectedDeposit() { selectedDeposit = ""; shamSelected = ""; message = tr("تم إلغاء المعاملة") }
    fun createManualOrder(serviceId: String, months: Int = 1) {
        run {
            pendingOrder = AppContainer.walletRepository.createOrderWithMonths(serviceId, months).getOrThrow()
            val order = pendingOrder
            message = trf("حوّل {0} {1} إلى عنوان المحفظة أدناه، ثم أرسل صورة الإيصال ورقم المعاملة خلال 20 دقيقة.", order?.price, order?.currency)
        }
    }

    fun submitManualOrder(bytes: ByteArray, mimeType: String, extension: String) {
        val order = pendingOrder
        if (order == null) { error = tr("أنشئ طلب الدفع أولاً، ثم أرسل الإيصال"); return }
        if (!txHashRegex.matches(txHash.trim())) { error = tr("أدخل رقم معاملة صالحاً من 64 خانة قبل رفع الإيصال"); return }
        run {
            val path = AppContainer.walletRepository.uploadReceipt(order.orderId, bytes, mimeType, extension).getOrThrow()
            AppContainer.walletRepository.submitOrderPayment(order.orderId, txHash, path).getOrThrow()
            message = tr("تم إرسال إثبات الدفع. طلبك قيد المراجعة الآن.")
            pendingOrder = null
            _txHash = ""
            history = AppContainer.walletRepository.getMyOrders().getOrThrow()
        }
    }

    /** True when [value] is a 64-hex-character transaction hash, with or without a 0x prefix. */
    fun isValidTxHash(value: String): Boolean = txHashRegex.matches(value.trim())

    /**
     * Attaches a payment receipt to an EXISTING open order from the purchase-history screen.
     * It makes the same two repository calls as [submitManualOrder] (upload the receipt, then
     * submit the payment for review), so the server-side payment approval flow is unchanged.
     */
    fun submitReceiptForOrder(orderId: String, txHash: String, bytes: ByteArray, mimeType: String, extension: String) {
        if (orderId.isBlank()) { error = tr("طلب غير صالح"); return }
        if (!isValidTxHash(txHash)) { error = tr("أدخل رقم معاملة صالحاً من 64 خانة قبل رفع الإيصال"); return }
        run {
            val path = AppContainer.walletRepository.uploadReceipt(orderId, bytes, mimeType, extension).getOrThrow()
            AppContainer.walletRepository.submitOrderPayment(orderId, txHash.trim(), path).getOrThrow()
            message = tr("تم إرسال إثبات الدفع. طلبك قيد المراجعة الآن.")
            history = AppContainer.walletRepository.getMyOrders().getOrThrow()
        }
    }

    fun loadSubscriptionById(subscriptionId: String) {
        val cleanId = subscriptionId.trim()
        if (cleanId.isBlank()) { error = tr("أدخل معرّف الاشتراك (UUID)"); return }
        runRead {
            val sub = AppContainer.subscriptionRepository.getSubscriptionById(cleanId)
            if (sub == null) {
                message = tr("لم يتم العثور على اشتراك بهذا المعرّف")
            } else {
                subscriptions = listOf(sub) + subscriptions.filterNot { it.id == sub.id || it.phoneNumber == sub.phoneNumber }
                message = tr("تم تحديث بيانات الاشتراك بنجاح")
            }
        }
    }

    fun access() {
        val code = accessCode.trim()
        if (code.isBlank()) { error = tr("أدخل رمز الوصول"); return }
        run {
            val sub = AppContainer.subscriptionRepository.getSubscription(code)
            subscriptions = if (sub == null) emptyList() else listOf(sub)
            sms = AppContainer.subscriptionRepository.getMySms(code)
            if (sub == null) message = tr("لم يتم العثور على اشتراك بهذا الرمز")
        }
    }

    fun loadHistory() { runRead { history = AppContainer.walletRepository.getMyOrders().getOrThrow() } }

    /** Local sign-out always completes, even when the network call fails, so the device never keeps the old account on screen. */
    fun signOut(onDone: () -> Unit) {
        viewModelScope.launch {
            runCatching { AppContainer.userRepository.signOut() }
            clearSessionState()
            onDone()
        }
    }
}

