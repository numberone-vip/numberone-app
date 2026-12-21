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

private const val DEPOSIT_FEE_USDT = 0.10


internal fun exactUsdt(value: Double): String =
    String.format(java.util.Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')

@Composable
internal fun BinanceSection(vm: AppViewModel) {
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

@Composable
internal fun DepositProgress(current: Int) {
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

internal fun depositExpiry(createdAt: String?): String? =
    parseInstantOrNull(createdAt)?.plusSeconds(24L * 3600)?.toString()

@Composable
internal fun DepositRow(deposit: WalletTopUp, selected: Boolean, onSelect: () -> Unit) {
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
