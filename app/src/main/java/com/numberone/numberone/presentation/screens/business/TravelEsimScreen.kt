package com.numberone.numberone.presentation.screens.business

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.numberone.numberone.core.components.GroupedSurface
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.BitcallServiceException
import com.numberone.numberone.data.remote.BitcallServicesRemote
import com.numberone.numberone.data.remote.EsimOrderResponse
import com.numberone.numberone.data.remote.EsimPlan
import com.numberone.numberone.data.remote.bitcallErrorDebug
import com.numberone.numberone.data.remote.bitcallErrorMessage
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

private data class RegionOption(val label: String, val apiValue: String)

private val REGIONS = listOf(
    RegionOption("أوروبا", "Europe"),
    RegionOption("تركيا", "Turkey"),
    RegionOption("الإمارات", "UAE"),
    RegionOption("السعودية", "Saudi Arabia"),
    RegionOption("عالمي", "Global"),
)

private const val MAX_POLLS = 20
private const val POLL_INTERVAL_MS = 3_000L

@Composable
fun TravelEsimScreen(onBack: () -> Unit, onTopUp: () -> Unit) {
    val scope = rememberCoroutineScope()
    var region by remember { mutableStateOf(REGIONS.first()) }
    var plans by remember { mutableStateOf<List<EsimPlan>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<EsimPlan?>(null) }
    var buying by remember { mutableStateOf(false) }
    var purchaseError by remember { mutableStateOf<String?>(null) }
    var purchase by remember { mutableStateOf<EsimOrderResponse?>(null) }
    // One key per attempt: a retry of the same attempt reuses it, so the server never double-debits.
    var requestKey by remember { mutableStateOf(BitcallServicesRemote.newRequestKey()) }
    var reloadTick by remember { mutableStateOf(0) }

    LaunchedEffect(region, reloadTick) {
        loading = true
        loadError = null
        runCatching { BitcallServicesRemote.esimPlans(region.apiValue) }
            .onSuccess { plans = it }
            .onFailure {
                plans = emptyList()
                loadError = tr("تعذّر تحميل الباقات") + "\n" + bitcallErrorDebug((it as? BitcallServiceException)?.code, (it as? BitcallServiceException)?.detail ?: it.message)
            }
        loading = false
    }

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

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(REGIONS) { option ->
                    FilterChip(
                        selected = option == region,
                        onClick = { region = option },
                        label = { Text(option.label, fontWeight = FontWeight.Bold) },
                    )
                }
            }

            when {
                loading -> Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                loadError != null -> Text(loadError!!, color = MaterialTheme.colorScheme.error)
                plans.isEmpty() -> Text(
                    tr("لا توجد باقات متاحة لهذه المنطقة حالياً."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> GroupedSurface {
                    plans.forEachIndexed { index, plan ->
                        PlanRow(plan = plan, onBuy = {
                            purchaseError = null
                            confirming = plan
                        })
                        if (index < plans.lastIndex) HorizontalDivider(
                            modifier = Modifier.padding(start = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }
                }
            }

            purchaseError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }

    confirming?.let { plan ->
        AlertDialog(
            onDismissRequest = { if (!buying) confirming = null },
            title = { Text(tr("تأكيد شراء الباقة"), fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(plan.name, fontWeight = FontWeight.Bold)
                    Text(
                        "${formatGb(plan.dataGb)} • ${plan.validityDays} ${tr("يوم")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        tr("السعر النهائي شامل لرسوم التفعيل والتأسيس لمرة واحدة وضرائب الشبكة."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("${formatUsdt(plan.priceUsdt)} USDT", fontWeight = FontWeight.Black)
                    Text(
                        tr("سيُخصم المبلغ من رصيد محفظتك فوراً، وإن فشل التفعيل يُعاد إليك تلقائياً."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !buying,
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

@Composable
private fun PlanRow(plan: EsimPlan, onBuy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onBuy)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.SimCard, null, tint = MaterialTheme.colorScheme.primary)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(plan.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
            Text(
                "${formatGb(plan.dataGb)} • ${plan.validityDays} ${tr("يوم")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${formatUsdt(plan.priceUsdt)} USDT", fontWeight = FontWeight.Black)
            Text(tr("شراء ›"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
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
                        CircularProgressIndicator()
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

