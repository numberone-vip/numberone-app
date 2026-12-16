package com.numberone.numberone.presentation.screens.home

import com.numberone.numberone.core.util.ErrorSanitizer
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import io.ktor.http.contentType
import io.ktor.http.ContentType
import io.ktor.client.request.setBody
import io.github.jan.supabase.functions.functions
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog

import androidx.compose.foundation.layout.fillMaxHeight

import androidx.compose.foundation.layout.width

import androidx.compose.material3.HorizontalDivider

import androidx.compose.foundation.layout.IntrinsicSize

import androidx.compose.ui.text.style.TextAlign

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.isImeVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.*
import com.numberone.numberone.core.util.PendingDial
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.core.system.SetupPermissions
import com.numberone.numberone.core.system.SetupPromptStore
import com.numberone.numberone.core.system.SystemOptimizationHelper
import com.numberone.numberone.core.ui.LiveStatusDot
import com.numberone.numberone.core.ui.layeredGlass
import com.numberone.numberone.core.ui.pressScale
import com.numberone.numberone.data.remote.*
import com.numberone.numberone.notifications.PushTokenRegistrar
import com.numberone.numberone.presentation.navigation.AppRoutes
import com.numberone.numberone.presentation.navigation.BusinessRoutes
import com.numberone.numberone.presentation.screens.virtualnumbers.VirtualNumbersLaunch
import com.numberone.numberone.presentation.viewmodel.AppViewModel
import com.numberone.numberone.presentation.viewmodel.EngagementViewModel
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.numberone.numberone.R
import java.io.File
import java.io.FileOutputStream

private const val TAB_HOME = 0
private const val TAB_CALLS = 1
private const val TAB_MESSAGES = 2
private const val TAB_ACCOUNT = 3
private const val TAB_COUNT = 4
private val TAB_BAR_HEIGHT = 72.dp
private val PILL_WIDTH = 56.dp
private val PILL_HEIGHT = 30.dp
private val PILL_TOP = 8.dp
private data class MainTab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)
private fun mainTabs() = listOf(
    MainTab(tr("الرئيسية"), Icons.Outlined.Home, Icons.Filled.Home),
    MainTab(tr("المكالمات"), Icons.Outlined.Dialpad, Icons.Filled.Dialpad),
    MainTab(tr("الرسائل"), Icons.AutoMirrored.Outlined.Message, Icons.AutoMirrored.Filled.Message),
    MainTab(tr("حسابي"), Icons.Outlined.Person, Icons.Filled.Person)
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: AppViewModel, engagementVm: EngagementViewModel? = null, userEmail: String?, isAdmin: Boolean, onNavigate: (String) -> Unit, onLogout: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var savedTab by rememberSaveable { mutableIntStateOf(TAB_HOME) }
    val pagerState = rememberPagerState(initialPage = savedTab, pageCount = { TAB_COUNT })
    var telnyxOffer by remember { mutableStateOf<TelnyxOffer?>(null) }
    var telnyxActivity by remember { mutableStateOf<TelnyxUserActivity?>(null) }
    var selectedCaller by rememberSaveable { mutableStateOf("") }
    var initialCallerSelected by rememberSaveable { mutableStateOf(false) }
    var addNumberOpen by remember { mutableStateOf(false) }
    var welcomeGift by remember { mutableStateOf<com.numberone.numberone.data.remote.WelcomeGift?>(null) }
    val rootCtx = LocalContext.current
    var trialReason by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val device = com.numberone.numberone.core.util.DeviceId.get(rootCtx)
        trialReason = runCatching { com.numberone.numberone.data.remote.BitcallBilling.trialReason(device) }.getOrDefault("")
    }
    var composeRecipient by remember { mutableStateOf<String?>(null) }

    fun refreshTelnyx() {
        scope.launch {
            // Offer and activity arrive in one parallel round-trip instead of two in a row.
            val (offer, activity) = TelnyxClient.getLiveSnapshot()
            if (offer != null) {
                telnyxOffer = offer
                if (selectedCaller.isNotBlank() && offer.numbers.none { n -> n.phoneNumber == selectedCaller }) {
                    selectedCaller = ""
                } else if (!initialCallerSelected && selectedCaller.isBlank() && offer.numbers.isNotEmpty()) {
                    selectedCaller = offer.numbers.first().phoneNumber
                    initialCallerSelected = true
                }
            }
            if (activity != null) telnyxActivity = activity
        }
    }
    LaunchedEffect(Unit) { PushTokenRegistrar.registerCurrent(context); vm.loadDashboard(); engagementVm?.refreshUnreadCount(); refreshTelnyx() }
    LaunchedEffect(Unit) { welcomeGift = runCatching { com.numberone.numberone.data.remote.WelcomeGiftRepository.getOrClaim() }.getOrNull() }
    LaunchedEffect(pagerState) { snapshotFlow { pagerState.settledPage }.collect { savedTab = it } }
    LaunchedEffect(pagerState) { snapshotFlow { pagerState.settledPage }.drop(1).collect { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
    fun goTo(page: Int) { scope.launch { pagerState.animateScrollToPage(page) } }
    BackHandler(enabled = pagerState.currentPage != TAB_HOME) { goTo(TAB_HOME) }
    val pendingDial by PendingDial.number.collectAsState()
    LaunchedEffect(pendingDial) { if (pendingDial != null) goTo(TAB_CALLS) }

    // Single unified setup prompt. "لاحقاً" is stored on disk, so it never reappears on its own.
    val setupItems = rememberSetupItems()
    val setupAllGood = setupItems.value.values.all { it }
    var setupPromptOpen by remember { mutableStateOf(false) }
    LaunchedEffect(setupAllGood) {
        if (setupAllGood) setupPromptOpen = false
        else if (!SetupPromptStore.laterPressed(rootCtx)) setupPromptOpen = true
    }
    if (setupPromptOpen) SetupPromptDialog(items = setupItems, onLater = {
        SetupPromptStore.markLater(rootCtx)
        setupPromptOpen = false
    })

    if (addNumberOpen) TelnyxAddNumberDialog(onDismiss = { addNumberOpen = false }, onPurchased = { num -> selectedCaller = num; addNumberOpen = false; vm.loadDashboard(); refreshTelnyx() })

    // The bottom bar slides away while the keyboard is open, so input fields are never covered.
    val imeVisible = WindowInsets.isImeVisible
    Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
        AnimatedVisibility(
            visible = !imeVisible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it }
        ) {
            MainBottomBar(pagerState = pagerState, onSelect = { goTo(it) })
        }
    }) { padding ->
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize().padding(padding), beyondViewportPageCount = 1) { page ->
            when (page) {
                TAB_HOME -> DashboardTab(vm, userEmail, telnyxOffer, selectedCaller, engagementVm?.unreadCount ?: 0, welcomeGift = welcomeGift, trialReason = trialReason, onTrialUnlocked = { trialReason = "ok" }, { onNavigate(AppRoutes.VIRTUAL_NUMBERS) }, { selectedCaller = it; goTo(TAB_CALLS) }, onNavigate, onOpenHistory = { goTo(TAB_ACCOUNT) }) { vm.loadDashboard(); refreshTelnyx() }
                TAB_CALLS -> CallsTab(telnyxOffer, telnyxActivity, selectedCaller, { selectedCaller = it }, { onNavigate(AppRoutes.VIRTUAL_NUMBERS) }, { to -> composeRecipient = to; goTo(TAB_MESSAGES) }, { onNavigate(AppRoutes.WALLET) }, pendingDial) { vm.loadDashboard(); refreshTelnyx() }
                TAB_MESSAGES -> MessagesTab(telnyxOffer, telnyxActivity, composeRecipient, { composeRecipient = null }, { onNavigate(AppRoutes.SMS_INBOX) }) { vm.loadDashboard(); refreshTelnyx() }
                else -> AccountTab(vm, engagementVm, userEmail, isAdmin, telnyxOffer, telnyxActivity, selectedCaller, { selectedCaller = it }, { onNavigate(AppRoutes.VIRTUAL_NUMBERS) }, onNavigate, onLogout)
            }
        }
    }
}

