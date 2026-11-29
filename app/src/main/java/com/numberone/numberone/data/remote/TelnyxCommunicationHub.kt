package com.numberone.numberone.data.remote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.*
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.core.theme.NumberOneColors
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.util.UUID

private const val BILLING_TAG = "BitcallBilling"

@Serializable
private data class WalletBalanceRow(val balance: Double = 0.0)

private fun rateForDestination(number: String): Double {
    val clean = number.replace(Regex("[^+0-9]"), "")
    return when {
        clean.startsWith("+963") || clean.startsWith("00963") || clean.startsWith("963") -> 0.70
        clean.startsWith("+1") || clean.startsWith("+44") || clean.startsWith("+49") || clean.startsWith("+31") -> 0.05
        else -> 0.12
    }
}

data class PhoneContactItem(val name: String, val phone: String)

suspend fun loadDeviceContacts(ctx: Context): List<PhoneContactItem> = withContext(Dispatchers.IO) {
    val list = mutableListOf<PhoneContactItem>()
    val seen = mutableSetOf<String>()
    runCatching {
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )?.use { c ->
            val ni = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val pi = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext() && list.size < 400) {
                val n = if (ni >= 0) c.getString(ni)?.trim().orEmpty() else ""
                val raw = if (pi >= 0) c.getString(pi)?.replace(Regex("[^+0-9]"), "").orEmpty() else ""
                if (n.isNotBlank() && raw.length >= 6 && seen.add("$n|$raw")) list += PhoneContactItem(n, raw)
            }
        }
    }
    list
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CallsTab(
    offer: TelnyxOffer?,
    activity: TelnyxUserActivity?,
    selectedCaller: String,
    onSelectCaller: (String) -> Unit,
    onOpenBuyNumber: () -> Unit,
    onOpenMessageTo: (String) -> Unit,
    onRefreshAll: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val sipEngine = remember { BitcallSipEngine() }
    val sipCreds = remember { SipCredentialsRepository() }
    var subTab by remember { mutableIntStateOf(0) }
    var dial by remember { mutableStateOf("+963") }
    var hasMic by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasMic = it }
    var hasContacts by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) }
    val contactsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasContacts = it }
    var contacts by remember { mutableStateOf<List<PhoneContactItem>>(emptyList()) }
    var contactQuery by remember { mutableStateOf("") }
    var calling by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var didRing by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var speaker by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var localLogs by remember { mutableStateOf(ctx.getSharedPreferences("no_calls", Context.MODE_PRIVATE).getStringSet("list", emptySet())?.toList()?.sortedDescending().orEmpty()) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var activeDest by remember { mutableStateOf("") }
    var activeCallRef by remember { mutableStateOf<UUID?>(null) }
    var walletBalance by remember { mutableDoubleStateOf(offer?.walletBalance ?: 0.0) }

    LaunchedEffect(offer?.walletBalance) { if (offer != null) walletBalance = offer.walletBalance }
    LaunchedEffect(Unit) {
        com.numberone.numberone.data.repository.WalletRepositoryImpl().getWallet()
            .onSuccess { walletBalance = it.balance }
            .onFailure { AppLog.warn(BILLING_TAG, "wallet balance unavailable", it) }
    }

    fun settleAndEnd(msg: String? = null) {
        val dur = elapsedSec
        val destNum = activeDest
        val refId = activeCallRef
        sipEngine.stopCall()
        val wasRinging = didRing
        calling = false; connected = false; didRing = false; muted = false; speaker = false; elapsedSec = 0
        activeDest = ""; activeCallRef = null
        runCatching { audio.isSpeakerphoneOn = false; audio.mode = AudioManager.MODE_NORMAL }
        statusText = msg ?: tr("تم إنهاء المكالمة ✓")
        if (destNum.isNotBlank()) {
            val stamp = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
            val cost = if (dur > 0) ((dur + 59) / 60) * rateForDestination(destNum) else 0.0
            val entry = "$stamp|$destNum|$dur|${formatAmount(cost)}"
            val updated = (listOf(entry) + localLogs).distinct().take(40)
            localLogs = updated
            ctx.getSharedPreferences("no_calls", Context.MODE_PRIVATE).edit().putStringSet("list", updated.toSet()).apply()
        }
        val billSec = if (dur > 0) dur else 0
        if (billSec > 0 && destNum.isNotBlank() && refId != null) {
            val rate = if (dur > 0) rateForDestination(destNum) else 0.10
            scope.launch {
                // charge_bitcall_call is idempotent per call_ref, so retrying cannot charge twice.
                var billed: Double? = null
                for (attempt in 1..3) {
                    val result = runCatching {
                        SupabaseClientProvider.client.postgrest.rpcRaw(
                            "charge_bitcall_call",
                            buildJsonObject {
                                put("p_destination", destNum)
                                put("p_duration_sec", billSec)
                                put("p_rate_per_min", rate)
                                put("p_call_ref", refId.toString())
                            }
                        ).trim().trim('"').toDoubleOrNull()
                    }
                    billed = result.getOrNull()
                    if (billed != null) break
                    AppLog.warn(BILLING_TAG, "call settlement attempt $attempt failed", result.exceptionOrNull())
                    delay(1500L * attempt)
                }
                val settled = billed
                if (settled != null) walletBalance = settled
                else AppLog.error(BILLING_TAG, "call $refId was not settled; needs reconciliation")
                onRefreshAll()
            }
        } else onRefreshAll()
    }

    LaunchedEffect(calling, statusText) { if (!calling && !statusText.isNullOrBlank()) { delay(300L); statusText = ""; subTab = 0 } }
    DisposableEffect(Unit) { onDispose { sipEngine.stopCall() } }
    LaunchedEffect(hasContacts) { if (hasContacts) contacts = loadDeviceContacts(ctx) }
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        val rate = rateForDestination(activeDest)
        val maxSec = if (rate > 0.0) ((walletBalance / rate) * 60.0).toInt().coerceAtLeast(10) else 3600
        while (connected) { delay(1000L); elapsedSec += 1; if (elapsedSec >= maxSec) { settleAndEnd(tr("انتهى الرصيد المتاح للمكالمة")); break } }
    }

    fun startCallTo(target: String) {
        var clean = target.replace(Regex("[^+0-9]"), "")
        if (clean.startsWith("00")) clean = "+" + clean.substring(2)
        else if (clean.startsWith("09") && clean.length == 10) clean = "+963" + clean.substring(1)
        if (!clean.startsWith("+")) clean = "+$clean"
        if (!hasMic) { micPerm.launch(Manifest.permission.RECORD_AUDIO); return }
        if (clean.length < 8) { statusText = tr("أدخل الرقم كاملاً مع رمز الدولة مثل +9639..."); return }
        val minRate = rateForDestination(clean)
        if (walletBalance < minRate) { statusText = trf("رصيدك غير كافٍ. تحتاج على الأقل {0} USDT للدقيقة", formatAmount(minRate)); return }

        dial = clean; subTab = 0; calling = true; connected = false; didRing = false; elapsedSec = 0
        activeDest = clean; activeCallRef = UUID.randomUUID()
        statusText = tr("جارٍ تأمين قناة الاتصال الدولية…")
        audio.mode = AudioManager.MODE_IN_COMMUNICATION

        scope.launch {
            val creds = sipCreds.fetch().getOrElse { e ->
                settleAndEnd(tr("تعذّر إتمام المكالمة: ") + (e.message ?: ""))
                return@launch
            }
            sipEngine.startCall(clean, creds, scope) { st, err ->
                when (st) {
                    BitcallSipEngine.CallState.DIALING -> statusText = trf("جارٍ الاتصال بـ {0}…", ltr(clean))
                    BitcallSipEngine.CallState.RINGING -> { didRing = true; statusText = trf("يرن الآن: {0}", ltr(clean)) }
                    BitcallSipEngine.CallState.CONNECTED -> { connected = true; if (elapsedSec < 1) elapsedSec = 1; elapsedSec = 0; statusText = trf("مكالمة نشطة • {0}", ltr(clean)) }
                    BitcallSipEngine.CallState.ENDED -> settleAndEnd(tr("انتهت المكالمة"))
                    BitcallSipEngine.CallState.ERROR -> settleAndEnd(tr("تعذّر إتمام المكالمة: ") + (err ?: ""))
                    else -> Unit
                }
            }
        }
    }

    val currentRate = rateForDestination(dial)
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("المكالمات الدولية"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(successColor()))
                Text(tr("البوابة جاهزة"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = successColor())
            }
        }
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
            val subTabs = listOf(tr("لوحة الأرقام"), tr("السجل"), tr("جهات الاتصال"))
            Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                subTabs.forEachIndexed { idx, label ->
                    val sel = subTab == idx
                    Surface(onClick = { subTab = idx }, shape = RoundedCornerShape(10.dp), color = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent, modifier = Modifier.weight(1f)) {
                        Text(label, modifier = Modifier.padding(vertical = 9.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        when (subTab) {
            0 -> Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)) {
                        Text(trf("الرصيد: {0} USDT • الدقيقة: {1} USDT", formatAmount(walletBalance), formatAmount(currentRate)), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(ltr(dial.ifBlank { "+" }), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
                        if (!calling && dial.isNotEmpty()) IconButton(onClick = { dial = dial.dropLast(1) }) { Icon(Icons.AutoMirrored.Filled.Backspace, null) }
                    }
                    val timer = if (connected) " (${elapsedSec / 60}:${(elapsedSec % 60).toString().padStart(2, '0')})" else ""
                    statusText?.let { Text(it + timer, style = MaterialTheme.typography.bodySmall, color = if (connected) successColor() else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) }
                    if (calling) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        FilledTonalIconButton(onClick = { muted = !muted; sipEngine.muted.set(muted) }) { Icon(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, null) }
                        FilledTonalIconButton(onClick = { speaker = !speaker; audio.isSpeakerphoneOn = speaker }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = if (speaker) MaterialTheme.colorScheme.primary else LocalContentColor.current) }
                    }
                }
                val haptic = LocalHapticFeedback.current
                val keys = listOf(listOf("1" to "", "2" to "ABC", "3" to "DEF"), listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"), listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"), listOf("*" to "", "0" to "+", "#" to ""))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    keys.forEach { row ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            row.forEach { (digit, letters) ->
                                Box(modifier = Modifier.size(64.dp).clip(CircleShape).clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (calling) sipEngine.sendDtmf(digit)
                                    else { sipEngine.playKeyTone(digit); if (dial.length < 18) dial += if (digit == "0" && dial.isEmpty()) "+" else digit }
                                }, contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(digit, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                        if (letters.isNotEmpty()) Text(letters, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.2.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                }
                Box(modifier = Modifier.padding(bottom = 8.dp).size(66.dp).shadow(12.dp, CircleShape).clip(CircleShape).background(if (calling) dangerColor() else NumberOneColors.GoldMid).clickable { if (calling) settleAndEnd(tr("تم إنهاء المكالمة")) else startCallTo(dial) }, contentAlignment = Alignment.Center) {
                    Icon(if (calling) Icons.Filled.CallEnd else Icons.Filled.Call, null, tint = if (calling) Color.White else NumberOneColors.Obsidian, modifier = Modifier.size(28.dp))
                }
            }
            1 -> Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val calls = activity?.recentCalls.orEmpty()
                if (localLogs.isEmpty() && calls.isEmpty()) NOCard { Text(tr("لا توجد مكالمات مسجلة بعد."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                else {
                    localLogs.forEach { raw ->
                        val parts = raw.split("|")
                        val t = parts.getOrNull(0).orEmpty()
                        val num = parts.getOrNull(1).orEmpty()
                        val sec = parts.getOrNull(2)?.toIntOrNull() ?: 0
                        val cst = parts.getOrNull(3).orEmpty()
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.AutoMirrored.Filled.CallMade, null, tint = if (sec > 0) successColor() else dangerColor(), modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ltr(num), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("$t • ${sec}s • $cst USDT", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { startCallTo(num) }) { Icon(Icons.Filled.Call, null, tint = MaterialTheme.colorScheme.primary) }
                            }
                        }
                    }
                    calls.forEach { c ->
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.AutoMirrored.Filled.CallMade, null, tint = successColor(), modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(c.description.ifBlank { tr("مكالمة صوتية دولية") }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${c.createdAt.take(16).replace("T", " ")} • ${formatAmount(c.amount)} ${c.currency}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                }
            }
            else -> Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!hasContacts) NOCard { Text(tr("اسمح بالوصول إلى جهات الاتصال للاتصال بأصدقائك مباشرة."), style = MaterialTheme.typography.bodySmall); Button(onClick = { contactsPerm.launch(Manifest.permission.READ_CONTACTS) }) { Text(tr("السماح بجهات الاتصال"), fontWeight = FontWeight.Bold) } }
                else {
                    OutlinedTextField(value = contactQuery, onValueChange = { contactQuery = it }, placeholder = { Text(tr("بحث في جهات الاتصال…")) }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                    val filtered = remember(contacts, contactQuery) { if (contactQuery.isBlank()) contacts else contacts.filter { it.name.contains(contactQuery, true) || it.phone.contains(contactQuery) } }
                    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        filtered.forEach { person ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Text(person.name.take(2), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary) }
                                Column(modifier = Modifier.weight(1f)) { Text(person.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(ltr(person.phone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                IconButton(onClick = { startCallTo(person.phone) }) { Icon(Icons.Filled.Call, null, tint = MaterialTheme.colorScheme.primary) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MessagesTab(offer: TelnyxOffer?, activity: TelnyxUserActivity?, initialRecipient: String?, onClearInitialRecipient: () -> Unit, onOpenLegacySmsInbox: () -> Unit, onRefreshAll: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(tr("الرسائل"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(14.dp))
            Column(modifier = Modifier.fillMaxSize().padding(bottom = 64.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.AutoMirrored.Filled.Message, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f), modifier = Modifier.size(54.dp))
                Spacer(Modifier.height(12.dp))
                Text(tr("لا توجد رسائل بعد"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(tr("ستصل الرسائل والأكواد الواردة إلى رقمك هنا."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
        FloatingActionButton(
            onClick = onOpenLegacySmsInbox,
            containerColor = NumberOneColors.GoldMid,
            contentColor = NumberOneColors.Obsidian,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.align(Alignment.BottomStart).padding(bottom = 8.dp)
        ) {
            Icon(Icons.Filled.Create, contentDescription = tr("رسالة جديدة"))
        }
    }
}
