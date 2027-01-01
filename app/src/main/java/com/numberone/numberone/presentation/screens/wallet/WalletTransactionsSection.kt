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

@Composable
internal fun DepositInfoCard(
    coin: String,
    network: String,
    address: String,
    networkWarning: String?,
    minDeposit: Double?
) {
    GlassCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BinanceBrandHeader(modifier = Modifier.fillMaxWidth())
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        tr("عنوان الإيداع - {0}").replace("{0}", coin.toString()),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        tr("الشبكة: {0}").replace("{0}", network.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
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
                    tr("الحد الأدنى للإيداع: {0} {1}").replace("{0}", formatMinDeposit(min)).replace("{1}", coin),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        }
    }
}

@Composable
internal fun PaymentTicket(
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
internal fun TicketRow(label: String, value: String, copyValue: String? = null, monospace: Boolean = false) {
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
internal fun TransactionRow(tx: WalletTransaction) {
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

internal fun isIncoming(tx: WalletTransaction): Boolean =
    tx.direction.trim().lowercase() in setOf("credit", "in", "incoming")

internal fun transactionLabel(tx: WalletTransaction): String = when (tx.transactionType.trim().lowercase()) {
    "purchase" -> tr("شراء")
    "refund" -> tr("استرداد")
    "deposit", "topup", "top_up" -> tr("شحن رصيد")
    "sham_cash_topup", "sham_cash" -> tr("شحن عبر شام كاش")
    "admin_adjustment", "adjustment" -> tr("تعديل من الإدارة")
    "" -> if (tx.direction.trim().lowercase() in setOf("credit", "in", "incoming")) tr("إيداع") else tr("سحب")
    else -> tx.transactionType.replace('_', ' ')
}

internal fun shamMethodLabel(method: String): String = when (method) {
    "SHAM_CASH_SYP" -> tr("شام كاش • ليرة سورية")
    "SHAM_CASH_USD" -> tr("شام كاش • دولار أمريكي")
    else -> tr("شام كاش")
}

internal fun formatMinDeposit(min: Any?): String {
    val value = (min as? Number)?.toDouble() ?: min?.toString()?.toDoubleOrNull() ?: 0.0
    return String.format(java.util.Locale.US, "%.2f", value)
}