@Composable
private fun MainBottomBar(pagerState: PagerState, onSelect: (Int) -> Unit) {
    val tabs = mainTabs()
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Box(modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(TAB_BAR_HEIGHT)) {
                    val slot = maxWidth / tabs.size
                    Box(modifier = Modifier.offset { val slotPx = slot.toPx(); val pos = pagerState.currentPage + pagerState.currentPageOffsetFraction; IntOffset(x = (pos * slotPx + (slotPx - PILL_WIDTH.toPx()) / 2f).roundToInt(), y = PILL_TOP.roundToPx()) }.size(width = PILL_WIDTH, height = PILL_HEIGHT).clip(CircleShape).background(Brush.linearGradient(listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep))))
                    Row(modifier = Modifier.fillMaxSize()) {
                        tabs.forEachIndexed { index, item ->
                            Column(modifier = Modifier.weight(1f).fillMaxHeight().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = { onSelect(index) }).semantics { this.selected = pagerState.currentPage == index }.padding(top = PILL_TOP), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(modifier = Modifier.size(width = PILL_WIDTH, height = PILL_HEIGHT), contentAlignment = Alignment.Center) { Icon(if (pagerState.currentPage == index) item.selectedIcon else item.icon, null, tint = if (pagerState.currentPage == index) NumberOneColors.Obsidian else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp)) }
                                Spacer(Modifier.height(4.dp))
                                Text(item.label, style = MaterialTheme.typography.labelSmall, fontWeight = if (pagerState.currentPage == index) FontWeight.Bold else FontWeight.Medium, color = if (pagerState.currentPage == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardTab(vm: AppViewModel, userEmail: String?, offer: TelnyxOffer?, selectedCaller: String, unreadNotifications: Int, welcomeGift: com.numberone.numberone.data.remote.WelcomeGift?, trialReason: String?, onTrialUnlocked: () -> Unit, onOpenAddNumber: () -> Unit, onSelectCaller: (String) -> Unit, onNavigate: (String) -> Unit, onOpenHistory: () -> Unit, onRefresh: () -> Unit) {
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    val uid = remember { SupabaseClientProvider.client.auth.currentUserOrNull()?.id.orEmpty() }
    val name = userEmail?.substringBefore("@")?.takeIf { it.isNotBlank() } ?: tr("عميلنا")

    // The spinner is driven by local state that is always reset in finally, so it can never stay stuck.
    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    fun runRefresh() {
        if (refreshing) return
        refreshing = true
        refreshScope.launch {
            try {
                onRefresh()
                // Wait for the dashboard to finish loading, but never longer than 15 seconds.
                withTimeoutOrNull(15_000L) {
                    delay(150L)
                    snapshotFlow { vm.loading }.first { !it }
                }
            } finally {
                refreshing = false
            }
        }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { runRefresh() }, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("NUMBER ONE", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                    if (offer != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LiveStatusDot()
                        Text(tr("الشبكة متصلة"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = NumberOneColors.LiveGreen)
                    }
                }
                BadgedBox(badge = { if (unreadNotifications > 0) Badge { Text(unreadNotifications.toString()) } }) { IconButton(onClick = { onNavigate(AppRoutes.NOTIFICATIONS) }) { Icon(Icons.Filled.Notifications, null, tint = MaterialTheme.colorScheme.primary) } }
            }
            val gift = welcomeGift
            if (gift != null) WelcomeGiftCard(gift)
            else Text(trf("مرحباً، {0}", name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)

            // Hero: one metal bank card with balance, account id and quick top-up.
            HeroBankCard(
                balance = ltr("${formatAmount(vm.wallet.balance)} ${vm.wallet.currency}"),
                idLabel = if (uid.isNotBlank()) ltr("ID: ${uid.take(8)}") else null,
                lowBalance = vm.wallet.balance < 1.0,
                onCopyId = { clip.setText(AnnotatedString(uid)); android.widget.Toast.makeText(ctx, tr("تم نسخ معرّف حسابك"), android.widget.Toast.LENGTH_SHORT).show() },
                onTopUp = { onNavigate(AppRoutes.WALLET) }
            )

            if (trialReason == "share_required") {
                TrialShareCard(
                    deviceId = com.numberone.numberone.core.util.DeviceId.get(LocalContext.current),
                    onUnlocked = onTrialUnlocked
                )
            }

            // Dynamic promo banner + live 24h countdown timer via server RPC get_my_welcome_promo()
            var promoText by remember { mutableStateOf("") }
            var remainingSec by remember { mutableStateOf(0L) }
            LaunchedEffect(Unit) {
                runCatching {
                    val client = com.numberone.numberone.data.remote.SupabaseClientProvider.client
                    val rawEl = client.postgrest.rpc("get_my_welcome_promo").decodeAs<kotlinx.serialization.json.JsonElement>()
                    val res = when (rawEl) {
                        is kotlinx.serialization.json.JsonObject -> rawEl
                        is kotlinx.serialization.json.JsonArray -> rawEl.firstOrNull() as? kotlinx.serialization.json.JsonObject
                        else -> null
                    }
                    val eligible = res?.get("eligible")?.toString()?.trim('"')?.toBooleanStrictOrNull() ?: false
                    val sec = res?.get("remaining_seconds")?.toString()?.trim('"')?.toLongOrNull() ?: 0L
                    val txt = res?.get("promo_text")?.toString()?.trim('"') ?: ""
                    if (eligible && sec > 0L && txt.isNotBlank() && txt != "null") {
                        promoText = txt
                        remainingSec = sec
                        while (remainingSec > 0L) {
                            kotlinx.coroutines.delay(1000L)
                            remainingSec -= 1L
                        }
                    }
                }
            }
            if (promoText.isNotBlank() && remainingSec > 0L) {
                Surface(
                    onClick = { onNavigate(AppRoutes.WALLET) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFD4AF37).copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD4AF37).copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Filled.CardGiftcard,
                                contentDescription = null,
                                tint = Color(0xFFD4AF37),
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = tr(promoText),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        val h = remainingSec / 3600L
                        val m = (remainingSec % 3600L) / 60L
                        val sRem = remainingSec % 60L
                        val timerStr = String.format(java.util.Locale.US, "%02d:%02d:%02d", h, m, sRem)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFD4AF37).copy(alpha = 0.22f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = tr("⏳ ينتهي العرض خلال:"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFD4AF37),
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = timerStr,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
            }

            // Quick circles: no boxes.
            QuickActionRow(
                onPrivateNumber = { VirtualNumbersLaunch.openMonthly(); onOpenAddNumber() },
                onInstant = { VirtualNumbersLaunch.openTemporary(); onNavigate(AppRoutes.VIRTUAL_NUMBERS) },
                onTopUp = { onNavigate(AppRoutes.WALLET) },
                onHistory = onOpenHistory
            )

            BusinessServicesSection(onNavigate)

            val myNums = offer?.numbers.orEmpty()
        var managingNumber by remember { mutableStateOf<Pair<String, String>?>(null) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(tr("أرقامي النشطة"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                TextButton(onClick = { VirtualNumbersLaunch.openMonthly(); onOpenAddNumber() }) { Text(tr("إضافة رقم"), fontWeight = FontWeight.Bold) }
            }
        if (myNums.isEmpty()) NOCard { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(tr("احصل على رقم دولي من أكثر من 180 دولة، واستمتع بإمكانية تفعيل أكثر من 1350 تطبيقًا حول العالم، بما فيها تيليجرام وفيسبوك، بسهولة عبر خدمات NUMBER ONE."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Button(onClick = { onNavigate(AppRoutes.VIRTUAL_NUMBERS) }, shape = RoundedCornerShape(12.dp)) { Text(tr("شراء رقم دولي الآن"), fontWeight = FontWeight.Bold) } } }
            else GroupedSurface {
                val hasLowBal = (offer?.walletBalance ?: 0.0) < 1.50
                            if (hasLowBal) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFFFFD54F).copy(alpha = 0.14f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD54F).copy(alpha = 0.4f))
                                ) {
                                    Text(
                                        text = tr("تنبيه: رصيد محفظتك منخفض عن قيمة التجديد الشهري. اشحن محفظتك أو مدّد اشتراك رقمك لضمان استمراره."),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFFFD54F)
                                    )
                                }
                            }
                            myNums.forEachIndexed { index, n ->
                    val isCaller = (selectedCaller.ifBlank { myNums.first().phoneNumber }) == n.phoneNumber
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button, onClick = { onSelectCaller(n.phoneNumber) })
                            .padding(horizontal = 4.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Text("US", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary) }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(ltr(n.phoneNumber), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                                com.numberone.numberone.core.components.CopyIconButton(value = n.phoneNumber, contentDescription = "Copy number")
                            }
                            n.expiresAt?.let { Text(tr("يتجدد في ") + ltr(it.take(10)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFFFD54F).copy(alpha = 0.16f))
                                    .clickable(role = Role.Button) { managingNumber = (n.id to n.phoneNumber) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Settings,
                                    contentDescription = tr("إعدادات الرقم"),
                                    tint = Color(0xFFFFD54F),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary.copy(alpha = if (isCaller) 0.18f else 0.08f)) { Text(if (isCaller) "Caller ID ›" else tr("اتصال ›"), modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                    }
                    if (index < myNums.lastIndex) HorizontalDivider(
                        modifier = Modifier.padding(start = 52.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                }
        managingNumber?.let { p -> NumberFeaturesDialog(p.second, p.first) { managingNumber = null } }

            }
        }
    }
}

/** Metal bank card: layered glass, gold sheen, balance, account id (tap to copy) and a quick top-up pill. */
@Composable
private fun HeroBankCard(balance: String, idLabel: String?, lowBalance: Boolean, onCopyId: () -> Unit, onTopUp: () -> Unit) {
    val metal = Brush.linearGradient(listOf(Color(0xFF2C2513), Color(0xFF0B0F17), Color(0xFF1E1A0E), Color(0xFF3A2F15)))
    val sheen = Brush.linearGradient(listOf(Color.Transparent, NumberOneColors.GoldHighlight.copy(alpha = 0.16f), Color.Transparent))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .layeredGlass(radius = 26.dp, elevation = 18.dp, fill = metal)
            .background(sheen)
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("الرصيد المتاح"), style = MaterialTheme.typography.labelMedium, color = NumberOneColors.GoldMid, modifier = Modifier.weight(1f))
            if (idLabel != null) Text(
                idLabel,
                style = MaterialTheme.typography.labelSmall,
                color = NumberOneColors.Ivory.copy(alpha = 0.6f),
                modifier = Modifier.clickable(role = Role.Button, onClick = onCopyId)
            )
        }
        Text(
            balance,
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Black,
            color = NumberOneColors.GoldHighlight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            if (lowBalance) Text(
                tr("الرصيد منخفض"),
                style = MaterialTheme.typography.labelSmall,
                color = NumberOneColors.WarningOnDark,
                modifier = Modifier.weight(1f)
            ) else Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(NumberOneColors.GoldGradient)
                    .clickable(role = Role.Button, onClick = onTopUp)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(tr("شحن سريع"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, color = NumberOneColors.InkOnGold)
            }
        }
    }
}

/** Four circular quick actions in a row. Circles only, no boxes. */
@Composable
private fun QuickActionRow(onPrivateNumber: () -> Unit, onInstant: () -> Unit, onTopUp: () -> Unit, onHistory: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        QuickAction(Icons.Filled.Add, tr("أرقام دولية دائمة"), onPrivateNumber)
        QuickAction(Icons.Filled.Bolt, tr("أرقام دولية مؤقتة"), onInstant)
        QuickAction(Icons.Filled.AccountBalanceWallet, tr("شحن الرصيد"), onTopUp)
        QuickAction(Icons.Filled.ReceiptLong, tr("السجل"), onHistory)
    }
}

@Composable
private fun QuickAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier.size(60.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = NumberOneColors.GoldMid, modifier = Modifier.size(26.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** Full-width horizontal card with a gold medallion, title, subtitle, and chevron, on layered glass. */
@Composable
private fun FullWidthActionCard(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    val gold = Brush.linearGradient(listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep))
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .layeredGlass(radius = 22.dp)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(modifier = Modifier.size(52.dp).clip(CircleShape).background(gold), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = NumberOneColors.Obsidian, modifier = Modifier.size(26.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = NumberOneColors.GoldMid, modifier = Modifier.size(22.dp))
    }
}

// One-time setup prompt (dialog)

private enum class SetupItemKind { NOTIFICATIONS, MICROPHONE, BATTERY }

private fun readSetupItems(ctx: Context): Map<SetupItemKind, Boolean> = mapOf(
    SetupItemKind.NOTIFICATIONS to (
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ),
    SetupItemKind.MICROPHONE to (
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ),
    SetupItemKind.BATTERY to (
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        ),
)

@Composable
private fun rememberSetupItems(): MutableState<Map<SetupItemKind, Boolean>> {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val items = remember { mutableStateOf(readSetupItems(ctx)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) items.value = readSetupItems(ctx)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return items
}

private fun setupItemTexts(kind: SetupItemKind): Pair<String, String> = when (kind) {
    SetupItemKind.NOTIFICATIONS -> tr("الإشعارات") to tr("تنبيهات المكالمات والرسائل الواردة")
    SetupItemKind.MICROPHONE -> tr("الميكروفون") to tr("لإجراء المكالمات الصوتية")
    SetupItemKind.BATTERY -> tr("استثناء البطارية") to tr("لاستقبال المكالمات والتطبيق في الخلفية")
}

@Composable
private fun SetupPromptDialog(items: MutableState<Map<SetupItemKind, Boolean>>, onLater: () -> Unit) {
    val ctx = LocalContext.current
    val current = items.value
    val missing = SetupItemKind.values().filter { current[it] == false }

    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        items.value = readSetupItems(ctx)
    }

    fun openFirstMissing() {
        when (missing.firstOrNull() ?: return) {
            SetupItemKind.NOTIFICATIONS, SetupItemKind.MICROPHONE -> {
                val perms = buildList {
                    if (current[SetupItemKind.MICROPHONE] == false) add(Manifest.permission.RECORD_AUDIO)
                    if (current[SetupItemKind.NOTIFICATIONS] == false && Build.VERSION.SDK_INT >= 33) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                if (perms.isEmpty()) items.value = readSetupItems(ctx)
                else runtimeLauncher.launch(perms.toTypedArray())
            }
                SetupItemKind.BATTERY -> SystemOptimizationHelper.requestIgnoreBatteryOptimizations(ctx)
        }
    }

    val goldBrush = Brush.linearGradient(listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep))
    val shape = RoundedCornerShape(24.dp)

    Dialog(onDismissRequest = onLater, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(shape)
                .border(1.5.dp, goldBrush, shape)
                .background(NumberOneColors.CardGradient)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                tr("تفعيل استقبال المكالمات والرسائل"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = NumberOneColors.GoldLight
            )
            Text(
                tr("فعّل الصلاحيات الثلاث لتصلك المكالمات والرسائل وأرقام التحقق دون انقطاع."),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.78f)
            )
            SetupItemKind.values().forEach { kind ->
                val (title, subtitle) = setupItemTexts(kind)
                SetupItemRow(title = title, subtitle = subtitle, done = current[kind] == true)
            }
            RoyalButton(text = tr("تفعيل الكل الآن"), onClick = { openFirstMissing() })
            TextButton(onClick = onLater, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(tr("لاحقاً"), color = NumberOneColors.GoldLight, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SetupItemRow(title: String, subtitle: String, done: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) successColor() else NumberOneColors.GoldMid,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
        }
        if (done) Text(tr("مفعّل"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = successColor())
    }
}

@Composable
private fun AccountTab(vm: AppViewModel, engagementVm: EngagementViewModel?, userEmail: String?, isAdmin: Boolean, offer: TelnyxOffer?, activity: TelnyxUserActivity?, selectedCaller: String, onSelectCaller: (String) -> Unit, onOpenBuyNumber: () -> Unit, onNavigate: (String) -> Unit, onLogout: () -> Unit) {
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    val uid = remember { SupabaseClientProvider.client.auth.currentUserOrNull()?.id.orEmpty() }
    val name = userEmail?.substringBefore("@")?.takeIf { it.isNotBlank() } ?: tr("عميلنا")
    val numbers = offer?.numbers.orEmpty()
    val caller = selectedCaller.ifBlank { numbers.firstOrNull()?.phoneNumber.orEmpty() }
    var txDialogOpen by remember { mutableStateOf(false) }
    var adminConfirmed by remember(isAdmin) { mutableStateOf(isAdmin) }
    LaunchedEffect(Unit) { if (!adminConfirmed) runCatching { SupabaseClientProvider.client.postgrest.rpcDecode<Boolean>("is_admin") }.onSuccess { if (it) adminConfirmed = true } }

    if (txDialogOpen) AlertDialog(
        onDismissRequest = { txDialogOpen = false }, title = { Text(tr("سجل المعاملات والفواتير"), fontWeight = FontWeight.Black) },
        text = { Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val txs = activity?.transactions.orEmpty()
            if (txs.isEmpty()) Text(tr("لا توجد معاملات مسجلة بعد."), style = MaterialTheme.typography.bodySmall)
            txs.forEach { t ->
                val title = when (t.referenceType) { "telnyx_voice"-> tr("مكالمة صوتية دولية"); "telnyx_sms"-> tr("رسالة SMS صادرة"); "telnyx_purchase"-> tr("شراء رقم سحابي"); else -> t.description.ifBlank { tr("معاملة مالية") } }
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(ltr("${if (t.direction == "debit") "-" else "+"}${formatAmount(t.amount)} USDT"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = if (t.direction == "debit") dangerColor() else successColor()) }
                        if (t.description.isNotBlank()) Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(ltr(t.createdAt.take(16).replace("T", " ")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } }, confirmButton = { TextButton(onClick = { txDialogOpen = false }) { Text(tr("إغلاق")) } }
    )

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(tr("حسابي"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
        Row(modifier = Modifier.fillMaxWidth().layeredGlass(radius = 20.dp).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(modifier = Modifier.size(50.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Text(name.take(2).uppercase(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary) }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                if (!userEmail.isNullOrBlank()) Text(userEmail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (uid.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.clickable { clip.setText(AnnotatedString(uid)); android.widget.Toast.makeText(ctx, tr("تم نسخ معرّف الحساب"), android.widget.Toast.LENGTH_SHORT).show() }) {
                    Text(ltr("ID: ${uid.take(8)}…"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.Filled.ContentCopy, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
                }
            }
        }
        GroupedSurface {
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).clickable(role = Role.Button, onClick = { onNavigate(AppRoutes.WALLET) }).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("الرصيد"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(ltr("${formatAmount(vm.wallet.balance)} USDT"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                    Text(tr("شحن الرصيد ›"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)))
                Column(modifier = Modifier.weight(1f).clickable(role = Role.Button, onClick = onOpenBuyNumber).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("أرقامك الدائمة"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(numbers.size.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                    Text(tr("نشط • شراء ›"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = successColor())
                }
            }
        }
        GroupedSurface {
        ActionRow(tr("رقم الاتصال الصادر"), if (caller.isNotBlank()) "\u2066$caller\u2069" else tr("لا يوجد رقم نشط — اضغط للشراء"), Icons.Filled.PhoneAndroid, {
            if (numbers.size > 1) onSelectCaller(numbers[(numbers.indexOfFirst { item -> item.phoneNumber == caller } + 1) % numbers.size].phoneNumber)
            else if (caller.isNotBlank()) {
                clip.setText(androidx.compose.ui.text.AnnotatedString(caller))
                android.widget.Toast.makeText(ctx, tr("تم نسخ الرقم"), android.widget.Toast.LENGTH_SHORT).show()
            } else onOpenBuyNumber()
        })
        ActionRow(tr("المعاملات والفواتير"), tr("الشحن، الأرقام، المكالمات الصوتية، والرسائل"), Icons.Filled.ReceiptLong, { txDialogOpen = true })
        ActionRow(tr("حالة الشبكة الصوتية"), if (caller.isNotBlank()) tr("متصلة ومفعّلة (Online)") else tr("جاهزة للاتصال الدولي — اضغط للفتح"), Icons.Filled.CheckCircle, { onOpenBuyNumber() })
        ActionRow(tr("الدعم الفني"), tr("تواصل مع فريق الدعم والمساعدة"), Icons.Filled.SupportAgent, { onNavigate(AppRoutes.SUPPORT) })
        ActionRow(tr("الإعدادات"), tr("اللغة، المظهر، والأمان"), Icons.Filled.Settings, { onNavigate(AppRoutes.SETTINGS) })
        if (adminConfirmed) ActionRow(tr("لوحة الإدارة"), tr("إدارة نسب الربح والطلبات والإيداعات"), Icons.Filled.AdminPanelSettings, { onNavigate(AppRoutes.ADMIN) }, highlighted = true)
        ActionRow(tr("المهام اليومية"), tr("نفّذ مهام بسيطة واكسب رصيداً فورياً"), Icons.Filled.TaskAlt, { onNavigate(AppRoutes.DAILY_TASKS) })
        ActionRow(tr("ادعُ صديقاً واربح"), tr("احصل على 10% مكافأة على أول إيداع لصديقك"), Icons.Filled.CardGiftcard, { onNavigate(AppRoutes.REFERRALS) })
        ShareAppRow(showDivider = false)
        }
        TextButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) { Text(tr("تسجيل الخروج"), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) }
    }
}

/** Official Number One website linked from the share message. TODO: replace with the official site URL. */
private const val SHARE_URL = "https://vip.numberone-vip.aclclouds.online"

@Composable
private fun ShareAppRow(showDivider: Boolean = true) {
    val ctx = LocalContext.current
    ActionRow(
        tr("مشاركة التطبيق"),
        tr("شارك Number One مع أصدقائك"),
        Icons.Filled.Share,
        { shareApp(ctx) },
        showDivider = showDivider
    )
}

private fun shareApp(ctx: Context) {
    val text = tr("Number One | المنصة المتكاملة للاتصالات والحلول الرقمية\n\nنضع بين يديك منظومة اتصالات متكاملة للأفراد وروّاد الأعمال بمعايير موثوقية عالية وشفافية تامة:\n— أرقام دولية دائمة خاصة (مع خيارات تحويل المكالمات، البريد الصوتي، وإظهار هوية المتصل).\n— شرائح السفر الإلكترونية العالمية (Travel eSIM) وخدمة فحص بيانات الأرقام للشركات (HLR Lookup).\n— تفعيل فوري للتطبيقات ومكالمات دولية فائقة الوضوح إلى سوريا وكافة أنحاء العالم.\n— نظام محفظة رقمية متطور يدعم الشحن الفوري والآمن عبر شام كاش (ShamCash) و USDT.\n\nللوصول إلى المنصة وتحميل التطبيق الرسمي:") + "\n" + SHARE_URL
    val chooserTitle = tr("مشاركة Number One")
    val imageIntent: Intent? = runCatching {
        val file = writeAppIcon(ctx)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.shareprovider", file)
        Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }.getOrNull()
    val intent = imageIntent ?: Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(intent, chooserTitle).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (imageIntent != null) {
            clipData = imageIntent.clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    runCatching { ctx.startActivity(chooser) }
}

private fun writeAppIcon(ctx: Context): File {
    val size = 512
    val drawable = ContextCompat.getDrawable(ctx, R.mipmap.ic_launcher)
        ?: throw IllegalStateException("launcher icon not found")
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    drawable.setBounds(0, 0, size, size)
    drawable.draw(Canvas(bitmap))
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, "number_one_icon.png")
    val ok = FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bitmap.recycle()
    if (!ok || file.length() == 0L) throw IllegalStateException("icon PNG encoding failed")
    return file
}

/** "خدمات رجال الأعمال والمسافرين": two entry points into the Bitcall-backed services. */
@Composable
private fun BusinessServicesSection(onNavigate: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            tr("خدمات رجال الأعمال والمسافرين"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Black,
        )
        GroupedSurface {
            ActionRow(
                tr("شريحة السفر eSIM"),
                tr("باقات إنترنت حسب الدولة، تُدفع بـ USDT"),
                Icons.Filled.SimCard,
                { onNavigate(BusinessRoutes.TRAVEL_ESIM) },
            )
            ActionRow(
                tr("فحص الأرقام للشركات"),
                tr("حالة الرقم والشبكة والتجوال لأي رقم دولي"),
                Icons.Filled.ManageSearch,
                { onNavigate(BusinessRoutes.HLR_LOOKUP) },
                        showDivider = true,
                    )
                    ActionRow(
                        "بروكسيات ثابتة (Static Proxy)",
                        "عناوين IP سكنية ثابتة ومخصصة (HTTP & SOCKS5)",
                        Icons.Filled.Public,
                        { onNavigate(BusinessRoutes.STATIC_PROXY) },
                        showDivider = true,
                    )
                    ActionRow(
                        "مولّد العناوين الدولية (مجاناً)",
                        "عناوين ورموز بريدية مطابقة لدولة الرقم والبروكسي",
                        Icons.Filled.LocationOn,
                        { onNavigate(BusinessRoutes.ADDRESS_GENERATOR) },
                        showDivider = true,
            )
            ActionRow(
                tr("بيع وشراء USDT"),
                tr("اشترِ USDT إلى محفظتك أو بِعها مقابل رصيد التطبيق"),
                Icons.Filled.SwapHoriz,
                { onNavigate(BusinessRoutes.USDT_EXCHANGE) },
                showDivider = false,
            )
        }
    }
}


@Composable
private fun NumberFeaturesDialog(phoneNumber: String, numberId: String, onDismiss: () -> Unit) {
    var fwdPrice by remember { mutableStateOf(0.30) }
    var vmPrice by remember { mutableStateOf(0.50) }
    var cnamPrice by remember { mutableStateOf(0.60) }
    LaunchedEffect(numberId) {
        runCatching {
            val rows = com.numberone.numberone.data.remote.SupabaseClientProvider.client.postgrest["app_pricing_config"]
                .select {
                    filter {
                        isIn("key", listOf(
                            "telnyx_addon_forwarding_monthly_usdt",
                            "telnyx_addon_voicemail_monthly_usdt",
                            "telnyx_addon_cnam_monthly_usdt"
                        ))
                    }
                }.decodeList<kotlinx.serialization.json.JsonObject>()
            rows.forEach { r ->
                val k = r["key"]?.toString()?.replace("\"", "") ?: ""
                val v = r["value_num"]?.toString()?.replace("\"", "")?.toDoubleOrNull()
                if (v != null && v > 0.0) {
                    when (k) {
                        "telnyx_addon_forwarding_monthly_usdt" -> fwdPrice = v
                        "telnyx_addon_voicemail_monthly_usdt" -> vmPrice = v
                        "telnyx_addon_cnam_monthly_usdt" -> cnamPrice = v
                    }
                }
            }
        }
    }
    val scope = rememberCoroutineScope()
    var fwdEnabled by remember { mutableStateOf(false) }
    var fwdTarget by remember { mutableStateOf("") }
    var vmEnabled by remember { mutableStateOf(false) }
    var cnamEnabled by remember { mutableStateOf(false) }
    var cnamText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    fun toggleFeature(feature: String, enabled: Boolean, value: String? = null, onSuccess: () -> Unit) {
        scope.launch {
            busy = true; statusMsg = null
            try {
                com.numberone.numberone.data.remote.SupabaseClientProvider.client.functions.invoke("telnyx-number-features") {
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject {
                        put("number_id", numberId); put("feature", feature); put("enabled", enabled)
                        if (value != null) put("value", value)
                    })
                }
                onSuccess()
                statusMsg = if (enabled) tr("تم تفعيل الميزة بنجاح على رقمك.") else tr("تم إيقاف الميزة بنجاح.")
            } catch (e: Exception) {
                statusMsg = e.message ?: tr("تعذّر تحديث الميزة، تحقق من رصيد المحفظة.")
            } finally { busy = false }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("${tr("مزايا الرقم")} • $phoneNumber", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("جميع المزايا اختيارية ومجانية عند عدم التفعيل. فعّل فقط ما تحتاجه:"), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("تحويل المكالمات التلقائي"), fontWeight = FontWeight.Bold)
                        Text("0.30 USDT / ${tr("شهر")}", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFD54F))
                    }
                    Switch(checked = fwdEnabled, enabled = !busy, onCheckedChange = { w ->
                        if (w && fwdTarget.isBlank()) statusMsg = tr("أدخل رقم التحويل أولاً.")
                        else toggleFeature("forwarding", w, fwdTarget) { fwdEnabled = w }
                    })
                }
                OutlinedTextField(value = fwdTarget, onValueChange = { fwdTarget = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text(tr("رقم التحويل الدولي (+963...)")) })
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("البريد الصوتي الذكي"), fontWeight = FontWeight.Bold)
                        Text("0.50 USDT / ${tr("شهر")}", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFD54F))
                    }
                    Switch(checked = vmEnabled, enabled = !busy, onCheckedChange = { w -> toggleFeature("voicemail", w) { vmEnabled = w } })
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("إظهار اسم المتصل (CNAM)"), fontWeight = FontWeight.Bold)
                        Text("0.60 USDT / ${tr("شهر")}", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFD54F))
                    }
                    Switch(checked = cnamEnabled, enabled = !busy, onCheckedChange = { w ->
                        if (w && cnamText.isBlank()) statusMsg = tr("أدخل الاسم أولاً.")
                        else toggleFeature("cnam", w, cnamText) { cnamEnabled = w }
                    })
                }
                OutlinedTextField(value = cnamText, onValueChange = { cnamText = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text(tr("الاسم الظاهر (15 حرفاً)")) })
                androidx.compose.material3.HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(tr("تمديد صلاحية الرقم مسبقاً"), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(1 to tr("1ش"), 3 to tr("3ش -10%"), 6 to tr("6ش -15%"), 12 to tr("سنة -20%")).forEach { (m, lbl) ->
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                scope.launch {
                                    busy = true; statusMsg = null
                                    try {
                                        com.numberone.numberone.data.remote.SupabaseClientProvider.client.postgrest.rpc(
                                            "user_extend_telnyx_number",
                                            buildJsonObject { put("p_number_id", numberId); put("p_months", m) }
                                        )
                                        statusMsg = "${tr("تم تمديد صلاحية الرقم بنجاح لمدة")} $m ${tr("شهر")}."
                                    } catch (e: Exception) {
                                        statusMsg = e.message ?: tr("تعذّر التمديد، تأكد من توفر الرصيد.")
                                    } finally { busy = false }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text(lbl, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
                if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp))
                statusMsg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFD54F)) }
            }
        },
        confirmButton = { TextButton(onClick = { if (!busy) onDismiss() }) { Text(tr("إغلاق")) } }
    )
}




