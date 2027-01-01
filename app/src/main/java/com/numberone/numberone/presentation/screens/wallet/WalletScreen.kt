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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.widget.Toast
import com.numberone.numberone.core.util.SupportContacts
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

private const val TX_ALL = 0
private const val TX_IN = 1
private const val TX_OUT = 2


private const val TX_PREVIEW_COUNT = 8
private val BinanceGold = BinanceYellow

// ---------------------------------------------------------------------------
// Royal wallet surfaces: gold-tinted panels for the active step and the
// balance-style figures, card gradient for everything else.
// ---------------------------------------------------------------------------

/** Soft gold wash over the card gradient, used for the figure a customer must act on. */
internal val GoldTintBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldMid.copy(alpha = 0.18f), NumberOneColors.Onyx)
)

/** Gold hairline for active and highlighted panels. */
internal val GoldEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldLight.copy(alpha = 0.55f), NumberOneColors.GoldDeep.copy(alpha = 0.35f))
)

/** Subtle hairline for ordinary panels. */
internal val PanelEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldDeep.copy(alpha = 0.30f), NumberOneColors.DarkBorder)
)

/** Gold-tinted rounded panel: the amount, the active request, the selected deposit. */

/** Card-gradient panel with a gold edge, used for upload areas and previews. */

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

@Composable
fun WalletScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    isGuestMode: Boolean = false,
    onRequireAuth: (() -> Unit)? = null,
    userEmail: String = "",
    userId: String = "",
    userName: String = ""
) {
    var shamCfg by remember {
        mutableStateOf(com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource.LiveDepositConfig())
    }
    LaunchedEffect(Unit) {
        runCatching {
            com.numberone.numberone.data.remote.supabase.SupabaseWalletDataSource().getLiveDepositConfig()
        }.onSuccess { shamCfg = it }
    }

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
        val channel = vm.shamMethod.ifBlank { "SHAM_CASH_SYP" }
        val receivingAccount = shamCfg.shamAccount ?: com.numberone.numberone.core.util.PaymentConfig.SHAM_CASH_ACCOUNT
        val resolvedName = userName.ifBlank { userEmail.substringBefore("@").replace(".", " ").trim() }
        val openTopUp = vm.shamTopUps.firstOrNull { isOpenStatus(it.status) }
        val supportMessage = buildString {
            appendLine(tr("مرحباً فريق Number One، أود متابعة طلب شحن شام كاش:"))
            if (userEmail.isNotBlank()) appendLine("• ${tr("البريد")}: $userEmail")
            if (userId.isNotBlank()) appendLine("• ${tr("المعرّف (UID)")}: $userId")
            appendLine("• ${tr("القناة")}: $channel")
            if (receivingAccount.isNotBlank()) appendLine("• ${tr("حساب الاستلام")}: $receivingAccount")
            if (resolvedName.isNotBlank()) appendLine("• ${tr("الاسم")}: $resolvedName")
            if (openTopUp != null) {
                val topUpCurrency = openTopUp.paidCurrency.orEmpty()
                appendLine("• ${tr("رقم الطلب")}: ${openTopUp.id}")
                appendLine("• ${tr("المبلغ")}: ${openTopUp.paidAmount} $topUpCurrency".trim())
                appendLine("• ${tr("الحالة")}: ${openTopUp.status}")
            }
        }.trim()
        ShamWhatsAppSupportButton(
            customMessage = supportMessage,
            modifier = Modifier.fillMaxWidth()
        )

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
                        if (isGuestMode) {
                            onRequireAuth?.invoke()
                        } else {
                            vm.selectSham(target)
                            vm.submitShamReceipt(file.bytes, file.mimeType, file.extension)
                        }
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



// SUPPORT_WA_DEPOSIT_BTN
@Composable
private fun DepositWhatsAppSupportButton(methodLabel: String, amountLabel: String) {
    val waContext = LocalContext.current
    OutlinedButton(
        onClick = {
            val cleanAmount = amountLabel.trim().ifEmpty { "-" }
            val msg = "Number One - Deposit Support | Method: $methodLabel | Amount: $cleanAmount"
            val uri = SupportContacts.telegramUri()
                val ok = uri != null && runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    waContext.startActivity(intent)
                }.isSuccess
                if (!ok) {
                    Toast.makeText(waContext, tr("Unable to open support"), Toast.LENGTH_SHORT).show()
                }
        },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    ) {
        Text(tr("Contact via WhatsApp"))
    }
}


/** Three-segment progress bar: amount, transfer, verification. Active segments glow in gold. */

/** The unique amount is valid for 24 hours from the moment the request was created (backend rule). */





// ---------------------------------------------------------------------------
// Sham Cash flow
// ---------------------------------------------------------------------------


/** The request the customer is currently paying: transfer details to copy, then the receipt step. */

/** Upload step, empty state: one clear gold-edged panel with the photo icon and a single action. */

/** Review step: framed preview, a ruled table of file details, then send / replace / remove. */

/** Three-stage approval track: created, receipt uploaded, admin approved (or rejected). */


// ---------------------------------------------------------------------------
// Transactions
// ---------------------------------------------------------------------------








/** Soft section surface for wallet content: no border, no per-section box stacking. */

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


