package com.numberone.numberone.data.remote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.*
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.core.util.DeviceId
import com.numberone.numberone.presentation.screens.home.TrialShareCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The unified line shown to the other party. Mirrors app_settings.welcome_outbound_line. */
private const val UNIFIED_LINE_NUMBER = "+13058880100"

/** Gold hairline used on royal rows and cards in this screen. */
private val CallsEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldDeep.copy(alpha = 0.45f), NumberOneColors.DarkBorder)
)

@Composable
fun CallsTab(
    offer: TelnyxOffer?,
    activity: TelnyxUserActivity?,
    selectedCaller: String,
    onSelectCaller: (String) -> Unit,
    onOpenBuyNumber: () -> Unit,
    onOpenMessageTo: (String) -> Unit,
    onOpenWallet: () -> Unit,
    initialDial: String?,
    onRefreshAll: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val sipEngine = remember { BitcallSipEngine() }
    val sipCreds = remember { SipCredentialsRepository() }
    val state = remember { CallUiState() }
    val currentRefresh by rememberUpdatedState(onRefreshAll)
    val engine = remember { CallEngine(ctx, state, sipEngine, sipCreds, audio) { currentRefresh() } }

    var subTab by remember { mutableIntStateOf(0) }
    var showKeypadInCall by remember { mutableStateOf(false) }
    var contacts by remember { mutableStateOf<List<PhoneContactItem>>(emptyList()) }
    var contactQuery by remember { mutableStateOf("") }
    var trialReason by remember { mutableStateOf("") }
    val trialEligible = trialReason == "ok"

    var hasMic by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasMic = it }
    var hasContacts by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
    }
    val contactsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasContacts = granted
        if (!granted) {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", ctx.packageName, null)
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
    val contactsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasContacts = granted
        if (!granted) {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", ctx.packageName, null)
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    val calls = activity?.recentCalls.orEmpty()
    val numbers = offer?.numbers.orEmpty().map { it.phoneNumber }

    fun dial(target: String) {
        engine.start(target, selectedCaller, trialEligible, hasMic) {
            micPerm.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(offer?.walletBalance) { offer?.let { state.walletBalance = it.walletBalance } }

    // Number opened from a tel: link: prefill the dialer once, then release it.
    LaunchedEffect(initialDial) {
        if (!initialDial.isNullOrBlank()) {
            state.dial = initialDial
            com.numberone.numberone.core.util.PendingDial.consume()
        }
    }

    LaunchedEffect(Unit) {
        engine.loadLogs()
        com.numberone.numberone.data.repository.WalletRepositoryImpl().getWallet()
            .onSuccess { state.walletBalance = it.balance }
            .onFailure { AppLog.warn(BILLING_TAG, "wallet balance unavailable", it) }
    }

    LaunchedEffect(state.phase) {
        if (state.isIdle) {
            trialReason = runCatching { BitcallBilling.trialReason(DeviceId.get(ctx)) }.getOrDefault("")
        }
    }

    LaunchedEffect(hasContacts) { if (hasContacts) contacts = loadDeviceContacts(ctx) }

    // Leaving the screen mid-call hangs up and settles the call.
    DisposableEffect(Unit) {
        onDispose { if (!state.isIdle) engine.settle(null) }
    }

    // Keeps the server session alive, counts talk time and enforces the server limit.
    LaunchedEffect(state.phase) {
        if (!state.isActive) return@LaunchedEffect
        val beat = launch {
            while (state.isActive) {
                delay(30_000L)
                val ref = state.activeCallRef ?: break
                runCatching { BitcallBilling.heartbeat(ref) }
            }
        }
        while (state.isActive) {
            delay(1_000L)
            state.elapsedSec += 1
            if (state.maxSecServer > 0 && state.elapsedSec >= state.maxSecServer) {
                val wasTrial = state.activeIsTrial
                if (wasTrial) state.trialEnded = true
                // Server limit reached: end the call here so it cannot run past the paid/trial time.
                engine.settle(tr("انتهى الوقت المسموح لهذه المكالمة"))
                break
            }
        }
        beat.cancel()
    }

    // Display only: the server quote, refreshed as the dialed number changes.
    LaunchedEffect(state.dial) {
        state.rateQuote = null
        delay(350L)
        state.rateQuote = BitcallBilling.quote(state.dial)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live status: a glowing dot and a short line that tells the customer the line is live.
        LiveReadinessBar(isCallActive = !state.isIdle)

        CallsHeader(balance = state.walletBalance, rateQuote = state.rateQuote, onOpenWallet = onOpenWallet)

        CallerIdentityPicker(
            numbers = numbers,
            selectedCaller = selectedCaller,
            enabled = state.isIdle,
            onSelect = onSelectCaller,
            onOpenBuyNumber = onOpenBuyNumber
        )

        if (state.isIdle && trialReason == "share_required" && !state.trialEnded) {
            TrialShareCard(
                deviceId = DeviceId.get(ctx),
                onUnlocked = {
                    scope.launch {
                        trialReason = runCatching { BitcallBilling.trialReason(DeviceId.get(ctx)) }.getOrDefault("")
                    }
                }
            )
        }

        if (state.isIdle && state.trialEnded) {
            TrialEndedCard(onRecharge = { state.trialEnded = false; onOpenWallet() })
        }

        if (state.isIdle) {
            state.endedSummary?.let { summary ->
                EndedCard(text = summary, onDismiss = { state.endedSummary = null })
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (!state.isIdle) {
                ActiveCallPanel(
                    state = state,
                    showKeypad = showKeypadInCall,
                    onToggleKeypad = { showKeypadInCall = !showKeypadInCall },
                    onToggleMute = engine::toggleMute,
                    onToggleSpeaker = engine::toggleSpeaker,
                    onKey = engine::keyPress
                )
            } else {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SegmentTabs(
                        selected = subTab,
                        labels = listOf(tr("لوحة الأرقام"), tr("السجل"), tr("جهات الاتصال")),
                        onSelect = { subTab = it }
                    )
                    when (subTab) {
                        0 -> DialerPanel(
                            dial = state.dial,
                            trialEligible = trialEligible,
                            onDigit = { digit ->
                                state.dial = if (digit == "0" && state.dial.isEmpty()) "+"
                                else if (state.dial.length < 18) state.dial + digit
                                else state.dial
                                sipEngine.playKeyTone(digit)
                            },
                            onBackspace = { state.dial = state.dial.dropLast(1) }
                        )

                        1 -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // The same call can be stored locally and on the server: each call is shown once.
                            val localRows = state.localLogs.distinctBy { it.split("|").take(2) }
                            val serverRows = calls.distinctBy { Triple(it.createdAt, it.description, it.amount) }
                            if (localRows.isEmpty() && serverRows.isEmpty()) {
                                item {
                                    NOCard {
                                        Text(
                                            tr("لا توجد مكالمات مسجلة بعد."),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            items(localRows) { raw ->
                                val parts = raw.split("|")
                                val time = parts.getOrNull(0).orEmpty()
                                val num = parts.getOrNull(1).orEmpty()
                                val sec = parts.getOrNull(2)?.toIntOrNull() ?: 0
                                val cost = parts.getOrNull(3).orEmpty()
                                val status = if (sec > 0) tr("مكالمة صادرة") else tr("مكالمة صادرة لم تُجب")
                                val durationText = if (sec > 0) formatTimer(sec) else ""
                                val costText = if (cost.isNotBlank()) "$cost USDT" else ""
                                CallRow(
                                    title = ltr(num),
                                    subtitle = listOf(status, durationText, time, costText).filter { it.isNotBlank() }.joinToString(" • "),
                                    answered = sec > 0,
                                    onCall = { dial(num) },
                                    onMessage = { onOpenMessageTo(num) }
                                )
                            }
                            items(serverRows) { c ->
                                CallRow(
                                    title = c.description.trim().let { d ->
                                when {
                                    d.startsWith("Rejected inbound call from ", true) -> "${tr("مكالمة واردة مرفوضة من")} ${d.substringAfter("from ").substringBefore(" to ").trim()}"
                                    d.startsWith("Missed inbound call from ", true) -> "${tr("مكالمة واردة فائتة من")} ${d.substringAfter("from ").substringBefore(" to ").trim()}"
                                    d.startsWith("Inbound call from ", true) -> "${tr("مكالمة واردة من")} ${d.substringAfter("from ").substringBefore(" to ").trim()}"
                                    else -> d
                                }
                            }.ifBlank { tr("مكالمة صوتية دولية") },
                                    subtitle = "${if (c.description.contains("inbound", true)) tr("مكالمة واردة") else tr("مكالمة صادرة")} • ${formatDateTime(c.createdAt)} • ${formatAmount(c.amount)} ${c.currency}",
                                    answered = true,
                                    onCall = null,
                                    onMessage = null
                                )
                            }
                        }

                        else -> Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!hasContacts) {
                                Text(
                                    tr("جهات الاتصال غير مفعّلة من إعدادات الجهاز."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { contactsPerm.launch(Manifest.permission.READ_CONTACTS) },
                                    colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.Gold, contentColor = NumberOneColors.DarkSurface),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text(tr("تفعيل جهات الاتصال الآن"), fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { contactsPerm.launch(Manifest.permission.READ_CONTACTS) },
                                    colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.Gold, contentColor = NumberOneColors.DarkSurface),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text(tr("تفعيل جهات الاتصال الآن"), fontWeight = FontWeight.Bold)
                                }
                            } else {
                                OutlinedTextField(
                                    value = contactQuery,
                                    onValueChange = { contactQuery = it },
                                    placeholder = { Text(tr("بحث في جهات الاتصال…")) },
                                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val filtered = remember(contacts, contactQuery) {
                                    if (contactQuery.isBlank()) contacts
                                    else contacts.filter { it.name.contains(contactQuery, true) || it.phone.contains(contactQuery) }
                                }
                                LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(filtered) { person ->
                                        ContactRow(
                                            name = person.name,
                                            phone = person.phone,
                                            onCall = { dial(person.phone) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!state.isIdle) {
            EndCallButton(onClick = { engine.hangup() })
        } else if (subTab == 0) {
            CallPrimaryButton(
                label = if (state.dial.length >= 8) trf("اتصال بـ {0}", ltr(state.dial)) else tr("اتصال"),
                enabled = state.dial.length >= 8,
                onClick = { dial(state.dial) }
            )
        }
    }
}

// ---------------------------------------------------------------- live readiness

/**
 * Live status line at the top of the calls screen. Idle: a softly pulsing green dot with a glow and
 * "جاهز لاستقبال المكالمات". During a call: an amber dot with "المكالمة جارية".
 */
@Composable
private fun LiveReadinessBar(isCallActive: Boolean) {
    val transition = rememberInfiniteTransition(label = "liveReadiness")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1100), RepeatMode.Reverse),
        label = "liveReadinessPulse"
    )
    val tone = if (isCallActive) warningColor() else successColor()
    val label = if (isCallActive) tr("المكالمة جارية") else tr("جاهز لاستقبال المكالمات")
    val shape = RoundedCornerShape(50)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, CallsEdgeBrush, shape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Glow halo behind the dot; its strength follows the pulse.
        Box(
            modifier = Modifier
                .size(26.dp)
                .background(
                    Brush.radialGradient(
                        listOf(tone.copy(alpha = 0.55f * pulse), Color.Transparent)
                    ),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(tone.copy(alpha = pulse))
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = tone
        )
    }
}

// ---------------------------------------------------------------- header and pickers

@Composable
private fun CallsHeader(balance: Double, rateQuote: Double?, onOpenWallet: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                tr("الاتصال الدولي"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f)
            )
            StatusPill(text = tr("الشبكة متصلة"), color = successColor())
        }
        Surface(
            onClick = onOpenWallet,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("رصيدك"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${formatAmount(balance)} USDT",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                        color = BrandGold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(tr("الدقيقة"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        rateQuote?.let { "${formatAmount(it)} USDT" } ?: "—",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun CallerIdentityPicker(
    numbers: List<String>,
    selectedCaller: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onOpenBuyNumber: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val businessSelected = selectedCaller.isNotBlank()

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            tr("هوية الاتصال الصادر"),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = BrandGoldSoft
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            CallerCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.Language,
                title = "",
                subtitle = UNIFIED_LINE_NUMBER,
                selected = !businessSelected,
                enabled = enabled,
                onClick = { onSelect("") }
            )
            Box(modifier = Modifier.weight(1f)) {
                CallerCard(
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Filled.Business,
                    title = when {
                        businessSelected -> ltr(selectedCaller)
                        numbers.isEmpty() -> tr("رقم أعمالك")
                        else -> tr("رقم الأعمال")
                    },
                    subtitle = if (numbers.isEmpty()) tr("اضغط للتخصيص") else tr("يظهر للمستلم"),
                    selected = businessSelected,
                    enabled = enabled,
                    onClick = {
                        when {
                            numbers.isEmpty() -> onOpenBuyNumber()
                            numbers.size == 1 -> onSelect(numbers.first())
                            else -> menuOpen = true
                        }
                    }
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    numbers.forEach { num ->
                        DropdownMenuItem(
                            text = { Text(ltr(num), fontWeight = FontWeight.Bold) },
                            onClick = { onSelect(num); menuOpen = false }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallerCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) BrandGold else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) BrandGold else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (selected) BrandInk.copy(alpha = 0.12f) else BrandGold.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = if (selected) BrandInk else BrandGold, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                // Single line for numbers: never wraps, so +15642228694 stays on one row.
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.5.sp),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    color = if (selected) BrandInk else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    ltr(subtitle),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    color = if (selected) BrandInk.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) Icon(Icons.Filled.CheckCircle, null, tint = BrandInk, modifier = Modifier.size(18.dp))
        }
    }
}

// ---------------------------------------------------------------- idle: dialer and lists

@Composable
private fun DialerPanel(dial: String, trialEligible: Boolean, onDigit: (String) -> Unit, onBackspace: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (trialEligible) {
            Surface(shape = RoundedCornerShape(50), color = BrandGoldSoft.copy(alpha = 0.14f)) {
                Text(
                    tr("مكالمتك الأولى مجانية لتجربة جودة الصوت"),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = BrandGoldSoft
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
        ) {
            Text(
                ltr(dial.ifBlank { "+" }),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center
            )
            if (dial.isNotEmpty()) {
                IconButton(onClick = onBackspace) {
                    Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = tr("حذف"), tint = BrandGold)
                }
            }
        }
        if (dial.isBlank()) {
            Text(
                tr("أدخل الرقم مع رمز الدولة"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else if (dial.length < 8) {
            Text(
                tr("الرقم قصير، تأكد من رمز الدولة قبل الاتصال"),
                style = MaterialTheme.typography.labelSmall,
                color = warningColor()
            )
        }
        DialPad(onKey = onDigit, keySize = 62.dp)
    }
}

@Composable
private fun SegmentTabs(selected: Int, labels: List<String>, onSelect: (Int) -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            labels.forEachIndexed { idx, label ->
                val sel = selected == idx
                Surface(
                    onClick = { onSelect(idx) },
                    shape = RoundedCornerShape(11.dp),
                    color = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        label,
                        modifier = Modifier.padding(vertical = 10.dp),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) BrandGold else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CallRow(
    title: String,
    subtitle: String,
    answered: Boolean,
    onCall: (() -> Unit)?,
    onMessage: (() -> Unit)?
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, CallsEdgeBrush, shape)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            Icons.AutoMirrored.Filled.CallMade,
            null,
            tint = if (answered) successColor() else dangerColor(),
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onMessage != null) {
            IconButton(onClick = onMessage) {
                Icon(Icons.AutoMirrored.Filled.Message, contentDescription = tr("رسالة"), tint = BrandGold)
            }
        }
        if (onCall != null) {
            FilledTonalIconButton(onClick = onCall) {
                Icon(Icons.Filled.Call, contentDescription = tr("اتصال"), tint = BrandGold)
            }
        }
    }
}

@Composable
private fun ContactRow(name: String, phone: String, onCall: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(CircleShape).background(BrandGold.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(name.take(2), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, color = BrandGold)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ltr(phone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledTonalIconButton(onClick = onCall) {
            Icon(Icons.Filled.Call, contentDescription = tr("اتصال"), tint = BrandGold)
        }
    }
}

// ---------------------------------------------------------------- active call

@Composable
private fun ActiveCallPanel(
    state: CallUiState,
    showKeypad: Boolean,
    onToggleKeypad: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onKey: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier.size(104.dp).clip(CircleShape).background(BrandGold.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Person, null, tint = BrandGold, modifier = Modifier.size(52.dp))
        }
        Text(
            ltr(state.activeDest.ifBlank { state.dial }),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.sp
        )
        Text(
            state.statusText.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (state.isActive) successColor() else BrandGold,
            textAlign = TextAlign.Center
        )
        if (state.isActive) {
            Text(
                formatTimer(state.elapsedSec),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black,
                color = successColor()
            )
            if (state.maxSecServer > 0) {
                Text(
                    trf("الوقت المتبقي {0}", formatTimer((state.maxSecServer - state.elapsedSec).coerceAtLeast(0))),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
            CallControl(
                icon = if (state.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                label = if (state.muted) tr("مكتوم") else tr("كتم"),
                active = state.muted,
                onClick = onToggleMute
            )
            CallControl(
                icon = Icons.AutoMirrored.Filled.VolumeUp,
                label = tr("مكبّر الصوت"),
                active = state.speaker,
                onClick = onToggleSpeaker
            )
            CallControl(
                icon = Icons.Filled.Dialpad,
                label = tr("لوحة الأرقام"),
                active = showKeypad,
                onClick = onToggleKeypad
            )
        }

        if (showKeypad) DialPad(onKey = onKey, keySize = 56.dp)
    }
}

@Composable
private fun CallControl(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(60.dp),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (active) BrandGold else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (active) BrandInk else MaterialTheme.colorScheme.onSurface
            )
        ) {
            Icon(icon, contentDescription = label)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Always visible at the bottom while a call is in progress. */
@Composable
private fun EndCallButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(60.dp),
        shape = RoundedCornerShape(30.dp),
        colors = ButtonDefaults.buttonColors(containerColor = dangerColor(), contentColor = Color.White)
    ) {
        Icon(Icons.Filled.CallEnd, null)
        Spacer(Modifier.width(10.dp))
        Text(tr("إنهاء المكالمة"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun CallPrimaryButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(60.dp),
        shape = RoundedCornerShape(30.dp),
        colors = ButtonDefaults.buttonColors(containerColor = successColor(), contentColor = Color.White)
    ) {
        Icon(Icons.Filled.Call, null)
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------- small pieces

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.14f)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
            Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color)
        }
    }
}

@Composable
private fun EndedCard(text: String, onDismiss: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = successColor().copy(alpha = 0.14f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.CheckCircle, null, tint = successColor())
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = tr("إغلاق"))
            }
        }
    }
}

@Composable
private fun TrialEndedCard(onRecharge: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, BrandGold, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            tr("انتهت مكالمتك التجريبية المجانية — اشحن رصيدك الآن وتابع حديثك بلا حدود"),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = NumberOneColors.GoldLight
        )
        RoyalButton(text = tr("شحن الرصيد"), onClick = onRecharge)
    }
}