===== FILE: /sdcard/Download/تصحيح تحديث 24 _11/numberone-upload-to-github (٣)/app/src/main/java/com/numberone/numberone/data/repository/AdminRepositoryImpl.kt =====
package com.numberone.numberone.data.repository

import com.numberone.numberone.core.error.AppError
import com.numberone.numberone.core.error.AppException
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.AdminRpc
import com.numberone.numberone.data.remote.SupabaseAdminRpc
import com.numberone.numberone.data.remote.SupabaseClientProvider
import com.numberone.numberone.data.remote.rpcJson
import com.numberone.numberone.data.remote.rpcRaw
import com.numberone.numberone.domain.model.*
import com.numberone.numberone.domain.repository.AdminRepository
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import kotlin.time.Duration.Companion.minutes

@Serializable
private data class UserIdRow(@SerialName("user_id") val userId: String = "")

/**
 * Admin RPC access.
 *
 * Every list RPC is decoded through [rows], and every scalar/boolean result through
 * [numberResult] / [booleanResult]. These throw an exception whose message names the RPC and
 * the decoding problem, so the admin panel can show the real cause instead of a generic error.
 */
class AdminRepositoryImpl(
    private val rpc: AdminRpc = SupabaseAdminRpc()
) : AdminRepository {
    private companion object { const val TAG = "AdminRepo" }
    private val dateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val bscRegex = Regex("^0x[0-9a-fA-F]{40}$")
    private val phoneRegex = Regex("^\\+[1-9][0-9]{7,14}$")
    private val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    // ---- Decoding helpers ---------------------------------------------------

    /** Decodes a list-returning RPC. A null or blank response is an empty list. */
    private inline fun <reified T> rows(rpc: String, raw: String): List<T> {
        val text = raw.trim()
        if (text.isEmpty() || text == "null") return emptyList()
        return try {
            rpcJson.decodeFromString(ListSerializer(serializer<T>()), text)
        } catch (e: Exception) {
            AppLog.error(TAG, "admin RPC $rpc: undecodable response", e)
            throw AppException(AppError.ServerResponse, e)
        }
    }

    /**
     * Reads a numeric result (new balance, credited amount). Accepts a bare number, a one-row
     * array, or an object; for objects it prefers a key that mentions "balance".
     */
    private fun numberResult(rpc: String, raw: String): Double {
        fun pick(el: JsonElement): Double? = when (el) {
            is JsonPrimitive -> el.doubleOrNull
            is JsonArray -> el.firstNotNullOfOrNull { pick(it) }
            is JsonObject -> (el.entries.filter { "balance" in it.key }.firstNotNullOfOrNull { pick(it.value) })
                ?: el.values.firstNotNullOfOrNull { pick(it) }
            else -> null
        }
        val parsed = runCatching { rpcJson.parseToJsonElement(raw) }.getOrNull()
        return parsed?.let { pick(it) }
            ?: run {
                AppLog.error(TAG, "admin RPC $rpc: unexpected response shape")
                throw AppException(AppError.ServerResponse)
            }
    }

    /** Reads a boolean result. A successful call with no boolean body counts as true. */
    private fun booleanResult(raw: String): Boolean {
        val parsed = runCatching { rpcJson.parseToJsonElement(raw) }.getOrNull()
        return (parsed as? JsonPrimitive)?.booleanOrNull ?: true
    }

    // ---- Summary & shams ----------------------------------------------------

    override suspend fun getSummary() = runCatching {
        val deposits = rows<AdminWalletDeposit>("admin_list_wallet_deposits", rpc.rpcRaw("admin_list_wallet_deposits"))
        AdminSummary(
            customers = rows<AdminCustomer>("admin_list_customers", rpc.rpcRaw("admin_list_customers")).size,
            wallets = rows<AdminWalletBalance>("admin_list_wallet_balances", rpc.rpcRaw("admin_list_wallet_balances")).size,
            deposits = deposits.size,
            subscriptions = rows<AdminSubscription>("admin_list_subscriptions", rpc.rpcRaw("admin_list_subscriptions")).size,
            pendingDeposits = deposits.count { isOpenStatus(it.status) }
        )
    }

    override suspend fun listShamCashTopUps() = runCatching {
        rows<AdminShamCashTopUp>("admin_list_sham_cash_topups", rpc.rpcRaw("admin_list_sham_cash_topups"))
    }

    override suspend fun approveShamCashTopUp(requestId: String, creditedUsdt: Double) = runCatching {
        require(uuidRegex.matches(requestId)) { tr("معرّف غير صالح") }
        require(creditedUsdt.isFinite() && creditedUsdt > 0.0 && creditedUsdt <= 1_000_000.0) { tr("مبلغ USDT غير صالح") }
        val raw = rpc.rpcRaw(
            "admin_approve_sham_cash_topup",
            buildJsonObject { put("p_request_id", requestId); put("p_credited_usdt_amount", creditedUsdt) }
        )
        numberResult("admin_approve_sham_cash_topup", raw)
    }

    override suspend fun rejectShamCashTopUp(requestId: String, reason: String) = runCatching {
        require(uuidRegex.matches(requestId)) { tr("معرّف غير صالح") }
        require(reason.isNotBlank()) { tr("سبب الرفض مطلوب") }
        val raw = rpc.rpcRaw(
            "admin_reject_sham_cash_topup",
            buildJsonObject { put("p_request_id", requestId); put("p_reason", reason.trim()) }
        )
        booleanResult(raw)
    }

    // ---- Orders -------------------------------------------------------------

    override suspend fun listOrders() = runCatching {
        rows<Order>("admin_list_orders", rpc.rpcRaw("admin_list_orders"))
    }

    override suspend fun approveOrder(orderId: String, phoneNumber: String, accessCode: String, expiryDate: String) = runCatching {
        require(orderId.isNotBlank() && phoneNumber.isNotBlank() && accessCode.isNotBlank()) { tr("جميع الحقول مطلوبة") }
        require(dateRegex.matches(expiryDate.trim())) { tr("صيغة التاريخ yyyy-MM-dd") }
        java.time.LocalDate.parse(expiryDate.trim())
        rpc.rpcRaw(
            "admin_approve_order",
            buildJsonObject {
                put("p_order_id", orderId); put("p_phone_number", phoneNumber.trim())
                put("p_access_code", accessCode.trim()); put("p_expiry_date", expiryDate.trim())
            }
        )
        Unit
    }

    override suspend fun rejectOrder(orderId: String, reason: String) = runCatching {
        require(orderId.isNotBlank() && reason.isNotBlank()) { tr("سبب الرفض مطلوب") }
        rpc.rpcRaw("admin_reject_order", buildJsonObject { put("p_order_id", orderId); put("p_reason", reason.trim()) })
        Unit
    }

    override suspend fun getReceiptUrl(path: String) = runCatching {
        require(path.isNotBlank() && !path.contains("..")) { tr("مسار غير صالح") }
        SupabaseClientProvider.client.storage["payment-receipts"].createSignedUrl(path, 5.minutes)
    }

    // ---- Command-center additions ------------------------------------------

    override suspend fun listDeposits() = runCatching {
        rows<AdminWalletDeposit>("admin_list_wallet_deposits", rpc.rpcRaw("admin_list_wallet_deposits"))
    }

    override suspend fun listSubscriptions() = runCatching {
        rows<AdminSubscription>("admin_list_subscriptions", rpc.rpcRaw("admin_list_subscriptions"))
    }

    override suspend fun getPaymentConfig() = runCatching {
        // The RPC may return a single object or a one-row table; accept both.
        val element = rpcJson.parseToJsonElement(rpc.rpcRaw("get_payment_config"))
        val obj = when (element) {
            is JsonObject -> element
            is JsonArray -> element.firstOrNull() as? JsonObject
            else -> null
        }
        if (obj == null) AppPaymentConfig() else rpcJson.decodeFromJsonElement(AppPaymentConfig.serializer(), obj)
    }

    override suspend fun updatePaymentConfig(config: AppPaymentConfig) = runCatching {
        val wallet = config.binanceWalletAddress.trim()
        require(wallet.isEmpty() || bscRegex.matches(wallet)) { tr("عنوان محفظة BEP20 غير صالح (يبدأ بـ 0x ويتكون من 42 خانة)") }
        require(config.binanceNetwork.equals("BEP20", ignoreCase = true)) { tr("شبكة الإيداع المدعومة هي BEP20 فقط") }
        require(config.shamCashName.length <= 120) { tr("اسم صاحب حساب شام كاش طويل جداً") }
        require(config.sypUsdRate.isFinite() && config.sypUsdRate >= 0.0 && config.sypUsdRate <= 10_000_000.0) { tr("سعر صرف الليرة غير صالح") }
        require(config.promoBannerText.length <= 300) { tr("نص البانر طويل (الحد 300 حرف)") }
        // Match the live five-argument public RPC signature exactly.
        rpc.rpcRaw(
            "admin_update_payment_config",
            buildJsonObject {
                put("p_binance_wallet_address", wallet)
                put("p_sham_cash_account", config.shamCashAccount.trim())
                put("p_sham_cash_name", config.shamCashName.trim())
                put("p_syp_usd_rate", config.sypUsdRate)
                put("p_promo_banner_text", config.promoBannerText.trim())
            }
        )
        Unit
    }

    override suspend fun listServices() = runCatching {
        rows<AdminService>("admin_list_services", rpc.rpcRaw("admin_list_services"))
    }

    override suspend fun upsertService(draft: ServiceDraft) = runCatching {
        require(draft.name.isNotBlank()) { tr("اسم الخدمة مطلوب") }
        require(draft.price.isFinite() && draft.price >= 0.0 && draft.price <= 1_000_000.0) { tr("السعر غير صالح") }
        draft.id?.let { require(it.isNotBlank()) { tr("معرّف غير صالح") } }
        rpc.rpcRaw(
            "admin_upsert_service",
            buildJsonObject {
                draft.id?.let { put("p_id", it.trim()) }
                put("p_name", draft.name.trim())
                // Live RPC derives the services.country column from p_country_code.
                // It has no p_country parameter.
                put("p_country_code", draft.countryCode.trim())
                put("p_price", draft.price)
                put("p_currency", "USDT")
                put("p_description", draft.description.trim())
                put("p_is_active", draft.isActive)
            }
        )
        Unit
    }

    override suspend fun deleteService(serviceId: String) = runCatching {
        require(serviceId.isNotBlank()) { tr("معرّف غير صالح") }
        try {
            rpc.rpcRaw("admin_delete_service", buildJsonObject { put("p_id", serviceId) })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val m = e.message.orEmpty().lowercase()
            if ("foreign key" in m || "violates" in m || "in_use" in m) {
                throw AppException(AppError.ServiceInUse, e)
            }
            throw e
        }
        Unit
    }

    // ---- Users & wallets ----------------------------------------------------

    override suspend fun listUsers() = runCatching {
        // Uses the EXISTING admin_list_customers / admin_list_wallet_balances functions.
        // Role comes from admin_list_admin_ids(); if that is not deployed the role stays unknown (null).
        val balances = rows<AdminWalletBalance>("admin_list_wallet_balances", rpc.rpcRaw("admin_list_wallet_balances"))
            .associateBy { it.userId }
        val adminIds = runCatching {
            rows<UserIdRow>("admin_list_admin_ids", rpc.rpcRaw("admin_list_admin_ids")).map { it.userId }.toSet()
        }.getOrNull()
        rows<AdminCustomer>("admin_list_customers", rpc.rpcRaw("admin_list_customers")).map {
            val w = balances[it.userId]
            AdminUser(
                userId = it.userId,
                email = it.email,
                role = adminIds?.let { ids -> if (it.userId in ids) "Admin" else "User" },
                balance = w?.balance ?: 0.0,
                currency = w?.currency ?: "USDT",
                createdAt = it.createdAt
            )
        }
    }

    override suspend fun listWalletTransactions(limit: Int) = runCatching {
        require(limit in 1..500) { tr("عدد الصفوف غير صالح") }
        rows<WalletTransaction>(
            "admin_list_wallet_transactions",
            rpc.rpcRaw("admin_list_wallet_transactions", buildJsonObject { put("p_limit", limit) })
        )
    }

    override suspend fun adjustWalletBalance(userId: String, amount: Double, note: String, requestId: String) = runCatching {
        require(uuidRegex.matches(requestId)) { tr("معرّف العملية غير صالح") }
        require(uuidRegex.matches(userId)) { tr("معرّف غير صالح") }
        require(amount.isFinite() && amount != 0.0 && kotlin.math.abs(amount) <= 1_000_000.0) { tr("مبلغ USDT غير صالح") }
        require(note.isNotBlank()) { tr("ملاحظة التدقيق مطلوبة") }
        val raw = rpc.rpcRaw(
            "admin_adjust_wallet_balance",
            buildJsonObject { put("p_user_id", userId); put("p_amount", amount); put("p_note", note.trim()); put("p_request_id", requestId) }
        )
        numberResult("admin_adjust_wallet_balance", raw)
    }

    override suspend fun assignSubscription(
        userId: String, serviceId: String, phoneNumber: String, accessCode: String, expiryDate: String
    ) = runCatching {
        require(uuidRegex.matches(userId) && serviceId.isNotBlank()) { tr("اختر المستخدم والخدمة") }
        require(phoneNumber.isNotBlank() && accessCode.isNotBlank()) { tr("الرقم ورمز الوصول مطلوبان") }
        require(dateRegex.matches(expiryDate.trim())) { tr("صيغة التاريخ yyyy-MM-dd") }
        java.time.LocalDate.parse(expiryDate.trim())
        require(accessCode.trim().length in 8..256) { tr("رمز الوصول يجب أن يكون بين 8 و256 خانة") }
        require(phoneRegex.matches(phoneNumber.trim())) { tr("رقم الهاتف غير صالح") }
        rpc.rpcRaw(
            "admin_add_subscription_for_user",
            buildJsonObject {
                put("p_user_id", userId); put("p_service_id", serviceId.trim())
                put("p_access_code", accessCode.trim()); put("p_phone_number", phoneNumber.trim())
                put("p_expiry_date", expiryDate.trim())
                put("p_admin_note", "Assigned manually from admin panel")
            }
        )
        Unit
    }

    override suspend fun resetSubscriptionAccess(subscriptionId: String, accessCode: String, expiryDate: String) = runCatching {
        require(subscriptionId.isNotBlank()) { tr("معرّف غير صالح") }
        val date = expiryDate.trim()
        require(accessCode.isNotBlank() || date.isNotEmpty()) { tr("أدخل رمزاً جديداً أو تاريخ انتهاء") }
        if (date.isNotEmpty()) {
            require(dateRegex.matches(date)) { tr("صيغة التاريخ yyyy-MM-dd") }
            java.time.LocalDate.parse(date)
        }
        require(uuidRegex.matches(subscriptionId)) { tr("معرّف غير صالح") }
        if (accessCode.isNotBlank()) require(accessCode.trim().length in 8..256) { tr("رمز الوصول يجب أن يكون بين 8 و256 خانة") }
        rpc.rpcRaw(
            "admin_reset_subscription_access",
            buildJsonObject {
                put("p_subscription_id", subscriptionId)
                if (accessCode.isNotBlank()) put("p_access_code", accessCode.trim())
                if (date.isNotEmpty()) put("p_expiry_date", date)
            }
        )
        Unit
    }
}




