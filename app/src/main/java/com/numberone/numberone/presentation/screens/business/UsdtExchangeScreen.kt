package com.numberone.numberone.presentation.screens.business

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.wallet.UsdtConfig
import com.numberone.numberone.data.remote.wallet.UsdtExchangeRemote
import com.numberone.numberone.data.remote.wallet.UsdtOrder
import com.numberone.numberone.data.remote.wallet.UsdtOverview
import com.numberone.numberone.data.remote.wallet.UsdtResult
import com.numberone.numberone.data.remote.wallet.UsdtSellTicket
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val NoGold = Color(0xFFD4AF37)
private val NoGoldSoft = NoGold.copy(alpha = 0.16f)
private val NoGoldBorder = NoGold.copy(alpha = 0.45f)
private val NoOnGold = Color(0xFF1A1400)
private val CardShape = RoundedCornerShape(20.dp)
private val PillShape = RoundedCornerShape(50)

private val TRC20_RE = Regex("^T[1-9A-HJ-NP-Za-km-z]{33}$")
private val BEP20_RE = Regex("^0x[0-9a-fA-F]{40}$")

/** Failures where the server did not create an order, so a fresh idempotency key is safe. NETWORK/INTERNAL_ERROR are ambiguous: keep the key. */
private val AMBIGUOUS_CODES = setOf("NETWORK", "INTERNAL_ERROR")

private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)

private fun parseAmount(text: String): Double? {
    val t = text.trim().replace(',', '.')
    if (t.isEmpty()) return null
    val bd = t.toBigDecimalOrNull() ?: return null
    if (bd.scale() > 2 || bd.signum() <= 0) return null
    return bd.toDouble()
}

private fun addressValid(network: String, address: String): Boolean =
    if (network == "TRC20") TRC20_RE.matches(address.trim()) else BEP20_RE.matches(address.trim())

private data class BuyQuote(val receive: Double, val margin: Double, val fee: Double, val total: Double)

/** Same formula as the server: ceil((amount + amount*margin% + fee) to 2 decimals). */
private fun buyQuote(amount: Double, marginPct: Double, fee: Double): BuyQuote {
    val amt = BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP)
    val margin = amt.multiply(BigDecimal.valueOf(marginPct)).divide(BigDecimal(100), 8, RoundingMode.HALF_UP)
    val total = amt.add(margin).add(BigDecimal.valueOf(fee)).setScale(2, RoundingMode.CEILING)
    return BuyQuote(amt.toDouble(), margin.toDouble(), fee, total.toDouble())
}

private fun sellEstimate(amount: Double, marginPct: Double): Double {
    val credit = BigDecimal.valueOf(amount)
        .multiply(BigDecimal.ONE.subtract(BigDecimal.valueOf(marginPct).divide(BigDecimal(100), 8, RoundingMode.HALF_UP)))
        .setScale(2, RoundingMode.FLOOR)
    return credit.toDouble()
}

private fun usdtError(code: String): String = when (code) {
    "INSUFFICIENT_BALANCE" -> tr("رصيدك غير كافٍ لإتمام العملية.")
    "INVALID_ADDRESS" -> tr("عنوان المحفظة غير صحيح لهذه الشبكة.")
    "INVALID_AMOUNT", "INVALID_INPUT" -> tr("المبلغ خارج الحدود المسموحة.")
    "RATE_LIMITED" -> tr("محاولات كثيرة، انتظر قليلاً ثم أعد المحاولة.")
    "USER_DAILY_LIMIT", "DAILY_LIMIT" -> tr("تجاوزت الحد اليومي المسموح، حاول لاحقاً.")
    "SERVICE_DISABLED" -> tr("هذه الخدمة غير متاحة حالياً.")
    "MAINTENANCE" -> tr("التطبيق في وضع الصيانة حالياً، حاول لاحقاً.")
    "TOO_MANY_OPEN_ORDERS" -> tr("لديك طلبات بيع مفتوحة كثيرة، أكملها أو انتظر انتهاءها.")
    "UNAUTHENTICATED" -> tr("انتهت الجلسة، سجّل الدخول مرة أخرى.")
    "ORDER_REFUNDED" -> tr("لم يكتمل الطلب وأُعيد المبلغ إلى رصيدك.")
    else -> tr("تعذّر إتمام العملية، حاول مرة أخرى لاحقاً.")
}

