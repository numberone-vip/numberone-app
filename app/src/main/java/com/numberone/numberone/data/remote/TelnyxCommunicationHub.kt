package com.numberone.numberone.data.remote

import com.numberone.numberone.presentation.screens.home.TrialShareCard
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
    onOpenWallet: () -> Unit,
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
    var maxSecServer by remember { mutableIntStateOf(0) }
    var trialEligible by remember { mutableStateOf(false) }
    var activeIsTrial by remember { mutableStateOf(false) }
    var trialEnded by remember { mutableStateOf(false) }
    var trialReason by remember { mutableStateOf("") }
    LaunchedEffect(calling) {
        if (!calling) {
            trialReason = runCatching { BitcallBilling.trialReason(com.numberone.numberone.core.util.DeviceId.get(ctx)) }.getOrDefault("")
            trialEligible = trialReason == "ok"
        }
    }
    var rateQuote by remember { mutableStateOf<Double?>(null) }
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
        val balanceBefore = walletBalance
        sipEngine.stopCall()
        com.numberone.numberone.calls.CallForegroundService.stop(ctx)
        calling = false; connected = false; didRing = false; muted = false; speaker = false; elapsedSec = 0; maxSecServer = 0
        activeDest = ""; activeCallRef = null; activeIsTrial = false
        runCatching { audio.isSpeakerphoneOn = false; audio.mode = AudioManager.MODE_NORMAL }
        statusText = msg ?: tr("تم إنهاء المكالمة ✓")
        if (refId == null) { onRefreshAll(); return }
        scope.launch {
            // The server computes the charge. An unanswered call settles at 0.00 USDT.
            var newBalance: Double? = null
            for (attempt in 1..3) {
                val result = runCatching { BitcallBilling.settle(refId) }
                newBalance = result.getOrNull()
                if (newBalance != null) break
                AppLog.warn(BILLING_TAG, "call settlement attempt $attempt failed", result.exceptionOrNull())
                delay(1500L * attempt)
            }
            val settled = newBalance
            if (settled != null) {
                val charged = (balanceBefore - settled).coerceAtLeast(0.0)
                walletBalance = settled
                if (destNum.isNotBlank()) {
                    val stamp = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
                    val entry = "$stamp|$destNum|$dur|${formatAmount(charged)}"
                    val updated = (listOf(entry) + localLogs).distinct().take(40)
                    localLogs = updated
                    ctx.getSharedPreferences("no_calls", Context.MODE_PRIVATE).edit().putStringSet("list", updated.toSet()).apply()
                }
            } else {
                // Not lost: the server finalizes this session automatically on the next call.
                AppLog.error(BILLING_TAG, "call $refId not settled; server will finalize it")
            }
            onRefreshAll()
        }
    }

    LaunchedEffect(calling, statusText) { if (!calling && !statusText.isNullOrBlank()) { delay(300L); statusText = ""; subTab = 0 } }
    DisposableEffect(Unit) { onDispose { settleAndEnd("navigate_away") } }
    LaunchedEffect(hasContacts) { if (hasContacts) contacts = loadDeviceContacts(ctx) }
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        // Heartbeat keeps the server session alive. If beats stop, the server bills up to the last one.
        launch {
            while (connected) {
                delay(30_000L)
                val ref = activeCallRef ?: break
                runCatching { BitcallBilling.heartbeat(ref) }
            }
        }
        while (connected) {
            delay(1000L)
            elapsedSec += 1
            if (maxSecServer > 0 && elapsedSec >= maxSecServer) {
                val wasTrial = activeIsTrial
                settleAndEnd(if (wasTrial) tr("انتهت مكالمتك التجريبية المجانية") else tr("انتهى الرصيد المتاح للمكالمة"))
                if (wasTrial) trialEnded = true
                break
            }
        }
    }

    fun startCallTo(target: String) {
        var clean = target.replace(Regex("[^+0-9]"), "")
        if (clean.startsWith("00")) clean = "+" + clean.substring(2)
        else if (clean.startsWith("09") && clean.length == 10) clean = "+963" + clean.substring(1)
        if (!clean.startsWith("+")) clean = "+$clean"
        if (!hasMic) { micPerm.launch(Manifest.permission.RECORD_AUDIO); return }
        if (clean.length < 8) { statusText = tr("أدخل الرقم كاملاً مع رمز الدولة مثل +9639..."); return }

        dial = clean; subTab = 0; calling = true; connected = false; didRing = false; elapsedSec = 0; maxSecServer = 0
        activeDest = clean
        statusText = tr("جارٍ تأمين قناة الاتصال الدولية…")
        audio.mode = AudioManager.MODE_IN_COMMUNICATION

        scope.launch {
            // 1) The server checks the balance and opens the session before anything is dialed.
            val callRef = UUID.randomUUID()
            val useTrial = trialEligible
            val started = runCatching {
                if (useTrial) BitcallBilling.startTrial(clean, callRef, com.numberone.numberone.core.util.DeviceId.get(ctx))
                else BitcallBilling.start(clean, callRef)
            }
            activeIsTrial = useTrial && started.isSuccess
            if (started.isFailure) {
                settleAndEnd(BitcallBilling.friendly(started.exceptionOrNull()))
                return@launch
            }
            activeCallRef = callRef
            com.numberone.numberone.calls.CallForegroundService.start(ctx, clean)
            // Shown before ringing: what this attempt costs if the callee does not answer.
            val feeNotice = started.getOrNull()?.let { info ->
                if (info.noAnswerFee > 0.0) trf("إن لم يُرد الطرف: رسم {0} USDT (المحاولة {1} اليوم)", formatAmount(info.noAnswerFee), info.attemptNo)
                else tr("المحاولة الأولى لهذا الرقم اليوم مجانية إن لم يُرد")
            }.orEmpty()

            val creds = sipCreds.fetch(selectedCaller).getOrElse { e ->
                settleAndEnd(tr("تعذّر إتمام المكالمة: ") + (e.message ?: ""))
                return@launch
            }
            sipEngine.startCall(clean, creds, scope) { st, err ->
                when (st) {
                    BitcallSipEngine.CallState.DIALING -> statusText = trf("جارٍ الاتصال بـ {0}…", ltr(clean)) + if (feeNotice.isNotEmpty()) " • $feeNotice" else ""
                    BitcallSipEngine.CallState.RINGING -> { didRing = true; statusText = trf("يرن الآن: {0}", ltr(clean)) }
                    BitcallSipEngine.CallState.CONNECTED -> scope.launch {
                        // 2) The server fixes the talk-time limit at the moment of answer.
                        val limit = runCatching { BitcallBilling.answer(callRef) }
                        val seconds = limit.getOrNull()
                        // The call may have ended while the answer request was in flight.
                        if (!calling || activeCallRef != callRef) return@launch
                        if (seconds == null) {
                            settleAndEnd(BitcallBilling.friendly(limit.exceptionOrNull()))
                        } else {
                            maxSecServer = seconds
                            elapsedSec = 0
                            connected = true
                            statusText = trf("مكالمة نشطة • {0}", ltr(clean))
                        }
                    }
                    BitcallSipEngine.CallState.ENDED -> settleAndEnd(tr("انتهت المكالمة"))
                    BitcallSipEngine.CallState.ERROR -> settleAndEnd(if (err == "no answer") tr("لم يرد الطرف الآخر") else tr("تعذّر إتمام المكالمة: ") + (err ?: ""))
                    else -> Unit
                }
            }
        }
    }

    // Display only: the server quote, refreshed as the dialed number changes.
    LaunchedEffect(dial) {
        rateQuote = null
        delay(350L)
        rateQuote = BitcallBilling.quote(dial)
    }

    Column(modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("خطوط الاتصال الدولي للأعمال"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(successColor()))
                Text(tr("الشبكة الدولية متصلة"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = successColor())
            }
        }
        val ownedNums = offer?.numbers.orEmpty()
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.10f),
            border = BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.PhoneInTalk, null, tint = androidx.compose.ui.graphics.Color(0xFFD4AF37), modifier = Modifier.size(18.dp))
                    Text(tr("هوية الاتصال الصادر (Business Caller ID)"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFE5C158), modifier = Modifier.weight(1f))
                    if (ownedNums.isEmpty()) {
                        TextButton(onClick = onOpenBuyNumber, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(tr("+ تخصيص رقم أعمال"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFE5C158))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    val isPublic = selectedCaller.isBlank()
                    Surface(
                        onClick = { onSelectCaller("") },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isPublic) androidx.compose.ui.graphics.Color(0xFFD4AF37) else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.5.dp, if (isPublic) androidx.compose.ui.graphics.Color(0xFFD4AF37) else MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = (if (isPublic) "✓ " else "") + tr("🌐 الخط الدولي الموحد"),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (isPublic) androidx.compose.ui.graphics.Color(0xFF0B0E14) else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = tr("اتصال فوري بدون رقم ثابت"),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isPublic) androidx.compose.ui.graphics.Color(0xFF0B0E14).copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (ownedNums.isEmpty()) {
                        Surface(
                            onClick = onOpenBuyNumber,
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.5.dp, androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.5f))
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(text = tr("💼 تخصيص رقم أعمال خاص"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFD4AF37))
                                Text(text = tr("يُظهر رقمك الخاص للمستلم"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        ownedNums.forEach { numItem ->
                            val activeNum = selectedCaller == numItem.phoneNumber
                            Surface(
                                onClick = { onSelectCaller(numItem.phoneNumber) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (activeNum) androidx.compose.ui.graphics.Color(0xFFD4AF37) else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.5.dp, if (activeNum) androidx.compose.ui.graphics.Color(0xFFD4AF37) else MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(text = (if (activeNum) "✓ " else "") + "💼 ${numItem.phoneNumber}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = if (activeNum) androidx.compose.ui.graphics.Color(0xFF0B0E14) else MaterialTheme.colorScheme.onSurface)
                                    Text(text = tr("خط أعمالك الخاص • يظهر للمستلم"), style = MaterialTheme.typography.labelSmall, color = if (activeNum) androidx.compose.ui.graphics.Color(0xFF0B0E14).copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Text(
                    text = if (selectedCaller.isBlank()) tr("المكالمة ستخرج الآن عبر الخط الدولي الموحد") else trf("المكالمة ستخرج الآن برقم أعمالك الخاص: {0}", selectedCaller),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = androidx.compose.ui.graphics.Color(0xFFD4AF37)
                )
            }
        }

        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
            val subTabs = listOf(tr("لوحة الأرقام"), tr("السجل"), tr("جهات الاتصال"))
            Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                subTabs.forEachIndexed { idx, label ->
                    val sel = subTab == idx
                    Surface(onClick = { subTab = idx }, shape = RoundedCornerShape(10.dp), color = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent, modifier = Modifier.weight(1f)) {
                        Text(label, modifier = Modifier.padding(vertical = 9.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = if (sel) androidx.compose.ui.graphics.Color(0xFFD4AF37) else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        when (subTab) {
            0 -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)) {
                        Text(trf("الرصيد: {0} USDT • الدقيقة: {1} USDT", formatAmount(walletBalance), rateQuote?.let { formatAmount(it) } ?: "—"), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFD4AF37))
                    }
if (trialReason == "share_required" && !calling && !trialEnded) TrialShareCard(
    deviceId = com.numberone.numberone.core.util.DeviceId.get(ctx),
    onUnlocked = { scope.launch { trialReason = BitcallBilling.trialReason(com.numberone.numberone.core.util.DeviceId.get(ctx)); trialEligible = trialReason == "ok" } }
)
if (trialEligible && !calling && !trialEnded) Text(tr("مكالمتك الأولى مجانية (10 ثوانٍ) لتجربة جودة الصوت"), style = MaterialTheme.typography.labelMedium, color = androidx.compose.ui.graphics.Color(0xFFE5C158), modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
if (trialEnded) Surface(shape = RoundedCornerShape(20.dp), color = androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.12f), border = BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFD4AF37)), modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("انتهت مكالمتك التجريبية المجانية (10 ثوانٍ) — اشحن رصيدك الآن وتابع حديثك بلا حدود"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Button(onClick = { trialEnded = false; onOpenWallet() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text(tr("شحن الرصيد"), fontWeight = FontWeight.Black) }
    }
}
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)) {
                            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(ltr(if (dial.isBlank()) "+" else dial), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1)
                                if (dial.isBlank()) Text(tr("أدخل الرقم مع رمز الدولة"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!calling && dial.isNotEmpty()) IconButton(onClick = { dial = dial.dropLast(1) }) { Icon(Icons.AutoMirrored.Filled.Backspace, null, tint = androidx.compose.ui.graphics.Color(0xFFD4AF37)) }
                        }
                    }
                    val timer = if (connected) " (${elapsedSec / 60}:${(elapsedSec % 60).toString().padStart(2, '0')})" else ""
                    statusText?.let { Text(it + timer, style = MaterialTheme.typography.bodySmall, color = if (connected) successColor() else androidx.compose.ui.graphics.Color(0xFFD4AF37), fontWeight = FontWeight.SemiBold) }
                    if (calling) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        FilledTonalIconButton(onClick = { muted = !muted; sipEngine.muted.set(muted) }) { Icon(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, null) }
                        FilledTonalIconButton(onClick = { speaker = !speaker; audio.isSpeakerphoneOn = speaker }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = if (speaker) androidx.compose.ui.graphics.Color(0xFFD4AF37) else LocalContentColor.current) }
                    }
                }
                val haptic = LocalHapticFeedback.current
                val keys = listOf(listOf("1" to "", "2" to "ABC", "3" to "DEF"), listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"), listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"), listOf("*" to "", "0" to "+", "#" to ""))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    keys.forEach { row ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            row.forEach { (digit, letters) ->
                                Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)).border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape).clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (calling) sipEngine.sendDtmf(digit)
                                    else { sipEngine.playKeyTone(digit); if (dial.length < 18) dial += if (digit == "0" && dial.isEmpty()) "+" else digit }
                                }, contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(digit, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                                        if (letters.isNotEmpty()) Text(letters, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.2.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                }
                Box(modifier = Modifier.padding(bottom = 8.dp).size(66.dp).shadow(12.dp, CircleShape).clip(CircleShape).background(if (calling) dangerColor() else androidx.compose.ui.graphics.Color(0xFFD4AF37)).clickable { if (calling) settleAndEnd(tr("تم إنهاء المكالمة")) else startCallTo(dial) }, contentAlignment = Alignment.Center) {
                    Icon(if (calling) Icons.Filled.CallEnd else Icons.Filled.Call, null, tint = if (calling) Color.White else androidx.compose.ui.graphics.Color(0xFF0B0E14), modifier = Modifier.size(28.dp))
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
                                IconButton(onClick = { startCallTo(num) }) { Icon(Icons.Filled.Call, null, tint = androidx.compose.ui.graphics.Color(0xFFD4AF37)) }
                            }
                        }
                    }
                    calls.forEach { c ->
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.AutoMirrored.Filled.CallMade, null, tint = successColor(), modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(c.description.ifBlank { tr("مكالمة صوتية دولية") }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${com.numberone.numberone.core.components.formatDateTime(c.createdAt)} • ${formatAmount(c.amount)} ${c.currency}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Text(person.name.take(2), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, color = androidx.compose.ui.graphics.Color(0xFFD4AF37)) }
                                Column(modifier = Modifier.weight(1f)) { Text(person.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(ltr(person.phone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                IconButton(onClick = { startCallTo(person.phone) }) { Icon(Icons.Filled.Call, null, tint = androidx.compose.ui.graphics.Color(0xFFD4AF37)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MessagesTab(
    offer: TelnyxOffer?,
    activity: TelnyxUserActivity?,
    initialRecipient: String?,
    onClearInitialRecipient: () -> Unit,
    onOpenLegacySmsInbox: () -> Unit,
    onRefreshAll: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ownedNumbers = offer?.numbers.orEmpty()
    val messages = activity?.messages.orEmpty()
    var composeOpen by remember { mutableStateOf(!initialRecipient.isNullOrBlank()) }
    var selectedFrom by remember(ownedNumbers) { mutableStateOf(ownedNumbers.firstOrNull()?.phoneNumber.orEmpty()) }
    var toPhone by remember(initialRecipient) { mutableStateOf(initialRecipient.orEmpty()) }
    var smsText by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { onRefreshAll() }

    if (composeOpen) {
            val normalizedRecipient = toPhone.trim().replace(" ", "").replace("-", "").let { if (it.isBlank() || it.startsWith("+")) it else "+$it" }
            val isValidRecipient = Regex("^\\+[1-9]\\d{6,14}$").matches(normalizedRecipient)
            fun formatCleanSmsError(err: Throwable): String {
                if (err is java.io.IOException) return "تعذر الاتصال بالخادم، حاول مرة أخرى"
                val raw = err.message.orEmpty()
                val isRefunded = raw.contains("\"refunded\":true") || raw.contains("\"refunded\": true")
                val suffix = if (isRefunded) " — تم استرجاع المبلغ لمحفظتك" else ""
                return when {
                    raw.contains("alphanumeric sender ID", ignoreCase = true) ->
                        "الوجهة غير مدعومة حالياً للإرسال$suffix"
                    raw.contains("insufficient", ignoreCase = true) ->
                        "رصيد المحفظة غير كافٍ لإرسال الرسالة"
                    raw.contains("429") ->
                        "تجاوزت الحد المسموح للرسائل في الدقيقة، انتظر قليلاً"
                    else -> "تعذر إرسال الرسالة$suffix"
                }
            }
            AlertDialog(
                onDismissRequest = { if (!sending) { composeOpen = false; onClearInitialRecipient() } },
                title = { Text(tr("إرسال رسالة SMS دولية"), fontWeight = FontWeight.Black) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (ownedNumbers.isEmpty()) {
                            Text(tr("لا تملك أي رقم نشط بعد. اشترِ رقماً أولاً لإرسال SMS."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        } else {
                            Text(tr("اختر الرقم المرسل:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                ownedNumbers.forEach { item ->
                                    val sel = selectedFrom == item.phoneNumber
                                    Surface(
                                        onClick = { selectedFrom = item.phoneNumber },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (sel) androidx.compose.ui.graphics.Color(0xFF04AF37) else MaterialTheme.colorScheme.surfaceVariant
                                    ) {
                                        Text(
                                            item.phoneNumber,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (sel) androidx.compose.ui.graphics.Color(0xFF060E14) else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = toPhone,
                            onValueChange = { toPhone = it },
                            label = { Text(tr("رقم المستلم (صيغة E.164 مثل +12025550143)")) },
                            textStyle = LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                            isError = toPhone.isNotBlank() && !isValidRecipient,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = smsText,
                            onValueChange = { smsText = it.take(1600) },
                            label = { Text(tr("نص الرسالة (حتى 1600 حرف)")) },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "${smsText.length} / 1600",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (smsText.length >= 1600) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        statusMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = {
                    if (ownedNumbers.isNotEmpty()) {
                        Button(
                            enabled = !sending && selectedFrom.isNotBlank() && isValidRecipient && smsText.isNotBlank(),
                            onClick = {
                                sending = true
                                statusMsg = null
                                scope.launch {
                                    TelnyxClient.sendSms(selectedFrom, normalizedRecipient, smsText)
                                        .onSuccess { sending = false; smsText = ""; composeOpen = false; onClearInitialRecipient(); onRefreshAll() }
                                        .onFailure { err -> sending = false; statusMsg = tr(formatCleanSmsError(err)) }
                                }
                            }
                        ) { Text(if (sending) tr("جاري الإرسال...") else tr("إرسال الآن")) }
                    }
                },
                dismissButton = { TextButton(onClick = { if (!sending) { composeOpen = false; onClearInitialRecipient() } }) { Text(tr("إلغاء")) } }
        )
    }

    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(tr("بريد الرسائل الدولية (Business SMS)"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenLegacySmsInbox) { Text(tr("سجل التفعيل الفوري"), style = MaterialTheme.typography.labelMedium, color = androidx.compose.ui.graphics.Color(0xFFE5C158)) }
                IconButton(onClick = onRefreshAll) { Icon(Icons.Filled.Refresh, contentDescription = tr("تحديث")) }
            }
            if (ownedNumbers.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    ownedNumbers.forEach { n ->
                        Surface(
                            onClick = {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("number", n.phoneNumber))
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.45f))
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text("👑 ${n.phoneNumber}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFE5C158))
                                Icon(Icons.Filled.ContentCopy, null, tint = androidx.compose.ui.graphics.Color(0xFFE5C158), modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
            if (messages.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(bottom = 64.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.AutoMirrored.Filled.Message, null, tint = androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.65f), modifier = Modifier.size(54.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(tr("صندوق الرسائل الدولية جاهز للاستقبال"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(tr("جميع المراسلات النصية الدولية الصادرة والواردة لخطوط أعمالك الخاصة ستُؤرشف هنا فورياً."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 72.dp)) {
                    messages.forEach { msg ->
                        val isIncoming = msg.direction.equals("in", true) || msg.direction.equals("inbound", true)
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, if (isIncoming) androidx.compose.ui.graphics.Color(0xFFD4AF37).copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isIncoming) "📩 ${tr("واردة من")} ${msg.counterparty}" else "📤 ${tr("صادرة إلى")} ${msg.counterparty}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = if (isIncoming) androidx.compose.ui.graphics.Color(0xFFE5C158) else androidx.compose.ui.graphics.Color(0xFFD4AF37), modifier = Modifier.weight(1f))
                                    IconButton(onClick = {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        cm.setPrimaryClip(android.content.ClipData.newPlainText("sms", msg.text))
                                    }, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ"), modifier = Modifier.size(16.dp)) }
                                }
                                Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                if (msg.createdAt.isNotBlank()) Text(com.numberone.numberone.core.components.formatDateTime(msg.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(onClick = { composeOpen = true }, containerColor = androidx.compose.ui.graphics.Color(0xFFD4AF37), contentColor = androidx.compose.ui.graphics.Color(0xFF0B0E14), shape = RoundedCornerShape(16.dp), modifier = Modifier.align(Alignment.BottomStart).padding(bottom = 8.dp)) {
            Icon(Icons.Filled.Create, contentDescription = tr("رسالة جديدة"))
        }
    }
}