===== FILE: /data/data/com.termux/files/home/lcp/app/src/main/java/com/numberone/numberone/data/remote/SupportDataSource.kt =====
package com.numberone.numberone.data.remote

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

@Serializable
data class SupportMessageDto(
    val id: String,
    val user_id: String? = null,
    val contact_email: String? = null,
    val sender_role: String,
    val message_text: String,
    val is_read: Boolean = false,
    val created_at: String
)

/** One conversation row returned to the admin inbox by admin_support_threads(). */
@Serializable
data class SupportThreadDto(
    val thread_key: String,
    val thread_user_id: String? = null,
    val guest_email: String? = null,
    val customer_email: String? = null,
    val last_message: String = "",
    val last_at: String = "",
    val unread_count: Int = 0
)

@Serializable
private data class NewSupportMessage(
    val user_id: String? = null,
    val contact_email: String? = null,
    val sender_role: String,
    val message_text: String
)

/** Support chat data access. RLS and the RPCs below are the security boundary. */
object SupportDataSource {
    private const val TABLE = "support_messages"
    private val client get() = SupabaseClientProvider.client

    /** Customer: own messages only (enforced by RLS), oldest first. */
    suspend fun myMessages(): List<SupportMessageDto> {
        val uid = client.auth.currentUserOrNull()?.id ?: return emptyList()
        return client.from(TABLE).select {
            filter { eq("user_id", uid) }
            order("created_at", Order.ASCENDING)
        }.decodeList<SupportMessageDto>()
    }