private fun statusLabel(o: UsdtOrder): String = when (o.status) {
    "debited", "submitting" -> tr("قيد التنفيذ")
    "manual_review" -> tr("بانتظار مراجعة الإدارة")
    "submitted", "unknown" -> tr("قيد الإرسال على الشبكة")
    "completed" -> tr("مكتمل")
    "refunded" -> tr("أُعيد المبلغ")
    "awaiting_deposit" -> tr("بانتظار التحويل")
    "credited" -> tr("تمت الإضافة إلى الرصيد")
    "expired" -> tr("منتهي")
    else -> o.status
}

@Composable
fun UsdtExchangeScreen(onBack: () -> Unit, onTopUp: () -> Unit, balanceUsdt: Double? = null, isGuestMode: Boolean = false, onRequireAuth: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var overview by remember { mutableStateOf<UsdtOverview?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(0) }

    // buy
    var buyAmount by rememberSaveable { mutableStateOf("") }
    var buyNetwork by rememberSaveable { mutableStateOf("TRC20") }
    var buyAddress by rememberSaveable { mutableStateOf("") }
    var buying by remember { mutableStateOf(false) }
    var buyMessage by remember { mutableStateOf<String?>(null) }
    var buyMessageIsError by remember { mutableStateOf(false) }
    var confirmBuy by remember { mutableStateOf(false) }
    var requestKey by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var trackedOrder by remember { mutableStateOf<String?>(null) }

    // sell
    var sellAmount by rememberSaveable { mutableStateOf("") }
    var sellNetwork by rememberSaveable { mutableStateOf("TRC20") }
    var creatingSell by remember { mutableStateOf(false) }
    var ticket by remember { mutableStateOf<UsdtSellTicket?>(null) }
    var txidText by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var sellMessage by remember { mutableStateOf<String?>(null) }
    var sellMessageIsError by remember { mutableStateOf(false) }

    suspend fun refresh() {
        when (val r = UsdtExchangeRemote.overview()) {
            is UsdtResult.Ok -> { overview = r.value; loadError = null }
            is UsdtResult.Fail -> loadError = usdtError(r.code)
        }
        loading = false
    }

    LaunchedEffect(Unit) { refresh() }

    // After a purchase: follow the order until it is completed or refunded.
    LaunchedEffect(trackedOrder) {
        val id = trackedOrder ?: return@LaunchedEffect
        repeat(40) {
            delay(10_000)
            val r = UsdtExchangeRemote.orderStatus(id)
            if (r is UsdtResult.Ok && r.value.status in setOf("completed", "refunded")) {
                refresh()
                trackedOrder = null
                return@LaunchedEffect
            }
        }
        trackedOrder = null
    }

    // While a sell order is open: look for the deposit automatically every 15 seconds.
    LaunchedEffect(ticket?.orderId) {
        val id = ticket?.orderId ?: return@LaunchedEffect
        while (true) {
            delay(15_000)
            val r = UsdtExchangeRemote.sellCheck(id, null)
            if (r is UsdtResult.Ok && r.value.status == "credited") {
                sellMessage = tr("وصل تحويلك وتمت إضافة الرصيد إلى محفظتك.")
                sellMessageIsError = false
                ticket = null
                refresh()
                return@LaunchedEffect
            }
            if (r is UsdtResult.Ok && r.value.status in setOf("expired")) {
                ticket = null
                return@LaunchedEffect
            }
        }
    }

    fun copy(label: String, value: String) {
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, "$label ${tr("تم نسخه")}", Toast.LENGTH_SHORT).show()
    }

    val cfg: UsdtConfig? = overview?.config
    val balance: Double? = overview?.balanceUsdt ?: balanceUsdt

    NOScaffold(title = tr("بيع وشراء USDT"), onBack = onBack) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                tr("اشترِ USDT حقيقية إلى محفظتك الخارجية من رصيدك، أو بِع USDT بتحويلها إلينا فيُضاف رصيدها إلى محفظتك في التطبيق."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // balance
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(NoGoldSoft)
                    .border(BorderStroke(1.dp, NoGoldBorder), CardShape)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("رصيدك في التطبيق"), style = MaterialTheme.typography.labelMedium)
                    Text(
                        if (balance != null) "${fmt(balance)} USDT" else "—",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Black,
                    )
                }
                TextButton(onClick = { if (isGuestMode) onRequireAuth?.invoke() else onTopUp() }) { Text(tr("شحن الرصيد"), color = NoGold) }
            }

            if (loading && overview == null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NoGold)
                }
            }
            loadError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { loading = true; scope.launch { refresh() } }) { Text(tr("إعادة المحاولة")) }
            }

            if (cfg != null) {
                // tabs
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TabPill(tr("شراء USDT"), tab == 0, { tab = 0 }, Modifier.weight(1f))
                    TabPill(tr("بيع USDT"), tab == 1, { tab = 1 }, Modifier.weight(1f))
                }

                if (tab == 0) {
                    // ---------------- BUY ----------------
                    if (!cfg.buyEnabled) {
                        NoticeCard(tr("شراء USDT غير متاح حالياً."))
                    } else {
                        val amount = parseAmount(buyAmount)
                        val fee = if (buyNetwork == "TRC20") cfg.feeTrc20 else cfg.feeBep20
                        val quote = if (amount != null) buyQuote(amount, cfg.buyMarginPct, fee) else null
                        val amountInRange = amount != null && amount >= cfg.buyMin && amount <= cfg.buyMax
                        val addrOk = addressValid(buyNetwork, buyAddress)
                        val enough = quote != null && balance != null && balance >= quote.total
                        val canBuy = amountInRange && addrOk && enough && !buying

                        SectionTitle(tr("الشبكة"))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            TabPill("TRC20 (TRON)", buyNetwork == "TRC20", { buyNetwork = "TRC20" }, Modifier.weight(1f))
                            TabPill("BEP20 (BSC)", buyNetwork == "BEP20", { buyNetwork = "BEP20" }, Modifier.weight(1f))
                        }

                        OutlinedTextField(
                            value = buyAmount,
                            onValueChange = { buyAmount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(10) },
                            label = { Text(tr("الكمية (USDT)")) },
                            supportingText = { Text("${tr("من")} ${fmt(cfg.buyMin)} ${tr("إلى")} ${fmt(cfg.buyMax)} USDT") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = buyAddress,
                            onValueChange = { buyAddress = it.trim().take(64) },
                            label = { Text(tr("عنوان محفظتك") + " ($buyNetwork)") },
                            isError = buyAddress.isNotBlank() && !addrOk,
                            supportingText = {
                                if (buyAddress.isNotBlank() && !addrOk) Text(tr("العنوان لا يطابق الشبكة المختارة"))
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (quote != null && amountInRange) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CardShape)
                                    .border(BorderStroke(1.dp, NoGoldBorder), CardShape)
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SummaryLine(tr("ستستلم"), "${fmt(quote.receive)} USDT")
                                SummaryLine(tr("عمولة التطبيق"), "${fmt(quote.margin)} USDT")
                                SummaryLine(tr("رسوم الشبكة"), "${fmt(quote.fee)} USDT")
                                HorizontalDivider()
                                SummaryLine(tr("يُخصم من رصيدك"), "${fmt(quote.total)} USDT", emphasized = true)
                            }
                            if (balance != null && !enough) {
                                Text(tr("رصيدك غير كافٍ لهذه الكمية."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        } else if (buyAmount.isNotBlank()) {
                            Text(tr("أدخل كمية صحيحة (رقمان عشريان كحد أقصى) ضمن الحدود."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }

                        buyMessage?.let { MessageText(it, buyMessageIsError) }

                        Button(
                            onClick = { confirmBuy = true },
                            enabled = canBuy,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
                        ) {
                            if (buying) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = NoOnGold)
                            else Text(tr("شراء USDT"), fontWeight = FontWeight.Black)
                        }

                        if (confirmBuy && quote != null) {
                            AlertDialog(
                                onDismissRequest = { confirmBuy = false },
                                title = { Text(tr("تأكيد الشراء")) },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SummaryLine(tr("الكمية"), "${fmt(quote.receive)} USDT")
                                        SummaryLine(tr("الشبكة"), buyNetwork)
                                        SummaryLine(tr("يُخصم"), "${fmt(quote.total)} USDT", emphasized = true)
                                        Text(tr("إلى العنوان:"), style = MaterialTheme.typography.labelMedium)
                                        SelectionContainer { Text(buyAddress.trim(), style = MaterialTheme.typography.bodySmall) }
                                        Text(
                                            tr("التحويل على البلوكتشين لا يمكن التراجع عنه. تأكد أن العنوان يخص الشبكة المختارة، فالإرسال لشبكة خاطئة قد يضيّع المبلغ."),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        confirmBuy = false
                                        val a = parseAmount(buyAmount) ?: return@TextButton
                                        if (isGuestMode) { onRequireAuth?.invoke(); return@TextButton }
                                        scope.launch {
                                            buying = true
                                            buyMessage = null
                                            when (val res = UsdtExchangeRemote.buy(a, buyNetwork, buyAddress.trim(), requestKey)) {
                                                is UsdtResult.Ok -> {
                                                    val st = res.value.status
                                                    buyMessage = when (st) {
                                                        "completed" -> tr("تم إرسال USDT إلى محفظتك.")
                                                        "manual_review" -> tr("طلبك كبير وهو بانتظار موافقة الإدارة. سيُرسل المبلغ بعد الموافقة أو يُعاد رصيدك.")
                                                        "refunded" -> tr("لم يكتمل الطلب وأُعيد المبلغ إلى رصيدك.")
                                                        else -> tr("تم خصم المبلغ وجارٍ إرسال USDT إلى محفظتك. يستغرق ذلك دقائق عادةً.")
                                                    }
                                                    buyMessageIsError = st == "refunded"
                                                    requestKey = UUID.randomUUID().toString()
                                                    buyAmount = ""
                                                    if (st != "completed" && st != "refunded" && res.value.orderId.isNotBlank()) trackedOrder = res.value.orderId
                                                    refresh()
                                                }
                                                is UsdtResult.Fail -> {
                                                    buyMessage = usdtError(res.code)
                                                    buyMessageIsError = true
                                                    if (res.code !in AMBIGUOUS_CODES) requestKey = UUID.randomUUID().toString()
                                                    if (res.code in AMBIGUOUS_CODES) refresh()
                                                }
                                            }
                                            buying = false
                                        }
                                    }) { Text(tr("تأكيد الشراء"), color = NoGold, fontWeight = FontWeight.Bold) }
                                },
                                dismissButton = { TextButton(onClick = { confirmBuy = false }) { Text(tr("إلغاء")) } },
                            )
                        }
                    }
                } else {
                    // ---------------- SELL ----------------
                    if (!cfg.sellEnabled) {
                        NoticeCard(tr("بيع USDT غير متاح حالياً."))
                    } else if (ticket == null) {
                        val amount = parseAmount(sellAmount)
                        val inRange = amount != null && amount >= cfg.sellMin && amount <= cfg.sellMax

                        SectionTitle(tr("الشبكة التي سترسل عليها"))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            TabPill("TRC20 (TRON)", sellNetwork == "TRC20", { sellNetwork = "TRC20" }, Modifier.weight(1f))
                            TabPill("BEP20 (BSC)", sellNetwork == "BEP20", { sellNetwork = "BEP20" }, Modifier.weight(1f))
                        }
                        OutlinedTextField(
                            value = sellAmount,
                            onValueChange = { sellAmount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(10) },
                            label = { Text(tr("الكمية التي تريد بيعها (USDT)")) },
                            supportingText = { Text("${tr("من")} ${fmt(cfg.sellMin)} ${tr("إلى")} ${fmt(cfg.sellMax)} USDT") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (amount != null && inRange) {
                            Text(
                                "${tr("تقريباً سيُضاف إلى رصيدك")}: ${fmt(sellEstimate(amount, cfg.sellMarginPct))} USDT",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            tr("سنعطيك عنواناً ومبلغاً دقيقاً لتحويله. المبلغ الدقيق هو ما يربط تحويلك بحسابك."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        sellMessage?.let { MessageText(it, sellMessageIsError) }
                        Button(
                            onClick = {
                                val a = parseAmount(sellAmount) ?: return@Button
                                if (isGuestMode) { onRequireAuth?.invoke(); return@Button }
                                scope.launch {
                                    creatingSell = true
                                    sellMessage = null
                                    when (val res = UsdtExchangeRemote.sellCreate(a, sellNetwork)) {
                                        is UsdtResult.Ok -> { ticket = res.value; txidText = ""; sellAmount = "" }
                                        is UsdtResult.Fail -> { sellMessage = usdtError(res.code); sellMessageIsError = true }
                                    }
                                    creatingSell = false
                                }
                            },
                            enabled = inRange && !creatingSell,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
                        ) {
                            if (creatingSell) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = NoOnGold)
                            else Text(tr("إنشاء طلب بيع"), fontWeight = FontWeight.Black)
                        }
                    } else {
                        ticket?.let { t ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CardShape)
                                    .border(BorderStroke(1.dp, NoGoldBorder), CardShape)
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(tr("حوّل المبلغ التالي بالضبط"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                                CopyRow(tr("العملة"), "USDT", onCopy = null)
                                CopyRow(tr("الشبكة"), t.network, onCopy = null)
                                CopyRow(tr("العنوان"), t.address) { copy(tr("العنوان"), t.address) }
                                CopyRow(tr("المبلغ الدقيق (USDT)"), fmt(t.amountToSend)) { copy(tr("المبلغ"), fmt(t.amountToSend)) }
                                HorizontalDivider()
                                
                                // QR Code for the address
                                val qrBmp = remember(t.address) { 
                                    try { com.numberone.numberone.core.util.QrCode.generate(t.address) } catch (e: Exception) { null }
                                }
                                if (qrBmp != null) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(180.dp)
                                                .background(Color.White, CardShape)
                                                .padding(10.dp)
                                        ) {
                                            Image(
                                                bitmap = qrBmp,
                                                contentDescription = "${t.network} QR Code",
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                }
                                
                                SummaryLine(tr("سيُضاف إلى رصيدك"), "${fmt(t.creditUsdt)} USDT", emphasized = true)
                                Text(
                                    tr("أرسل هذا المبلغ تماماً وعلى هذه الشبكة فقط. أي مبلغ مختلف أو شبكة أخرى لن يُضاف تلقائياً وقد يضيع. الطلب صالح لمدة") +
                                        " ${cfg.sellTtlMinutes} " + tr("دقيقة") + ".",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    tr("نتحقق من وصول التحويل تلقائياً، ويُضاف الرصيد بعد تأكيد الشبكة."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedTextField(
                                    value = txidText,
                                    onValueChange = { txidText = it.trim().take(80) },
                                    label = { Text(tr("رقم العملية TxID (اختياري)")) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                sellMessage?.let { MessageText(it, sellMessageIsError) }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            checking = true
                                            sellMessage = null
                                            when (val res = UsdtExchangeRemote.sellCheck(t.orderId, txidText)) {
                                                is UsdtResult.Ok -> when (res.value.status) {
                                                    "credited" -> {
                                                        sellMessage = tr("وصل تحويلك وتمت إضافة الرصيد إلى محفظتك.")
                                                        sellMessageIsError = false
                                                        ticket = null
                                                        refresh()
                                                    }
                                                    "confirming" -> { sellMessage = tr("وصل التحويل وننتظر تأكيد الشبكة، سيُضاف الرصيد تلقائياً."); sellMessageIsError = false }
                                                    "expired" -> { sellMessage = tr("انتهت صلاحية الطلب."); sellMessageIsError = true; ticket = null }
                                                    else -> { sellMessage = tr("لم نجد التحويل بعد. إن أرسلته للتو فانتظر دقيقة ثم أعد التحقق."); sellMessageIsError = false }
                                                }
                                                is UsdtResult.Fail -> { sellMessage = usdtError(res.code); sellMessageIsError = true }
                                            }
                                            checking = false
                                        }
                                    },
                                    enabled = !checking,
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
                                ) {
                                    if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = NoOnGold)
                                    else Text(tr("تحقق من التحويل الآن"), fontWeight = FontWeight.Bold)
                                }
                                TextButton(onClick = { ticket = null; sellMessage = null }, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("إخفاء هذا الطلب"))
                                }
                            }
                        }
                    }
                }

                // ---------------- ORDERS ----------------
                val orders = overview?.orders.orEmpty()
                if (orders.isNotEmpty()) {
                    SectionTitle(tr("آخر العمليات"))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        orders.take(10).forEach { o -> OrderRow(o) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black)
}

@Composable
private fun NoticeCard(text: String) {
    Text(
        text,
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(NoGoldSoft)
            .padding(16.dp),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun MessageText(text: String, isError: Boolean) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun TabPill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(PillShape)
            .background(if (selected) NoGold else Color.Transparent)
            .border(BorderStroke(1.dp, if (selected) NoGold else NoGoldBorder), PillShape)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) NoOnGold else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SummaryLine(label: String, value: String, emphasized: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = if (emphasized) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = if (emphasized) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasized) FontWeight.Black else FontWeight.SemiBold,
        )
    }
}

@Composable
private fun CopyRow(label: String, value: String, onCopy: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold) }
        }
        if (onCopy != null) {
            IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = NoGold) }
        }
    }
}

@Composable
private fun OrderRow(o: UsdtOrder) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(BorderStroke(1.dp, NoGoldBorder), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                (if (o.side == "buy") tr("شراء") else tr("بيع")) + " ${fmt(o.amountUsdt)} USDT · ${o.network}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(statusLabel(o), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val money = if (o.side == "buy") o.totalDebitUsdt?.let { "-${fmt(it)}" } else o.creditUsdt?.let { "+${fmt(it)}" }
        if (money != null && o.status != "refunded" && o.status != "expired") {
            Text("$money USDT", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Black)
        }
    }
}
