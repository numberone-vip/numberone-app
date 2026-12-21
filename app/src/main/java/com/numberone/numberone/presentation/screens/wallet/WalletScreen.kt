package com.numberone.numberone.presentation.screens.wallet

import com.numberone.numberone.core.ui.layeredGlass

import androidx.lifecycle.repeatOnLifecycle

import com.numberone.numberone.core.theme.NumberOneColors
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.HorizontalDivider
import com.numberone.numberone.core.components.CopyIconButton
import com.numberone.numberone.core.components.ExpiryCountdown
import com.numberone.numberone.core.util.parseInstantOrNull
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.BalanceHeroCard
import com.numberone.numberone.core.components.BinanceBrandHeader
import com.numberone.numberone.core.components.BinanceLogo
import com.numberone.numberone.core.components.BinanceYellow
import com.numberone.numberone.core.components.ShamCashBrandHeader
import com.numberone.numberone.core.components.ShamCashGreen
import com.numberone.numberone.core.components.ShamCashLogo
import com.numberone.numberone.core.components.ChoicePill
import com.numberone.numberone.core.components.CopyRow
import com.numberone.numberone.core.components.EmptyState
import com.numberone.numberone.core.components.FeedbackBanner
import com.numberone.numberone.core.components.IconBadge
import com.numberone.numberone.core.components.NOButton
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.components.NoticeBanner
import com.numberone.numberone.core.components.PaymentMethodCard
import com.numberone.numberone.core.components.PaymentStepHeader
import com.numberone.numberone.core.components.ReceiptDropZone
import com.numberone.numberone.core.components.ReceiptPreviewCard
import com.numberone.numberone.core.components.RoyalButton
import com.numberone.numberone.core.components.RoyalTextField
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.components.StatusChip
import com.numberone.numberone.core.components.StatusTone
import com.numberone.numberone.core.components.WarningStrip
import com.numberone.numberone.core.components.dangerColor
import com.numberone.numberone.core.components.formatAmount
import com.numberone.numberone.core.components.formatDateTime
import com.numberone.numberone.core.components.isValidTxId
import com.numberone.numberone.core.components.ltr
import com.numberone.numberone.core.components.rememberReceiptPicker
import com.numberone.numberone.core.components.statusTone
import com.numberone.numberone.core.components.successColor
import com.numberone.numberone.core.util.PaymentConfig
import com.numberone.numberone.core.util.ReceiptFile
import com.numberone.numberone.domain.model.ShamCashTopUp
import com.numberone.numberone.domain.model.WalletTopUp
import com.numberone.numberone.domain.model.WalletTransaction
import com.numberone.numberone.domain.model.isOpenStatus
import com.numberone.numberone.presentation.viewmodel.AppViewModel
import com.numberone.numberone.core.components.rememberReceiptBitmap

private const val TX_PREVIEW_COUNT = 8
private val BinanceGold = BinanceYellow

// ---------------------------------------------------------------------------
// Royal wallet surfaces: gold-tinted panels for the active step and the
// balance-style figures, card gradient for everything else.
// ---------------------------------------------------------------------------

/** Soft gold wash over the card gradient, used for the figure a customer must act on. */
private val GoldTintBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldMid.copy(alpha = 0.18f), NumberOneColors.Onyx)
)

/** Gold hairline for active and highlighted panels. */
private val GoldEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldLight.copy(alpha = 0.55f), NumberOneColors.GoldDeep.copy(alpha = 0.35f))
)

/** Subtle hairline for ordinary panels. */
private val PanelEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldDeep.copy(alpha = 0.30f), NumberOneColors.DarkBorder)
)

/** Gold-tinted rounded panel: the amount, the active request, the selected deposit. */
@Composable
private fun GoldPanel(
    modifier: Modifier = Modifier,
    highlighted: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (highlighted) GoldTintBrush else NumberOneColors.CardGradient)
            .border(1.dp, if (highlighted) GoldEdgeBrush else PanelEdgeBrush, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = 18.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content
    )
}

/** Card-gradient panel with a gold edge, used for upload areas and previews. */
@Composable
private fun RoyalPanel(
    modifier: Modifier = Modifier,
    radius: androidx.compose.ui.unit.Dp = 18.dp,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(radius)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, PanelEdgeBrush, shape),
        contentAlignment = Alignment.Center
    ) { content() }
}

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