    suspend fun sendAsCustomer(text: String) {
        val uid = client.auth.currentUserOrNull()?.id ?: error("not signed in")
        client.from(TABLE).insert(NewSupportMessage(user_id = uid, sender_role = "user", message_text = text))
    }

    /** Customer: number of admin replies they have not opened yet. */
    suspend fun unreadCount(): Int =
        client.postgrest.rpc("support_unread_count", buildJsonObject {}).decodeAs<Int>()

    /** Customer: marks the given admin replies as read (server checks ownership). */
    suspend fun markCustomerRead(ids: List<String>) {
        if (ids.isEmpty()) return
        client.postgrest.rpc(
            "support_mark_read_customer",
            buildJsonObject {
                putJsonArray("p_ids") { ids.forEach { add(JsonPrimitive(it)) } }
            }
        )
    }

    /** Guest (password recovery): goes through the rate-limited RPC. Returns the stored message id. */
    suspend fun submitGuestMessage(email: String, text: String): String =
        client.postgrest.rpc(
            "submit_guest_support_message",
            buildJsonObject {
                put("p_email", email)
                put("p_message", text)
            }
        ).decodeAs<String>()

    /** Admin: newest messages across all customers and guests (RLS allows admins only). */
    suspend fun adminRecentMessages(limit: Long = 500): List<SupportMessageDto> =
        client.from(TABLE).select {
            order("created_at", Order.DESCENDING)
            limit(limit)
        }.decodeList<SupportMessageDto>()

