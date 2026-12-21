package com.numberone.numberone.presentation.screens.business

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.calls.BitcallServiceException
import com.numberone.numberone.data.remote.calls.BitcallServicesRemote
import com.numberone.numberone.data.remote.calls.EsimOrderResponse
import com.numberone.numberone.data.remote.calls.EsimPlan
import com.numberone.numberone.data.remote.calls.bitcallErrorDebug
import com.numberone.numberone.data.remote.calls.bitcallErrorMessage
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

private data class RegionOption(val label: String, val apiValue: String, val flag: String)

private val REGIONS = listOf(
    RegionOption("أوروبا", "Europe", "🇪🇺"),
    RegionOption("تركيا", "Turkey", "🇹🇷"),
    RegionOption("الإمارات", "UAE", "🇦🇪"),
    RegionOption("السعودية", "Saudi Arabia", "🇸🇦"),
    RegionOption("عالمي", "Global", "🌍"),
)

private const val MAX_POLLS = 20
private const val POLL_INTERVAL_MS = 3_000L

// Brand gold. Swap for the matching NumberOneColors token if one exists.
private val NoGold = Color(0xFFD4AF37)
private val NoGoldSoft = NoGold.copy(alpha = 0.18f)
private val NoGoldBorder = NoGold.copy(alpha = 0.45f)
private val NoOnGold = Color(0xFF1A1400)
private val CardShape = RoundedCornerShape(20.dp)
private val PillShape = RoundedCornerShape(50)

