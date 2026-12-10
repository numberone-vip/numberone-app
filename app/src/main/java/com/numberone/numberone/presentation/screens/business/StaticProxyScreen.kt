package com.numberone.numberone.presentation.screens.business

import com.numberone.numberone.core.util.ErrorSanitizer

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.ProxyBuyResult
import com.numberone.numberone.data.remote.ProxyCatalog
import com.numberone.numberone.data.remote.ProxyCountry
import com.numberone.numberone.data.remote.ProxyOrder
import com.numberone.numberone.data.remote.ProxyServicesRemote
import java.util.Locale
import kotlinx.coroutines.launch

// Brand palette. Replace with NumberOneColors tokens if they exist.
private val NoGold = Color(0xFFD4AF37)
private val NoGoldSoft = NoGold.copy(alpha = 0.16f)
private val NoGoldBorder = NoGold.copy(alpha = 0.45f)
private val NoOnGold = Color(0xFF1A1400)
private val CardShape = RoundedCornerShape(20.dp)
private val PillShape = RoundedCornerShape(50)
private val PERIOD_OPTIONS = listOf(7, 14, 30, 90)

@Composable
fun StaticProxyScreen(onBack: () -> Unit, onTopUp: () -> Unit, balanceUsdt: Double? = null) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var catalog by remember { mutableStateOf<ProxyCatalog?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }

    var type by rememberSaveable { mutableStateOf("isp") }
    var countryCode by rememberSaveable { mutableStateOf("US") }
    var periodDays by rememberSaveable { mutableStateOf(30) }

    var confirming by remember { mutableStateOf(false) }
    var buying by remember { mutableStateOf(false) }
    var buyError by remember { mutableStateOf<String?>(null) }
    var bought by remember { mutableStateOf<ProxyOrder?>(null) }
    // One key per purchase attempt. Kept on network errors and pending states so a retry is never charged twice.
    var requestKey by remember { mutableStateOf(ProxyServicesRemote.newRequestKey()) }

    LaunchedEffect(reloadTick) {
        loading = true
        loadError = null
        runCatching { ProxyServicesRemote.catalog() }
            .onSuccess { catalog = it }
            .onFailure { loadError = tr("تعذّر تحميل البروكسيات. حاول مرة أخرى.") }
        loading = false
    }

    val countries: List<ProxyCountry> = catalog?.countries.orEmpty()
    val selectedCountry = countries.firstOrNull { it.code == countryCode }
    val price: Double? = catalog?.prices?.firstOrNull {
        it.proxyType == type && it.countryCode == countryCode && it.periodDays == periodDays
    }?.priceUsdt
    val balance: Double? = catalog?.balanceUsdt ?: balanceUsdt
    val insufficient = price != null && balance != null && balance < price

    NOScaffold(title = tr("البروكسيات الثابتة"), onBack = onBack) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(
                tr("عنوان IP ثابت لحسابك، بمنفذَي HTTP و SOCKS5، يعمل لمدة تختارها. يُدفع من رصيد محفظتك بـ USDT."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (loading && catalog == null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NoGold)
                }
            }
            loadError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            if (catalog != null) {
                SectionTitle(tr("نوع البروكسي"))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TypeCard(
                        title = tr("سكني ثابت (ISP)"),
                        subtitle = tr("يبدو كمستخدم منزلي حقيقي"),
                        icon = Icons.Filled.Shield,
                        selected = type == "isp",
                        onClick = { type = "isp" },
                        modifier = Modifier.weight(1f),
                    )
                    TypeCard(
                        title = tr("مخصص (IPv4)"),
                        subtitle = tr("اقتصادي وسريع للاستخدام العام"),
                        icon = Icons.Filled.Lan,
                        selected = type == "ipv4",
                        onClick = { type = "ipv4" },
                        modifier = Modifier.weight(1f),
                    )
                }

                SectionTitle(tr("الدولة"))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(countries) { c ->
                        CountryPill(country = c, selected = c.code == countryCode, onClick = { countryCode = c.code })
                    }
                }

                SectionTitle(tr("المدة"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PERIOD_OPTIONS.forEach { days ->
                        PeriodPill(
                            days = days,
                            selected = days == periodDays,
                            onClick = { periodDays = days },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                SummaryCard(
                    countryFlag = selectedCountry?.flag.orEmpty(),
                    countryName = selectedCountry?.name.orEmpty(),
                    typeLabel = if (type == "isp") tr("سكني ثابت (ISP)") else tr("مخصص (IPv4)"),
                    periodDays = periodDays,
                    price = price,
                    balance = balance,
                    insufficient = insufficient,
                    onBuy = { buyError = null; confirming = true },
                    onTopUp = onTopUp,
                )

                buyError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                if (catalog!!.active.isNotEmpty()) {
                    SectionTitle(tr("بروكسياتي النشطة"))
                    catalog!!.active.forEach { order ->
                        ActiveProxyCard(
                            order = order,
                            flag = countries.firstOrNull { it.code == order.countryCode }?.flag.orEmpty(),
                            onCopy = { label, value ->
                                clipboard.setText(AnnotatedString(value))
                                Toast.makeText(ctx, "${tr("تم نسخ")} $label", Toast.LENGTH_SHORT).show()
                            },
                        )
                    }
                }

                HowToUseCard()
            }
        }
    }

    if (confirming && price != null) {
        AlertDialog(
            onDismissRequest = { if (!buying) confirming = false },
            shape = RoundedCornerShape(24.dp),
            title = { Text(tr("تأكيد شراء البروكسي"), fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SummaryLine(tr("الدولة"), "${selectedCountry?.flag.orEmpty()} ${selectedCountry?.name.orEmpty()}")
                    SummaryLine(tr("النوع"), if (type == "isp") tr("سكني ثابت (ISP)") else tr("مخصص (IPv4)"))
                    SummaryLine(tr("المدة"), durationText(periodDays))
                    HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)
                    SummaryLine(tr("السعر"), "${formatUsdt(price)} USDT", emphasized = true)
                    balance?.let { SummaryLine(tr("الرصيد المتاح"), "${formatUsdt(it)} USDT") }
                    Text(
                        tr("يُخصم المبلغ فوراً، وإن تعذّر تجهيز البروكسي يُعاد إلى رصيدك تلقائياً."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !buying,
                    colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
                    onClick = {
                        buying = true
                        scope.launch {
                            val result = runCatching {
                                ProxyServicesRemote.buy(type, countryCode, periodDays, requestKey)
                            }
                            buying = false
                            confirming = false
                            result.onSuccess { outcome ->
                                when (outcome) {
                                    is ProxyBuyResult.Success -> {
                                        bought = outcome.order
                                        requestKey = ProxyServicesRemote.newRequestKey()
                                        reloadTick++
                                    }
                                    is ProxyBuyResult.Failure -> {
                                        buyError = proxyErrorMessage(outcome.code)
                                        // Only settled outcomes get a new key. Pending ones must reconcile on retry.
                                        if (outcome.code != "PENDING" && outcome.code != "RECONCILE_NEEDED") {
                                            requestKey = ProxyServicesRemote.newRequestKey()
                                        }
                                        if (outcome.code == "INSUFFICIENT_BALANCE") reloadTick++
                                    }
                                }
                            }.onFailure {
                                buyError = tr("تعذّر الاتصال بالخدمة. أعد المحاولة، ولن يُخصم المبلغ مرتين.")
                            }
                        }
                    },
                ) { Text(if (buying) tr("جارٍ الشراء…") else tr("ادفع وفعّل الآن"), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !buying, onClick = { confirming = false }) { Text(tr("إلغاء")) }
            },
        )
    }

    bought?.let { order ->
        AlertDialog(
            onDismissRequest = { bought = null },
            shape = RoundedCornerShape(24.dp),
            title = { Text(tr("بروكسيك جاهز"), fontWeight = FontWeight.Black) },
            text = {
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        DetailLine(tr("عنوان IP"), order.ip)
                        DetailLine(tr("HTTP"), order.httpLine())
                        DetailLine(tr("SOCKS5"), order.socks5Line())
                    }
                }
            },
            confirmButton = { TextButton(onClick = { bought = null }) { Text(tr("إغلاق")) } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black, color = NoGold)
}

@Composable
private fun TypeCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(CardShape)
            .background(if (selected) NoGoldSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(if (selected) 1.5.dp else 1.dp, if (selected) NoGold else NoGoldBorder, CardShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = NoGold, modifier = Modifier.size(26.dp))
        Text(title, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleSmall)
        Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CountryPill(country: ProxyCountry, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(PillShape)
            .background(if (selected) NoGold else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(1.dp, if (selected) NoGold else NoGoldBorder, PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            "${country.flag} ${country.name}",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (selected) NoOnGold else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun PeriodPill(days: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(PillShape)
            .background(if (selected) NoGold else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(1.dp, if (selected) NoGold else NoGoldBorder, PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            durationText(days),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Black,
            color = if (selected) NoOnGold else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SummaryCard(
    countryFlag: String,
    countryName: String,
    typeLabel: String,
    periodDays: Int,
    price: Double?,
    balance: Double?,
    insufficient: Boolean,
    onBuy: () -> Unit,
    onTopUp: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, NoGoldBorder, CardShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("$countryFlag $countryName", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
        Text(
            "$typeLabel • ${durationText(periodDays)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("السعر"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    price?.let { formatUsdt(it) } ?: "—",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                    color = NoGold,
                )
                Text("USDT", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        balance?.let {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr("الرصيد المتاح"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${formatUsdt(it)} USDT", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            }
        }

        if (price == null) {
            Text(tr("لا يتوفر سعر لهذا الاختيار حالياً."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        } else if (insufficient) {
            Text(tr("رصيدك غير كافٍ لهذه الباقة."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            Button(
                onClick = onTopUp,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = PillShape,
                colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
            ) { Text(tr("شحن الرصيد"), fontWeight = FontWeight.Black) }
        } else {
            Button(
                onClick = onBuy,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = PillShape,
                colors = ButtonDefaults.buttonColors(containerColor = NoGold, contentColor = NoOnGold),
            ) { Text(tr("شراء الآن"), fontWeight = FontWeight.Black) }
        }
    }
}

@Composable
private fun ActiveProxyCard(order: ProxyOrder, flag: String, onCopy: (String, String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, NoGoldBorder, CardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier.size(42.dp).clip(CircleShape).background(NoGoldSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Public, null, tint = NoGold)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("$flag ${order.countryName}", fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleSmall)
                Text(
                    order.proxyTypeLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .clip(PillShape)
                    .background(NoGoldSoft)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    order.expiresAt?.take(10)?.let { "${tr("ينتهي")} $it" } ?: durationText(order.periodDays),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = NoGold,
                )
            }
        }

        // Full-line copies in the requested format.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onCopy("HTTP", order.httpLine()) },
                modifier = Modifier.weight(1f),
                shape = PillShape,
            ) {
                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp), tint = NoGold)
                Text(" HTTP", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { onCopy("SOCKS5", order.socks5Line()) },
                modifier = Modifier.weight(1f),
                shape = PillShape,
            ) {
                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp), tint = NoGold)
                Text(" SOCKS5", fontWeight = FontWeight.Bold)
            }
        }

        HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)

        // Individual field copies.
        val cardScope = rememberCoroutineScope()
        var checking by remember { mutableStateOf(false) }
        var checkResult by remember { mutableStateOf<String?>(null) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            OutlinedButton(
                onClick = {
                    if (checking) return@OutlinedButton
                    checking = true
                    checkResult = null
                    cardScope.launch {
                        val res = ProxyServicesRemote.checkProxy(order.ip, order.portHttp)
                        checkResult = res.fold(
                            onSuccess = { (alive, ms) ->
                                if (alive) "متصل وشغّال (${ms} ms)" else "غير مستجيب حالياً"
                            },
                            onFailure = { "تعذّر الفحص" }
                        )
                        checking = false
                    }
                },
                border = BorderStroke(1.dp, NoGoldBorder),
                shape = PillShape
            ) {
                Text(
                    if (checking) "جاري الفحص..." else "فحص حالة البروكسي",
                    color = NoGold,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            if (checkResult != null) {
                Text(
                    checkResult!!,
                    color = if (checkResult!!.contains("شغّال")) Color(0xFF4ADE80) else Color(0xFFF87171),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        FieldCopyRow(tr("عنوان IP"), order.ip) { onCopy(tr("عنوان IP"), order.ip) }
        FieldCopyRow(tr("Port HTTP"), order.portHttp.toString()) { onCopy("Port HTTP", order.portHttp.toString()) }
        FieldCopyRow(tr("Port SOCKS5"), order.portSocks5.toString()) { onCopy("Port SOCKS5", order.portSocks5.toString()) }
        FieldCopyRow(tr("اسم المستخدم"), order.username) { onCopy(tr("اسم المستخدم"), order.username) }
        FieldCopyRow(tr("كلمة المرور"), order.password) { onCopy(tr("كلمة المرور"), order.password) }
            FieldCopyRow(tr("رابط SOCKS5 جاهز"), order.socks5Line()) { onCopy(tr("رابط SOCKS5 جاهز"), order.socks5Line()) }
            FieldCopyRow(tr("رابط HTTP جاهز"), order.httpLine()) { onCopy(tr("رابط HTTP جاهز"), order.httpLine()) }
            OutlinedButton(
                onClick = {
                    val allText = buildString {
                        appendLine("IP: " + order.ip)
                        appendLine("HTTP Port: " + order.portHttp)
                        appendLine("SOCKS5 Port: " + order.portSocks5)
                        appendLine("Username: " + order.username)
                        appendLine("Password: " + order.password)
                        appendLine("SOCKS5 URL: " + order.socks5Line())
                        append("HTTP URL: " + order.httpLine())
                    }
                    onCopy(tr("كل بيانات البروكسي"), allText)
                },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, NoGoldBorder),
                shape = PillShape,
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = NoGold, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("نسخ كل البيانات بضغطة واحدة"), color = NoGold, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
    }
}

private fun ProxyOrder.proxyTypeLabel(): String =
    if (proxyType == "isp") tr("سكني ثابت (ISP)") else tr("مخصص (IPv4)")

@Composable
private fun FieldCopyRow(label: String, value: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onCopy) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "${tr("نسخ")} $label", tint = NoGold, modifier = Modifier.size(18.dp))
        }
    }
}

/** Collapsible guide: Wi-Fi manual proxy for browsing, and a system-wide app for all apps. */
@Composable
private fun HowToUseCard() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .border(1.dp, NoGoldBorder, CardShape)
            .clickable(role = Role.Button) { expanded = !expanded }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.HelpOutline, null, tint = NoGold)
            Text(tr("كيف أشغّل البروكسي؟"), fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = NoGold)
        }
        if (expanded) {
            HorizontalDivider(color = NoGoldBorder, thickness = 0.5.dp)
            GuideStep(
                title = tr("1) للتصفح عبر الواي فاي (المتصفح فقط)"),
                body = tr("الواي فاي ← تعديل الشبكة ← الوكيل: يدوي ← أدخل عنوان IP ومنفذ HTTP. عند فتح المتصفح سيطلب منك اسم المستخدم وكلمة المرور، فأدخلهما من بطاقتك."),
            )
            GuideStep(
                title = tr("2) لكل الهاتف والتطبيقات (الأفضل)"),
                body = tr("ثبّت تطبيق Super Proxy على الأندرويد، أو Shadowrocket أو Potatso على الآيفون، ثم أضف البروكسي بصيغة SOCKS5 أو HTTP. بهذه الطريقة يعمل على جميع التطبيقات وحسابات الدفع والإعلانات تلقائياً."),
            )
        }
    }
}

@Composable
private fun GuideStep(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = NoGold)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun DetailLine(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
    }
}

private fun durationText(days: Int): String = when (days) {
    7 -> tr("7 أيام")
    14 -> tr("14 يوماً")
    30 -> tr("30 يوماً")
    90 -> tr("90 يوماً")
    else -> "$days ${tr("يوم")}"
}

private fun proxyErrorMessage(code: String): String = when (code) {
    "INSUFFICIENT_BALANCE" -> tr("رصيدك غير كافٍ. اشحن المحفظة ثم أعد المحاولة.")
    "PROVIDER_ERROR" -> tr("تعذّر تجهيز البروكسي من المزوّد، ولم يُخصم أي مبلغ.")
    "PENDING" -> tr("طلبك قيد المعالجة، يرجى الانتظار قليلاً ثم المحاولة.")
    "RECONCILE_NEEDED" -> tr("تم الطلب وجارٍ التحقق من التسليم، وستظهر بياناتك في القائمة قريباً.")
    "PRICING_UNAVAILABLE" -> tr("الأسعار غير متاحة حالياً.")
    "ALREADY_SETTLED" -> tr("سبق معالجة هذا الطلب. أعد المحاولة.")
    else -> tr("تعذّر إتمام الطلب الآن.")
}

private fun formatUsdt(v: Double): String = String.format(Locale.US, "%.2f", v)