    /** Admin: conversation list with customer emails and unread counts (admin-only RPC). */
    suspend fun adminThreads(): List<SupportThreadDto> =
        client.postgrest.rpc("admin_support_threads", buildJsonObject {}).decodeList<SupportThreadDto>()

    suspend fun adminReply(target: SupportMessageDto, text: String) {
        client.from(TABLE).insert(
            NewSupportMessage(
                user_id = target.user_id,
                contact_email = target.contact_email,
                sender_role = "admin",
                message_text = text
            )
        )
    }

    suspend fun markRead(id: String) {
        client.from(TABLE).update({ set("is_read", true) }) {
            filter { eq("id", id) }
        }
    }
}




===== FILE: /sdcard/Download/InboundNumbersRepository-3.kt =====
package com.numberone.numberone.calls.inbound

import com.numberone.numberone.data.remote.SupabaseClientProvider
import com.numberone.numberone.data.remote.rpcDecode
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
private data class InboundLineRow(
    @SerialName("phone_number") val phoneNumber: String = "",
    @SerialName("sip_username") val sipUsername: String = "",
    @SerialName("sip_password") val sipPassword: String = "",
    @SerialName("sip_domain") val sipDomain: String = "sip.telnyx.com",
)

/** Loads the SIP identity of the signed-in user's active numbers. The server filters the rows. */
object InboundNumbersRepository {
    suspend fun lines(): List<InboundSipEngine.Line> {
        val rows = SupabaseClientProvider.client.postgrest
            .rpcDecode<List<InboundLineRow>>("get_my_telnyx_sip_credentials")
        return rows
            .filter { it.sipUsername.isNotBlank() && it.sipPassword.isNotBlank() && it.phoneNumber.isNotBlank() }
            .map {
                InboundSipEngine.Line(
                    phoneNumber = it.phoneNumber,
                    username = it.sipUsername,
                    password = it.sipPassword,
                    domain = it.sipDomain.ifBlank { "sip.telnyx.com" },
                )
            }
    }
}