@Composable
fun TravelEsimScreen(onBack: () -> Unit, onTopUp: () -> Unit, balanceUsdt: Double? = null) {
    val scope = rememberCoroutineScope()
    var region by remember { mutableStateOf(REGIONS.first()) }
    var query by rememberSaveable { mutableStateOf("") }
    var plansByRegion by remember { mutableStateOf<Map<String, List<EsimPlan>>>(emptyMap()) }
    var errorByRegion by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<Pair<RegionOption, EsimPlan>?>(null) }
    var buying by remember { mutableStateOf(false) }
    var purchaseError by remember { mutableStateOf<String?>(null) }
    var purchase by remember { mutableStateOf<EsimOrderResponse?>(null) }
    // One key per attempt: a retry of the same attempt reuses it, so the server never double-debits.
    var requestKey by remember { mutableStateOf(BitcallServicesRemote.newRequestKey()) }
    var reloadTick by remember { mutableStateOf(0) }

    // Load every region once so search can reach all destinations, not only the selected chip.
    LaunchedEffect(reloadTick) {
        loading = true
        val results = coroutineScope {
            REGIONS.map { r ->
                r.apiValue to async { runCatching { BitcallServicesRemote.esimPlans(r.apiValue) } }
            }.map { (key, deferred) -> key to deferred.await() }
        }
        plansByRegion = results.associate { (key, res) -> key to res.getOrDefault(emptyList()) }
        errorByRegion = results.mapNotNull { (key, res) ->
            res.exceptionOrNull()?.let { e ->
                key to (tr("تعذّر تحميل الباقات") + "\n" +
                    bitcallErrorDebug((e as? BitcallServiceException)?.code, (e as? BitcallServiceException)?.detail ?: e.message))
            }
        }.toMap()
        loading = false
    }

    val q = query.trim()
    val visible: List<Pair<RegionOption, EsimPlan>> = if (q.isEmpty()) {
        plansByRegion[region.apiValue].orEmpty().map { region to it }
    } else {
        REGIONS.flatMap { r ->
            plansByRegion[r.apiValue].orEmpty()
                .filter { p -> p.name.contains(q, ignoreCase = true) || r.label.contains(q) || r.apiValue.contains(q, ignoreCase = true) }
                .map { r to it }
        }
    }

    // Most-requested heuristic: best price per GB among multi-day plans. Replace with a server flag when one exists.
    val popularPlan: EsimPlan? = remember(visible) {
        visible.map { it.second }
            .filter { it.dataGb > 0.0 && it.validityDays >= 7 }
            .minByOrNull { it.priceUsdt / it.dataGb }
    }

    val currentError = if (q.isEmpty()) errorByRegion[region.apiValue] else null

    NOScaffold(title = tr("شريحة السفر eSIM"), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                tr("إنترنت فوري بمجرد وصولك. تُفعَّل الشريحة داخل التطبيق دون انتظار بريد، وتُدفع بـ USDT من محفظتك."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text(tr("ابحث عن دولة أو وجهة…")) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = tr("مسح البحث"))
                        }
                    }
                },
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(REGIONS) { option ->
                    FilterChip(
                        selected = option == region,
                        onClick = { region = option },
                        label = { Text("${option.flag} ${option.label}", fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NoGold,
                            selectedLabelColor = NoOnGold,
                        ),
                    )
                }
            }

            Text(
                text = if (q.isEmpty()) "${region.flag} ${region.label}" else tr("نتائج البحث"),
                style = MaterialTheme.typography.labelLarge,
                color = NoGold,
                fontWeight = FontWeight.Bold,
            )

            when {
                loading -> Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NoGold)
                }
                currentError != null -> Text(currentError, color = MaterialTheme.colorScheme.error)
                visible.isEmpty() -> Text(
                    if (q.isEmpty()) tr("لا توجد باقات متاحة لهذه المنطقة حالياً.") else tr("لا توجد باقات تطابق بحثك."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    visible.forEach { (r, plan) ->
                        PlanCard(
                            plan = plan,
                            region = r,
                            popular = plan == popularPlan,
                            onBuy = {
                                purchaseError = null
                                confirming = r to plan
                            },
                        )
                    }
                }
            }

            purchaseError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }

    confirming?.let { (region, plan) ->
        val insufficient = balanceUsdt != null && balanceUsdt < plan.priceUsdt
        AlertDialog(
            onDismissRequest = { if (!buying) confirming = null },
            shape = RoundedCornerShape(24.dp),
            title = { Text(tr("تأكيد شراء الباقة"), fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Compact summary of the chosen plan.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .border(1.dp, NoGoldBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(dataTitle(plan.dataGb), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DurationPill(plan.validityDays)
                            Text(
                                "${region.flag} ${region.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    SummaryLine(tr("السعر"), "${formatUsdt(plan.priceUsdt)} USDT", emphasized = true)
                    balanceUsdt?.let { SummaryLine(tr("الرصيد المتاح"), "${formatUsdt(it)} USDT") }

                    Text(
                        tr("السعر النهائي شامل لرسوم التفعيل والتأسيس لمرة واحدة وضرائب الشبكة. إن فشل التفعيل يُعاد المبلغ تلقائياً."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (insufficient) {
                        Text(
                            tr("رصيدك غير كافٍ لإتمام هذه الباقة."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            },
            confirmButton = {
                if (insufficient) {
                    Button(
                        onClick = { confirming = null; onTopUp() },
                        colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
                    ) { Text(tr("شحن الرصيد"), fontWeight = FontWeight.Bold) }
                } else {
                    Button(
                        enabled = !buying,
                        colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
                        onClick = {
                            buying = true
                            scope.launch {
                                val result = runCatching { BitcallServicesRemote.buyEsim(plan, requestKey) }
                                buying = false
                                confirming = null
                                result.onSuccess { response ->
                                    when {
                                        response.ok || response.status == "provisioning" || response.status == "pending_verification" ->
                                            purchase = response
                                        response.code == "PRICE_CHANGED" -> {
                                            // Nothing was bought: keep the key, refresh the price list.
                                            purchaseError = bitcallErrorMessage(response.code) + "\n" + bitcallErrorDebug(response.code, response.detail)
                                            reloadTick++
                                        }
                                        else -> {
                                            // The attempt ended (refunded or refused): a retry must be a new attempt.
                                            purchaseError = bitcallErrorMessage(response.code) + "\n" + bitcallErrorDebug(response.code, response.detail)
                                            requestKey = BitcallServicesRemote.newRequestKey()
                                        }
                                    }
                                }.onFailure {
                                    purchaseError = tr("تعذّر إتمام الطلب الآن.") + "\n" + bitcallErrorDebug((it as? BitcallServiceException)?.code, (it as? BitcallServiceException)?.detail ?: it.message)
                                }
                            }
                        },
                    ) { Text(if (buying) tr("جارٍ الشراء…") else tr("ادفع وفعّل الآن"), fontWeight = FontWeight.Bold) }
                }
            },
            dismissButton = {
                TextButton(enabled = !buying, onClick = { confirming = null }) { Text(tr("إلغاء")) }
            },
        )
    }

    purchase?.let { response ->
        EsimResultDialog(
            initial = response,
            onDismiss = {
                purchase = null
                requestKey = BitcallServicesRemote.newRequestKey()
            },
        )
    }
}

/** Plan card: data as the headline, duration as a gold pill, region with its flag, price and a gold buy button. */
@Composable
private fun PlanCard(plan: EsimPlan, region: RegionOption, popular: Boolean, onBuy: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, if (popular) NoGold else NoGoldBorder, CardShape)
            .clickable(role = Role.Button, onClick = onBuy)
            .padding(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (popular) {
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(NoGold)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text(tr("الأكثر طلباً"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = NoOnGold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(NoGoldSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.SimCard, null, tint = NoGold)
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        dataTitle(plan.dataGb),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DurationPill(plan.validityDays)
                        Text(
                            "${region.flag} ${region.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(formatUsdt(plan.priceUsdt), fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
                        Text("USDT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(
                        onClick = onBuy,
                        shape = PillShape,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
                    ) {
                        Text(tr("شراء"), fontWeight = FontWeight.Black, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun DurationPill(days: Int) {
    Box(
        modifier = Modifier
            .clip(PillShape)
            .border(1.dp, NoGoldBorder, PillShape)
            .background(NoGoldSoft)
            .padding(horizontal = 10.dp, vertical = 2.dp),
    ) {
        Text(durationLabel(days), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = NoGold)
    }
}

@Composable
private fun SummaryLine(label: String, value: String, emphasized: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasized) FontWeight.Black else FontWeight.Bold,
            color = if (emphasized) NoGold else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun EsimResultDialog(initial: EsimOrderResponse, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var state by remember { mutableStateOf(initial) }

    // Poll until the eSIM is delivered, the order needs review, or the order is refunded.
    LaunchedEffect(state.orderId, state.status) {
        val id = state.orderId ?: return@LaunchedEffect
        if (state.status != "provisioning" && state.status != "pending_verification") return@LaunchedEffect
        repeat(MAX_POLLS) {
            delay(POLL_INTERVAL_MS)
            val next = runCatching { BitcallServicesRemote.esimStatus(id) }.getOrNull() ?: return@repeat
            state = next
            if (next.status == "delivered" || next.status == "review" || !next.ok) return@LaunchedEffect
        }
    }

    val code = state.activationCode
    val qr = remember(code) { code?.let { qrBitmap(it) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("شريحتك جاهزة"), fontWeight = FontWeight.Black) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    state.status == "delivered" && qr != null && code != null -> {
                        Image(
                            bitmap = qr.asImageBitmap(),
                            contentDescription = tr("رمز QR لتفعيل الشريحة"),
                            modifier = Modifier.size(220.dp).background(androidx.compose.ui.graphics.Color.White),
                        )
                        Text(tr("امسح الرمز من إعدادات الهاتف لإضافة الشريحة"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        state.smdpAddress?.let {
                            DetailLine(tr("عنوان SM-DP+"), it)
                        }
                        SelectionContainer { DetailLine(tr("رمز التفعيل"), code) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(code))
                                android.widget.Toast.makeText(ctx, tr("تم نسخ رمز التفعيل"), android.widget.Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp))
                                Text(" " + tr("نسخ"))
                            }
                            OutlinedButton(onClick = { shareEsim(ctx, qr, code) }) {
                                Icon(Icons.Filled.Share, null, modifier = Modifier.size(16.dp))
                                Text(" " + tr("مشاركة QR"))
                            }
                        }
                    }
                    state.status == "review" -> Text(
                        tr("طلبك قيد المراجعة من فريق الدعم. لن يُخصم أي مبلغ إضافي."),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    !state.ok -> Text(bitcallErrorMessage(state.code), color = MaterialTheme.colorScheme.error)
                    else -> {
                        CircularProgressIndicator(color = NoGold)
                        Text(
                            tr("جارٍ تجهيز الشريحة… يمكنك إغلاق هذه النافذة وستجدها في سجل الطلبات."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
    }
}

/** Renders the activation string as a QR bitmap. The string is the QR payload itself. */
private fun qrBitmap(text: String, size: Int = 640): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        for (x in 0 until size) {
            pixels[y * size + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

/** Shares the QR image through the app's existing FileProvider, as HomeScreen does for the app icon. */
private fun shareEsim(ctx: Context, qr: Bitmap, code: String) {
    runCatching {
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "esim_qr.png")
        FileOutputStream(file).use { qr.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.shareprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, code)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, tr("مشاركة رمز الشريحة")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Headline for a plan: the data amount, or the unlimited label when the plan has no cap. */
private fun dataTitle(gb: Double): String =
    if (gb <= 0.0) tr("باقة مفتوحة (Unlimited)") else formatGb(gb)

/** Arabic duration label for the gold pill. */
private fun durationLabel(days: Int): String = when (days) {
    1 -> tr("1 يوم")
    3 -> tr("3 أيام")
    7 -> tr("7 أيام")
    30 -> tr("30 يوماً")
    else -> "$days ${tr("يوم")}"
}

/**
 * Under 1 GB shows megabytes (500 MB). From 1 GB up, two decimals at most with no trailing zeros
 * (1.5 GB, 2 GB). Zero means unlimited data. Locale.US keeps the decimal point consistent in Arabic locales.
 */
private fun formatGb(gb: Double): String {
    if (gb <= 0.0) return tr("إنترنت")
    val mb = Math.round(gb * 1024.0)
    if (gb < 1.0) return if (mb >= 1024) "1 GB" else "$mb MB"
    val text = String.format(Locale.US, "%.2f", gb).trimEnd('0').trimEnd('.')
    return "$text GB"
}

private fun formatUsdt(v: Double): String = String.format(Locale.US, "%.2f", v)
