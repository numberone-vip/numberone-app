package com.numberone.numberone.presentation.screens.wallet

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.numberone.numberone.config.ShamCashConfig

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


@Composable
internal fun ShamSection(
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
        val minDeposit = liveCfg?.minDeposit?.takeIf { it > 0 } ?: 5.0
        val sypRate = liveCfg?.sypUsdRate?.takeIf { it > 0 } ?: 160.0
        val minSyp = minDeposit * sypRate
        val minUsdText = if (minDeposit % 1.0 == 0.0) minDeposit.toLong().toString() else minDeposit.toString()
        val minSypText = if (minSyp % 1.0 == 0.0) minSyp.toLong().toString() else minSyp.toString()
        val minDepositLabel = if (isUsd) "$minUsdText USD" else "ما يعادل $minUsdText USD ($minSypText ل.س)"
        val belowMin = if (isUsd) paidUsd != null && paidUsd < minDeposit else paidUsd != null && paidUsd < minSyp
        if (belowMin) {
            Text(
                tr("الحد الأدنى للإيداع هو ${minDepositLabel}. الرسوم 0.10 USDT."),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = NumberOneColors.GoldLight,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            tr("الحد الأدنى للإيداع هو ${minDepositLabel}. الرسوم 0.10 USDT."),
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

@Composable
internal fun ActiveShamRequest(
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

@Composable
internal fun ReceiptUploadPanel(onPick: () -> Unit, enabled: Boolean) {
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

@Composable
internal fun ReceiptReviewPanel(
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

@Composable
internal fun ApprovalTimeline(hasReceipt: Boolean, status: String) {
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
internal fun ShamRow(topUp: ShamCashTopUp, isActive: Boolean, canSwitch: Boolean, onSwitch: () -> Unit) {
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
        ShamWhatsAppSupportButton(
            paidAmountText = formatAmount(topUp.paidAmount),
            currency = topUp.paidCurrency,
            orderId = topUp.id,
            status = topUp.status
        )
    }
}


@Composable
internal fun ShamWhatsAppSupportButton(
    userEmail: String = "",
    paidAmountText: String? = null,
    currency: String? = null,
    orderId: String? = null,
    status: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val phone = ShamCashConfig.SUPPORT_WHATSAPP_PHONE.replace(Regex("[^0-9]"), "")

    OutlinedButton(
        onClick = {
            if (phone.isBlank() || phone.contains("X")) {
                Toast.makeText(context, tr("رقم دعم واتساب غير مضبوط بعد"), Toast.LENGTH_SHORT).show()
                return@OutlinedButton
            }
            val message = buildString {
                appendLine(tr("مرحباً فريق Number One، أود متابعة طلب شحن شام كاش:"))
                if (userEmail.isNotBlank()) appendLine("• ${tr("البريد")}: $userEmail")
                if (!paidAmountText.isNullOrBlank()) {
                    appendLine("• ${tr("المبلغ")}: $paidAmountText ${currency.orEmpty()}".trim())
                }
                if (!orderId.isNullOrBlank()) appendLine("• ${tr("رقم الطلب")}: $orderId")
                if (!status.isNullOrBlank()) appendLine("• ${tr("الحالة")}: $status")
            }.trim()

            val url = "https://wa.me/$phone?text=${Uri.encode(message)}"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(context, tr("تعذّر فتح واتساب"), Toast.LENGTH_SHORT).show()
            }
        },
        modifier = modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, NumberOneColors.GoldDeep.copy(alpha = 0.7f))
    ) {
        Text(
            text = tr("تواصل مع الدعم عبر واتساب"),
            color = NumberOneColors.Champagne,
            fontWeight = FontWeight.SemiBold
        )
    }
}