@Composable
fun WalletScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                vm.loadWallet()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Polls only while the screen is STARTED, so a backgrounded app stops hitting the network.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                vm.loadWallet()
                kotlinx.coroutines.delay(8_000L)
            }
        }
    }

    var method by rememberSaveable { mutableIntStateOf(0) }
    var receiptTargetId by remember { mutableStateOf<String?>(null) }
    var pendingReceipt by remember { mutableStateOf<ReceiptFile?>(null) }
    var showAllTx by remember { mutableStateOf(false) }
    var showTransfer by remember { mutableStateOf(false) }
    var txFilter by rememberSaveable { mutableIntStateOf(TX_ALL) }

    val pickReceipt = rememberReceiptPicker(
        onPicked = { pendingReceipt = it },
        onError = { vm.fail(it) }
    )

    // The local copy is only dropped once the server confirms it holds the receipt, so a failed
    // upload keeps the preview on screen and the customer can simply press send again.
    LaunchedEffect(vm.shamTopUps) {
        val target = receiptTargetId
        if (target != null && vm.shamTopUps.firstOrNull { it.id == target }?.receiptPath != null) {
            pendingReceipt = null
            receiptTargetId = null
        }
    }

    NOScaffold(title = tr("المحفظة"), onBack = onBack) {
        BalanceHeroCard(
            label = tr("رصيدك المتاح"),
            amount = ltr("${formatAmount(vm.wallet.balance)} ${vm.wallet.currency}"),
            footer = {
                // Frosted-glass badge with a subtle light edge.
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f))
                ) {
                    Text(
                        tr("الشحن عبر شبكة BEP20 أو شام كاش"),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        )

        RoyalButton(
            text = tr("تحويل رصيد لصديق"),
            onClick = { showTransfer = true }
        )
        if (showTransfer) {
            TransferDialog(
                onDismiss = { showTransfer = false },
                onDone = { showTransfer = false; vm.loadWallet() }
            )
        }

        FeedbackBanner(loading = vm.loading, error = vm.error, message = vm.message)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ChoicePill(text = "USDT • BEP20", selected = method == 0, onClick = { method = 0 }, modifier = Modifier.weight(1f))
            ChoicePill(text = tr("شام كاش"), selected = method == 1, onClick = { method = 1 }, modifier = Modifier.weight(1f))
        }

        if (method == 0) {
            BinanceSection(vm)
        } else {
            ShamSection(
                vm = vm,
                pendingReceipt = pendingReceipt,
                receiptTargetId = receiptTargetId,
                onPickReceipt = { topUpId ->
                    if (receiptTargetId != topUpId) pendingReceipt = null
                    receiptTargetId = topUpId
                    pickReceipt()
                },
                onConfirmReceipt = {
                    val file = pendingReceipt
                    val target = receiptTargetId
                    if (file != null && target != null) {
                        vm.selectSham(target)
                        vm.submitShamReceipt(file.bytes, file.mimeType, file.extension)
                    }
                },
                onRemoveReceipt = {
                    pendingReceipt = null
                    receiptTargetId = null
                }
            )
        }

        var txExpanded by rememberSaveable { mutableStateOf(false) }
        GlassCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("سجل الحركات"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                    Text(if (vm.transactions.isEmpty()) tr("لا توجد حركات بعد") else trf("{0} عملية مسجلة", vm.transactions.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (vm.transactions.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { txExpanded = !txExpanded },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NumberOneColors.GoldDeep.copy(alpha = 0.6f))
                    ) {
                        Text(if (txExpanded) tr("إخفاء") else tr("عرض السجل"), fontWeight = FontWeight.Bold, color = NumberOneColors.Champagne)
                    }
                }
            }
            if (txExpanded && vm.transactions.isNotEmpty()) {
                // Filter chips: all, incoming, outgoing.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ChoicePill(text = tr("الكل"), selected = txFilter == TX_ALL, onClick = { txFilter = TX_ALL; showAllTx = false }, modifier = Modifier.weight(1f))
                    ChoicePill(text = tr("واردة"), selected = txFilter == TX_IN, onClick = { txFilter = TX_IN; showAllTx = false }, modifier = Modifier.weight(1f))
                    ChoicePill(text = tr("صادرة"), selected = txFilter == TX_OUT, onClick = { txFilter = TX_OUT; showAllTx = false }, modifier = Modifier.weight(1f))
                }
                val filtered = vm.transactions.filter { tx ->
                    val incoming = isIncoming(tx)
                    when (txFilter) {
                        TX_IN -> incoming
                        TX_OUT -> !incoming
                        else -> true
                    }
                }
                if (filtered.isEmpty()) {
                    EmptyState(tr("لا توجد حركات في هذا التصنيف."))
                } else {
                    val visible = if (showAllTx) filtered else filtered.take(TX_PREVIEW_COUNT)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        visible.forEachIndexed { index, tx ->
                            TransactionRow(tx)
                            if (index < visible.lastIndex) {
                                HorizontalDivider(color = NumberOneColors.DarkBorder.copy(alpha = 0.7f))
                            }
                        }
                    }
                    if (filtered.size > TX_PREVIEW_COUNT) {
                        TextButton(onClick = { showAllTx = !showAllTx }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                if (showAllTx) tr("إخفاء") else trf("عرض الكل ({0})", filtered.size),
                                fontWeight = FontWeight.SemiBold,
                                color = NumberOneColors.Champagne
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Binance (USDT) flow
// ---------------------------------------------------------------------------

/** Unique deposit amounts carry 4 decimals (e.g. 15.0437); formatAmount would round them. */
private const val DEPOSIT_FEE_USDT = 0.10

private fun exactUsdt(value: Double): String =
    String.format(java.util.Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')

@Composable
private fun BinanceSection(vm: AppViewModel) {
    fun isFreshOpen(d: WalletTopUp): Boolean {
        if (!isOpenStatus(d.status)) return false
        if (d.status.equals("pending", true)) {
            val exp = parseInstantOrNull(d.createdAt)?.plusSeconds(24L * 3600)?.toEpochMilli()
            if (exp != null && exp <= System.currentTimeMillis()) return false
        }
        return true
    }
    val selected = vm.deposits.firstOrNull { it.id == vm.selectedDeposit && isFreshOpen(it) }
    var liveCfg by remember { mutableStateOf(com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource.LiveDepositConfig()) }
    LaunchedEffect(Unit) { liveCfg = com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource().getLiveDepositConfig() }
    val selectedNet = selected?.network?.takeIf { it.isNotBlank() } ?: vm.depositNetwork
    val activeAddress = liveCfg.binanceAddresses[selectedNet]?.takeIf { it.isNotBlank() }
        ?: (if (selectedNet == "BEP20") liveCfg.usdtAddress else null)
        ?: vm.pendingOrder?.walletAddress?.takeIf { it.isNotBlank() }
    val networkLabel = when (selectedNet) {
        "TRC20" -> "TRC20 (TRON)"
        "ERC20" -> "ERC20 (Ethereum)"
        "POLYGON" -> "POLYGON"
        else -> "BEP20 (BSC)"
    }

    GlassCard {
        DepositProgress(current = if (selected == null) 1 else 2)
        SectionTitle(tr("كم تريد إضافته؟"), tr("اختر مبلغاً أو أدخل مبلغاً آخر"))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("BEP20", "TRC20", "ERC20", "POLYGON").forEach { net ->
                    ChoicePill(
                        text = net,
                        selected = vm.depositNetwork == net,
                        onClick = { vm.updateDepositNetwork(net) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("10", "25", "50", "100").forEach { preset ->
                ChoicePill(
                    text = preset,
                    selected = vm.amount.trim() == preset,
                    onClick = { vm.setAmount(preset) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        RoyalTextField(
            value = vm.amount,
            onValueChange = vm::setAmount,
            label = tr("مبلغ آخر"),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            trailingIcon = { Text("USDT", fontWeight = FontWeight.SemiBold, color = NumberOneColors.Champagne) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )
        val typedAmount = vm.amount.trim().toDoubleOrNull()
        if (typedAmount != null && typedAmount > DEPOSIT_FEE_USDT) {
            Text(
                tr("سيُضاف لمحفظتك: المبلغ الذي تدفعه ناقص 0.10 USDT"),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = NumberOneColors.GoldLight,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            tr("ملاحظة الرسوم: يُخصم رسم ثابت قدره 0.10 USDT من كل إيداع USDT عند اعتماده."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        NOButton(
            text = tr("إنشاء طلب"),
            onClick = { if (ActionGuard.allow("topUp")) vm.topUp() },
            enabled = !vm.loading && vm.amount.isNotBlank()
        )
    }

    // Auto-fetched deposit info card (always visible)
    if (activeAddress != null) {
        DepositInfoCard(
            coin = "USDT",
            network = networkLabel,
            address = activeAddress,
            networkWarning = liveCfg.networkWarning,
            minDeposit = liveCfg.minDeposit
        )
    }

    if (selected != null) {
        PaymentTicket(
            amount = exactUsdt(selected.requestedAmount),
            netAmount = exactUsdt((selected.requestedAmount - DEPOSIT_FEE_USDT).coerceAtLeast(0.0)),
            status = selected.status,
            address = activeAddress,
            loading = vm.loading,
            onCheck = { if (ActionGuard.allow("checkDeposit")) vm.checkDeposit() },
            expiresAt = depositExpiry(selected.createdAt),
            network = networkLabel,
            networkWarning = liveCfg.networkWarning
        )
        OutlinedButton(
            onClick = vm::cancelSelectedDeposit,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, dangerColor().copy(alpha = 0.6f))
        ) {
            Text(tr("إلغاء المعاملة"), color = dangerColor(), fontWeight = FontWeight.Bold)
        }
    }

    val cleanDeposits = vm.deposits.filter { it.requestedAmount > 0.0 }
    var showAllDeposits by remember { mutableStateOf(false) }
    val visibleDeposits = if (showAllDeposits) cleanDeposits else cleanDeposits.take(1)
    GlassCard {
        SectionTitle(tr("طلبات الإيداع"), tr("اضغط على طلب مفتوح لاختياره"))
        if (cleanDeposits.isEmpty()) EmptyState(tr("لا توجد طلبات إيداع بعد"))
        visibleDeposits.forEach { d ->
            DepositRow(
                deposit = d,
                selected = d.id == vm.selectedDeposit,
                onSelect = { vm.selectDeposit(d.id) }
            )
        }
        if (cleanDeposits.size > 1) {
            OutlinedButton(
                onClick = { showAllDeposits = !showAllDeposits },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, NumberOneColors.GoldDeep.copy(alpha = 0.6f))
            ) {
                Text(
                    if (showAllDeposits) tr("إخفاء الطلبات السابقة")
                    else trf("عرض الطلبات السابقة ({0})", cleanDeposits.size - 1),
                    fontWeight = FontWeight.Bold,
                    color = NumberOneColors.Champagne
                )
            }
        }
    }
}

/** Three-segment progress bar: amount, transfer, verification. Active segments glow in gold. */
@Composable
private fun DepositProgress(current: Int) {
    val labels = listOf(tr("المبلغ"), tr("التحويل"), tr("التحقق"))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            val active = index + 1 <= current
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (active) NumberOneColors.GoldGradient else SolidColor(NumberOneColors.DarkBorder))
                )
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) NumberOneColors.GoldLight else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** The unique amount is valid for 24 hours from the moment the request was created (backend rule). */
private fun depositExpiry(createdAt: String?): String? =
    parseInstantOrNull(createdAt)?.plusSeconds(24L * 3600)?.toString()

@Composable
private fun DepositInfoCard(
    coin: String,
    network: String,
    address: String,
    networkWarning: String?,
    minDeposit: Double?
) {
    GlassCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        tr("عنوان الإيداع - {0}").replace("{0}", coin.toString()),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        tr("الشبكة: {0}").replace("{0}", network.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                BinanceBrandHeader()
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            
            // Display the address with copy button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(NumberOneColors.CardGradient)
                    .border(1.dp, PanelEdgeBrush, RoundedCornerShape(12.dp))
                    .padding(16.dp)
            ) {
                Text(
                    address,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        textDirection = TextDirection.Ltr
                    ),
                    color = NumberOneColors.Champagne,
                    modifier = Modifier.weight(1f)
                )
                CopyIconButton(
                    value = address,
                    contentDescription = tr("نسخ العنوان"),
                    tint = NumberOneColors.GoldLight
                )
            }
            
            // QR Code
            val qrBmp = remember(address) { com.numberone.numberone.core.util.QrCode.generate(address) }
            if (qrBmp != null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White
                    ) {
                        Image(
                            bitmap = qrBmp,
                            contentDescription = "$network QR",
                            modifier = Modifier.size(160.dp).padding(10.dp)
                        )
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            
            // Network warning
            if (networkWarning != null) {
                WarningStrip(networkWarning)
            }
            
            // Min deposit info
            minDeposit?.let { min ->
                Text(
                    tr("الحد الأدنى للإيداع: {0} {1}").replace("{0}", "%.2f".format(min.toString())).replace("{1}", coin),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun PaymentTicket(
    amount: String,
    netAmount: String,
    status: String,
    address: String?,
    loading: Boolean,
    onCheck: () -> Unit,
    expiresAt: String? = null,
    network: String = "BEP20 (BSC)",
    networkWarning: String? = null
) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tr("تفاصيل التحويل"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    tr("أرسل المبلغ الظاهر بالضبط، فهو ما يربط تحويلك بطلبك"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusChip(status)
        }

        // Time left to send the exact amount; the amount stops matching after this.
        ExpiryCountdown(expiresAt = expiresAt)

        GoldPanel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("المبلغ المطلوب"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CopyIconButton(value = amount, contentDescription = tr("نسخ المبلغ"), tint = NumberOneColors.GoldLight)
            }
            Text(
                ltr("$amount USDT"),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black,
                color = NumberOneColors.GoldLight
            )
        }

        // Ruled table: label on the start side, value and copy action on the end side.
        Column {
            TicketRow(label = tr("المبلغ"), value = ltr("$amount USDT"), copyValue = amount)
            TicketRow(label = tr("الرسوم"), value = ltr("0.10 USDT"))
            TicketRow(label = tr("سيُضاف لمحفظتك"), value = ltr(netAmount + " USDT"))
            TicketRow(label = tr("الشبكة"), value = network)
            if (address != null) {
                TicketRow(label = tr("العنوان"), value = address, copyValue = address, monospace = true)
                val qrBmp = remember(address) { com.numberone.numberone.core.util.QrCode.generate(address) }
                if (qrBmp != null) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White
                        ) {
                            Image(
                                bitmap = qrBmp,
                                contentDescription = "$network QR",
                                modifier = Modifier.size(160.dp).padding(10.dp)
                            )
                        }
                    }
                }
            }
        }

        WarningStrip(networkWarning ?: tr("حوّل عبر شبكة BEP20 فقط. أي شبكة أخرى قد تضيع أموالك."))

        NOButton(
            text = tr("تحقق من الإيداع"),
            onClick = onCheck,
            enabled = !loading
        )
    }
}

@Composable
private fun TicketRow(label: String, value: String, copyValue: String? = null, monospace: Boolean = false) {
    val clipboard = LocalClipboardManager.current
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(0.35f)
            )
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    textDirection = TextDirection.Ltr,
                    fontFamily = if (monospace) FontFamily.Monospace else null
                ),
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Start,
                modifier = Modifier.weight(0.5f)
            )
            if (copyValue != null) {
                IconButton(onClick = { clipboard.setText(AnnotatedString(copyValue)) }) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = tr("نسخ"),
                        tint = NumberOneColors.GoldMid
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(NumberOneColors.DarkBorder)
        )
    }
}

@Composable
private fun DepositRow(deposit: WalletTopUp, selected: Boolean, onSelect: () -> Unit) {
    val open = isOpenStatus(deposit.status)
    GoldPanel(
        highlighted = selected && open,
        onClick = if (open) onSelect else null
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(ltr(exactUsdt(deposit.requestedAmount) + "USDT"), fontWeight = FontWeight.Bold)
                Text(
                    formatDateTime(deposit.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusChip(deposit.status)
        }
        if (statusTone(deposit.status) == StatusTone.ERROR && !deposit.adminNote.isNullOrBlank()) {
            Text(trf("سبب الرفض: {0}", deposit.adminNote), color = dangerColor(), style = MaterialTheme.typography.bodySmall)
        }
        if (open) {
            Text(
                text = if (selected) tr("هذا هو الطلب المحدد") else tr("اضغط لاختيار هذا الطلب"),
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge,
                color = NumberOneColors.GoldLight
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Sham Cash flow
// ---------------------------------------------------------------------------

@Composable
private fun ShamSection(
    vm: AppViewModel,
    pendingReceipt: ReceiptFile?,
    receiptTargetId: String?,
    onPickReceipt: (String) -> Unit,
    onConfirmReceipt: () -> Unit,
    onRemoveReceipt: () -> Unit
) {
    var liveCfg by remember { mutableStateOf(com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource.LiveDepositConfig()) }
    LaunchedEffect(Unit) { liveCfg = com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource().getLiveDepositConfig() }
    val awaitingReceipt = vm.shamTopUps.filter { isOpenStatus(it.status) && it.receiptPath == null }
    val active = awaitingReceipt.firstOrNull { it.id == vm.shamSelected }

    GlassCard {
        DepositProgress(current = if (active == null) 1 else 2)
        SectionTitle(tr("أنشئ طلب شحن"), tr("اختر العملة التي ستدفع بها وأدخل المبلغ"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ChoicePill(
                text = tr("ليرة سورية SYP"),
                selected = vm.shamMethod == "SHAM_CASH_SYP",
                onClick = { vm.setShamMethod("SHAM_CASH_SYP") },
                modifier = Modifier.weight(1f)
            )
            ChoicePill(
                text = tr("دولار USD"),
                selected = vm.shamMethod == "SHAM_CASH_USD",
                onClick = { vm.setShamMethod("SHAM_CASH_USD") },
                modifier = Modifier.weight(1f)
            )
        }
        RoyalTextField(
            value = vm.shamAmount,
            onValueChange = vm::setShamAmount,
            label = tr("المبلغ الذي ستدفعه"),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            trailingIcon = {
                Text(
                    if (vm.shamMethod == "SHAM_CASH_USD") "USD" else "SYP",
                    fontWeight = FontWeight.SemiBold,
                    color = NumberOneColors.Champagne
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )
        val isUsd = vm.shamMethod == "SHAM_CASH_USD"
        val paidUsd = vm.shamAmount.trim().toDoubleOrNull()
        if (isUsd && paidUsd != null && paidUsd > DEPOSIT_FEE_USDT) {
            Text(
                tr("سيُضاف لمحفظتك: المبلغ الذي تدفعه ناقص 0.10 USDT"),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = NumberOneColors.GoldLight,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            if (isUsd) tr("الحد الأدنى للدفع 5 USD. يُخصم رسم 0.10 USDT.")
            else tr("الحد الأدنى يعادل 5 USDT حسب سعر الصرف اليوم. يُخصم رسم 0.10 USDT."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        NOButton(
            text = tr("إنشاء الطلب"),
            onClick = { if (ActionGuard.allow("shamTopUp")) vm.createShamTopUp() },
            enabled = !vm.loading && vm.shamAmount.isNotBlank()
        )
    }

    if (active == null) {
        GlassCard {
            SectionTitle(tr("حوّل ثم ارفع الإيصال"), tr("ستظهر هنا تفاصيل التحويل ومنطقة رفع الإيصال بعد إنشاء الطلب."))
        }
    } else {
        ActiveShamRequest(
            topUp = active,
            loading = vm.loading,
            error = vm.error,
            pendingReceipt = if (receiptTargetId == active.id) pendingReceipt else null,
            onPick = { onPickReceipt(active.id) },
            onConfirm = { if (ActionGuard.allow("confirmReceipt")) onConfirmReceipt() },
            onRemove = onRemoveReceipt
        )
        OutlinedButton(
            onClick = { onRemoveReceipt(); vm.selectSham("") },
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, dangerColor().copy(alpha = 0.6f))
        ) {
            Text(tr("إغلاق هذا الطلب"), color = dangerColor(), fontWeight = FontWeight.Bold)
        }
    }

    var showAllSham by remember { mutableStateOf(false) }
    val visibleSham = if (showAllSham) vm.shamTopUps else vm.shamTopUps.take(1)
    GlassCard {
        SectionTitle(tr("طلبات شام كاش"), tr("تابع حالة كل طلب من هنا"))
        if (vm.shamTopUps.isEmpty()) EmptyState(tr("لا توجد طلبات شام كاش بعد"))
        visibleSham.forEach { t ->
            ShamRow(
                topUp = t,
                isActive = t.id == active?.id,
                canSwitch = active != null && t.id != active.id && isOpenStatus(t.status) && t.receiptPath == null,
                onSwitch = { vm.selectSham(t.id) }
            )
        }
        if (vm.shamTopUps.size > 1) {
            OutlinedButton(
                onClick = { showAllSham = !showAllSham },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, NumberOneColors.GoldDeep.copy(alpha = 0.6f))
            ) {
                Text(
                    if (showAllSham) tr("إخفاء الطلبات السابقة")
                    else trf("عرض الطلبات السابقة ({0})", vm.shamTopUps.size - 1),
                    fontWeight = FontWeight.Bold,
                    color = NumberOneColors.Champagne
                )
            }
        }
    }
}

/** The request the customer is currently paying: transfer details to copy, then the receipt step. */
@Composable
private fun ActiveShamRequest(
    topUp: ShamCashTopUp,
    loading: Boolean,
    error: String?,
    pendingReceipt: ReceiptFile?,
    onPick: () -> Unit,
    onConfirm: () -> Unit,
    onRemove: () -> Unit
) {
    val currency = topUp.paidCurrency.orEmpty()
    GlassCard {
        SectionTitle(tr("حوّل المبلغ عبر شام كاش"), tr("انسخ التفاصيل ثم نفّذ التحويل من تطبيق شام كاش"))
        GoldPanel {
            Text(tr("المبلغ الذي ستحوّله"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                ltr("${formatAmount(topUp.paidAmount)} $currency".trim()),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black,
                color = NumberOneColors.GoldLight
            )
        }
        Column {
            var shamCfg by remember { mutableStateOf(com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource.LiveDepositConfig()) }
            LaunchedEffect(Unit) { shamCfg = com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource().getLiveDepositConfig() }
            val sName = shamCfg.shamName ?: PaymentConfig.SHAM_CASH_ACCOUNT_NAME
            val sAcc = shamCfg.shamAccount ?: PaymentConfig.SHAM_CASH_ACCOUNT
            if (sName.isNotBlank()) { TicketRow(label = tr("اسم صاحب الحساب"), value = sName, copyValue = sName) }
            if (sAcc.isNotBlank()) { TicketRow(label = tr("حساب شام كاش"), value = sAcc, copyValue = sAcc, monospace = true) }
            if (shamCfg.loadError != null && sAcc.isBlank()) {
                Text(
                    tr("تعذر تحميل بيانات الدفع، حاول مرة أخرى لاحقاً"),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            android.util.Log.d(
                "ShamQR",
                "shamAccount blank=${sAcc.isBlank()} len=${sAcc.length}"
            )
            val shamQr = remember(sAcc) { if (sAcc.isBlank()) null else com.numberone.numberone.core.util.QrCode.generate(sAcc) }
            if (shamQr != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp)
                ) {
                    Image(
                        bitmap = shamQr,
                        contentDescription = "Sham Cash QR",
                        modifier = Modifier.size(190.dp).padding(10.dp)
                    )
                }
            }
        }
    }

    GlassCard {
        SectionTitle(tr("ارفع إيصال التحويل"), tr("تُضاف قيمة USDT إلى محفظتك بعد مراجعة الإدارة"))
        ApprovalTimeline(hasReceipt = pendingReceipt != null, status = "pending")
        if (pendingReceipt == null) {
            ReceiptUploadPanel(onPick = onPick, enabled = !loading)
        } else {
            ReceiptReviewPanel(
                file = pendingReceipt,
                loading = loading,
                onConfirm = onConfirm,
                onReplace = onPick,
                onRemove = onRemove
            )
            error?.let { NoticeBanner(text = it, isError = true) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = NumberOneColors.GoldMid
            )
            Text(
                tr("يُحفظ الإيصال بشكل خاص ولا يراه إلا فريق المراجعة."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Upload step, empty state: one clear gold-edged panel with the photo icon and a single action. */
@Composable
private fun ReceiptUploadPanel(onPick: () -> Unit, enabled: Boolean) {
    GoldPanel {
        Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, tint = NumberOneColors.GoldLight, modifier = Modifier.size(40.dp))
        Text(tr("ارفع صورة الإيصال"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            tr("لقطة شاشة من شام كاش تُظهر المبلغ والتاريخ ورقم الحوالة"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        NOButton(text = tr("اختيار من المعرض"), onClick = onPick, enabled = enabled)
    }
}

/** Review step: framed preview, a ruled table of file details, then send / replace / remove. */
@Composable
private fun ReceiptReviewPanel(
    file: ReceiptFile,
    loading: Boolean,
    onConfirm: () -> Unit,
    onReplace: () -> Unit,
    onRemove: () -> Unit
) {
    val preview by rememberReceiptBitmap(file, 1280)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RoyalPanel(modifier = Modifier.heightIn(min = 160.dp)) {
            val bitmap = preview
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = tr("معاينة الإيصال"),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp)
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp, color = NumberOneColors.GoldMid)
            }
        }
        Column {
            TicketRow(label = tr("نوع الملف"), value = file.extension.uppercase())
            TicketRow(label = tr("الحجم"), value = "${file.bytes.size / 1024} KB")
            TicketRow(label = tr("الحالة"), value = tr("جاهز للإرسال"))
        }
        NOButton(
            text = tr("إرسال الإيصال للمراجعة"),
            onClick = onConfirm,
            enabled = !loading
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onReplace,
                enabled = !loading,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, NumberOneColors.GoldDeep.copy(alpha = 0.6f))
            ) {
                Text(tr("استبدال"), color = NumberOneColors.Champagne)
            }
            OutlinedButton(
                onClick = onRemove,
                enabled = !loading,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, dangerColor().copy(alpha = 0.6f))
            ) {
                Text(tr("حذف"), color = dangerColor())
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = NumberOneColors.GoldMid)
            Text(
                tr("يُحفظ الإيصال بشكل خاص ولا يراه إلا فريق المراجعة."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Three-stage approval track: created, receipt uploaded, admin approved (or rejected). */
@Composable
private fun ApprovalTimeline(hasReceipt: Boolean, status: String) {
    val normalized = status.trim().lowercase()
    val rejected = normalized == "rejected"
    val approved = normalized == "credited"
    val stages = listOf(
        tr("تم إنشاء الطلب") to true,
        tr("تم رفع الإيصال") to hasReceipt,
        when {
            rejected -> tr("مرفوض")
            approved -> tr("تمت الموافقة")
            else -> tr("بانتظار الموافقة")
        } to (approved || rejected)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        stages.forEach { (label, done) ->
            val tone = when {
                rejected && label == stages.last().first -> dangerColor()
                done -> successColor()
                else -> NumberOneColors.DarkBorder
            }
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(tone))
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (done) FontWeight.Bold else FontWeight.Medium,
                    color = if (done) tone else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun ShamRow(topUp: ShamCashTopUp, isActive: Boolean, canSwitch: Boolean, onSwitch: () -> Unit) {
    GoldPanel(highlighted = isActive) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    ltr("${formatAmount(topUp.paidAmount)} ${topUp.paidCurrency.orEmpty()}"),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    shamMethodLabel(topUp.paymentMethod),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusChip(topUp.status)
        }
        ApprovalTimeline(hasReceipt = topUp.receiptPath != null, status = topUp.status)
        topUp.creditedUsdt?.let {
            Text(
                trf("أُضيف إلى محفظتك: {0}", ltr(formatAmount(it) + "USDT")),
                color = successColor(),
                fontWeight = FontWeight.SemiBold
            )
        }
        topUp.rejectionReason?.let {
            Text(trf("سبب الرفض: {0}", it), color = dangerColor(), style = MaterialTheme.typography.bodySmall)
        }
        if (topUp.receiptPath != null && isOpenStatus(topUp.status)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(14.dp), tint = NumberOneColors.GoldMid)
                Text(tr("تم رفع الإيصال، بانتظار المراجعة"), style = MaterialTheme.typography.bodySmall)
            }
        } else if (isActive) {
            Text(
                tr("هذا هو الطلب النشط — ارفع إيصاله من الأعلى"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = NumberOneColors.GoldLight
            )
        } else if (canSwitch) {
            TextButton(onClick = onSwitch) {
                Text(tr("رفع إيصال لهذا الطلب"), fontWeight = FontWeight.SemiBold, color = NumberOneColors.Champagne)
            }
        }
        Text(
            formatDateTime(topUp.createdAt),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ---------------------------------------------------------------------------
// Transactions
// ---------------------------------------------------------------------------

@Composable
private fun TransactionRow(tx: WalletTransaction) {
    val incoming = isIncoming(tx)
    val tint = if (incoming) successColor() else NumberOneColors.GoldDeep
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(
            icon = if (incoming) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
            tint = tint,
            size = 40.dp
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(transactionLabel(tx), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                formatDateTime(tx.createdAt),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = ltr((if (incoming) "+" else "−") + formatAmount(tx.amount) + "" + tx.currency),
                fontWeight = FontWeight.Black,
                color = if (incoming) successColor() else NumberOneColors.GoldLight
            )
            Text(
                text = tr("الرصيد بعد: ") + ltr(formatAmount(tx.balanceAfter)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End
            )
        }
    }
}

private const val TX_ALL = 0
private const val TX_IN = 1
private const val TX_OUT = 2

private fun isIncoming(tx: WalletTransaction): Boolean =
    tx.direction.trim().lowercase() in setOf("credit", "in", "incoming")

private fun transactionLabel(tx: WalletTransaction): String = when (tx.transactionType.trim().lowercase()) {
    "purchase" -> tr("شراء")
    "refund" -> tr("استرداد")
    "deposit", "topup", "top_up" -> tr("شحن رصيد")
    "sham_cash_topup", "sham_cash" -> tr("شحن عبر شام كاش")
    "admin_adjustment", "adjustment" -> tr("تعديل من الإدارة")
    "" -> if (tx.direction.trim().lowercase() in setOf("credit", "in", "incoming")) tr("إيداع") else tr("سحب")
    else -> tx.transactionType.replace('_', ' ')
}

private fun shamMethodLabel(method: String): String = when (method) {
    "SHAM_CASH_SYP" -> tr("شام كاش • ليرة سورية")
    "SHAM_CASH_USD" -> tr("شام كاش • دولار أمريكي")
    else -> tr("شام كاش")
}



/** Soft section surface for wallet content: no border, no per-section box stacking. */
@Composable
private fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

/**
 * Ignores repeated taps on the same action within [windowMs], so a double tap or a slow
 * network cannot submit the same deposit or receipt twice.
 */
internal object ActionGuard {
    private val last = HashMap<String, Long>()

    @Synchronized
    fun allow(key: String, windowMs: Long = 800L): Boolean {
        val now = System.currentTimeMillis()
        val previous = last[key] ?: 0L
        if (now - previous < windowMs) return false
        last[key] = now
        return true
    }
}


