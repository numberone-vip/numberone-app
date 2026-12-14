package com.numberone.numberone.presentation.screens.virtualcards

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.numberone.numberone.core.components.NOButton
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.components.TopSnackbarHost
import com.numberone.numberone.core.components.dangerColor
import com.numberone.numberone.core.components.successColor
import com.numberone.numberone.core.components.warningColor
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.di.AppContainer
import com.numberone.numberone.domain.model.CardSecrets
import com.numberone.numberone.domain.model.IssueResult
import com.numberone.numberone.domain.model.VirtualCard
import com.numberone.numberone.domain.model.VirtualCardOrder
import com.numberone.numberone.domain.model.VirtualCardPackage
import com.numberone.numberone.presentation.viewmodel.AppViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private const val REVEAL_SECONDS = 30L
private const val HOLDER_MIN = 2
private const val HOLDER_MAX = 100
private const val MASK_EMPTY = "•••• •••• •••• ••••"

private enum class CardsTab { BUY, CARDS, ORDERS }

/** Revealed card details. Lives only in this screen's memory and is cleared by the timer or when the app stops. */
private class Reveal(val token: Long, val secrets: CardSecrets)

@Composable
fun VirtualCardsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onTopUp: () -> Unit,
    onSupport: () -> Unit
) {
    SecureWindow()

    val repository = remember { AppContainer.virtualCardRepository }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var tab by remember { mutableStateOf(CardsTab.BUY) }
    var packages by remember { mutableStateOf<List<VirtualCardPackage>>(emptyList()) }
    var selected by remember { mutableStateOf<VirtualCardPackage?>(null) }
    var orders by remember { mutableStateOf<List<VirtualCardOrder>>(emptyList()) }
    var cards by remember { mutableStateOf<List<VirtualCard>>(emptyList()) }
    var holder by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var revealingId by remember { mutableStateOf<String?>(null) }
    var reveal by remember { mutableStateOf<Reveal?>(null) }

    fun say(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    suspend fun loadAll() {
        repository.packages().onSuccess { list ->
            packages = list
            if (selected == null || list.none { it.balanceUsd == selected?.balanceUsd }) selected = list.firstOrNull()
        }
        repository.myOrders().onSuccess { orders = it }
        repository.myCards().onSuccess { cards = it }
    }

    LaunchedEffect(Unit) {
        vm.loadWallet()
        loadAll()
    }

    // Hide revealed secrets when the screen leaves the foreground, and when it is disposed.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) reveal = null
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            reveal = null
        }
    }

    // Auto-hide: each reveal has its own token, so a new reveal restarts the countdown.
    val currentReveal = reveal
    LaunchedEffect(currentReveal?.token) {
        if (currentReveal != null) {
            delay(REVEAL_SECONDS * 1000L)
            reveal = null
        }
    }

    fun buy() {
        val pkg = selected ?: return
        val name = holder.trim()
        if (busy) return
        busy = true
        scope.launch {
            val order = repository.purchase(pkg.balanceUsd, pkg.priceUsd, name).getOrElse { e ->
                busy = false
                say(purchaseMessage(e))
                return@launch
            }
            holder = ""
            // The wallet is already debited by the database. Now ask for fulfilment.
            val result = repository.requestIssue(order.id).getOrNull()
            busy = false
            loadAll()
            say(issueMessage(result))
            tab = CardsTab.ORDERS
        }
    }

    fun resend(order: VirtualCardOrder) {
        if (busy) return
        busy = true
        scope.launch {
            val result = repository.requestIssue(order.id).getOrNull()
            busy = false
            loadAll()
            say(issueMessage(result))
        }
    }

    fun revealCard(card: VirtualCard) {
        if (revealingId != null) return
        revealingId = card.id
        scope.launch {
            repository.revealDetails(card.id)
                .onSuccess { secrets ->
                    if (secrets.cardNumber != null) {
                        reveal = Reveal(System.nanoTime(), secrets)
                    } else {
                        say(revealMessage(secrets.code))
                    }
                }
                .onFailure { say(tr("تعذّر جلب تفاصيل البطاقة الآن، حاول لاحقاً")) }
            revealingId = null
        }
    }

    val pkg = selected
    val insufficient = pkg != null && vm.wallet.balance < pkg.priceUsd

    NOScaffold(title = tr("بطاقات الدفع المشحونة"), onBack = onBack) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                PrepaidCardCarousel(
                    packages = packages,
                    onPick = { balance ->
                        selected = packages.firstOrNull { it.balanceUsd.toInt() == balance }
                        tab = CardsTab.BUY
                    }
                )
                GoldInstructionsBox()
                FacebookAddFundsGuide()

                BalanceLine(balance = vm.wallet.balance, currency = vm.wallet.currency, onTopUp = onTopUp)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TabChip(tr("شراء"), tab == CardsTab.BUY) { tab = CardsTab.BUY }
                    TabChip(tr("بطاقاتي"), tab == CardsTab.CARDS) { tab = CardsTab.CARDS }
                    TabChip(tr("طلباتي"), tab == CardsTab.ORDERS) { tab = CardsTab.ORDERS }
                }

                when (tab) {
                    CardsTab.BUY -> BuySection(
                        packages = packages,
                        selected = selected,
                        onSelect = { selected = it },
                        holder = holder,
                        onHolder = { if (it.length <= HOLDER_MAX) holder = it },
                        insufficient = insufficient,
                        busy = busy,
                        canBuy = pkg != null && !insufficient && !busy &&
                            holder.trim().length in HOLDER_MIN..HOLDER_MAX,
                        onBuy = { buy() }
                    )
                    CardsTab.CARDS -> CardsSection(
                        cards = cards,
                        revealingId = revealingId,
                        onReveal = { revealCard(it) },
                        onSupport = onSupport
                    )
                    CardsTab.ORDERS -> OrdersSection(
                        orders = orders,
                        busy = busy,
                        onResend = { resend(it) },
                        onSupport = onSupport
                    )
                }
            }

            TopSnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }

    val shown = reveal
    if (shown != null) {
        RevealDialog(secrets = shown.secrets, onClose = { reveal = null })
    }
}

// ---------------------------------------------------------------- sections

@Composable
private fun BalanceLine(balance: Double, currency: String, onTopUp: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(tr("رصيد المحفظة"), style = MaterialTheme.typography.labelMedium)
            Text("${fmt(balance)} $currency", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = onTopUp) { Text(tr("شحن")) }
    }
}

@Composable
private fun BuySection(
    packages: List<VirtualCardPackage>,
    selected: VirtualCardPackage?,
    onSelect: (VirtualCardPackage) -> Unit,
    holder: String,
    onHolder: (String) -> Unit,
    insufficient: Boolean,
    busy: Boolean,
    canBuy: Boolean,
    onBuy: () -> Unit
) {
    NOCard {
        Text(tr("اختر الباقة"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (packages.isEmpty()) {
            Text(tr("لا توجد باقات متاحة حالياً"), style = MaterialTheme.typography.bodyMedium)
        }
        packages.forEach { p ->
            PackageRow(pkg = p, isSelected = selected?.balanceUsd == p.balanceUsd) { onSelect(p) }
        }

        OutlinedTextField(
            value = holder,
            onValueChange = onHolder,
            label = { Text(tr("اسم حامل البطاقة")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (insufficient) {
            Text(tr("رصيدك غير كافٍ لهذه الباقة. اشحن المحفظة أولاً."), color = dangerColor())
        }
        Text(
            tr("يُخصم السعر من محفظتك فوراً، ويُسلَّم الطلب عبر الدعم."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        NOButton(
            text = if (busy) tr("جارٍ تنفيذ الطلب...") else tr("اشترِ البطاقة"),
            onClick = { if (canBuy) onBuy() }
        )
    }
}

@Composable
private fun PackageRow(pkg: VirtualCardPackage, isSelected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${fmt(pkg.balanceUsd)} USD", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(tr("رصيد الإعلانات"), style = MaterialTheme.typography.bodySmall)
            }
            Text("${fmt(pkg.priceUsd)} USDT", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CardsSection(
    cards: List<VirtualCard>,
    revealingId: String?,
    onReveal: (VirtualCard) -> Unit,
    onSupport: () -> Unit
) {
    if (cards.isEmpty()) {
        NOCard { Text(tr("لا توجد بطاقات بعد"), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    cards.forEach { card ->
        NOCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    cardLabel(card.cardLabel),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(status = card.status)
            }
            Text(
                card.cardNumber ?: MASK_EMPTY,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                tr("الانتهاء") + ": " + expiry(card.expMonth, card.expYear),
                style = MaterialTheme.typography.bodySmall
            )

            when {
                card.providerCardId != null -> NOButton(
                    text = if (revealingId == card.id) tr("جارٍ الجلب...") else tr("عرض التفاصيل"),
                    onClick = { onReveal(card) }
                )
                card.status == "pending" -> Text(
                    tr("البطاقة قيد الإصدار"),
                    style = MaterialTheme.typography.bodySmall,
                    color = warningColor()
                )
                else -> {
                    Text(
                        tr("لعرض رقم البطاقة الكامل ورمز الأمان تواصل مع الدعم."),
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = onSupport) { Text(tr("تواصل مع الدعم")) }
                }
            }
        }
    }
}

@Composable
private fun OrdersSection(
    orders: List<VirtualCardOrder>,
    busy: Boolean,
    onResend: (VirtualCardOrder) -> Unit,
    onSupport: () -> Unit
) {
    if (orders.isEmpty()) {
        NOCard { Text(tr("لا توجد طلبات بعد"), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    orders.forEach { order ->
        NOCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    cardLabel(order.cardTier),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(status = order.status)
            }
            Text(
                "${fmt(order.pricePaidUsd)} USDT → ${fmt(order.cardBalanceUsd)} USD",
                style = MaterialTheme.typography.bodySmall
            )

            when (order.status) {
                "pending" -> {
                    Text(tr("طلبك قيد التنفيذ من الفريق."), style = MaterialTheme.typography.bodySmall)
                    OrderCountdown(createdAt = order.createdAt)
                    NOButton(
                        text = if (busy) tr("جارٍ الإرسال...") else tr("إعادة إرسال الطلب للتنفيذ"),
                        onClick = { if (!busy) onResend(order) }
                    )
                    TextButton(onClick = onSupport) { Text(tr("تواصل مع الدعم")) }
                }
                "issued" -> {
                    order.adminNote?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(note, style = MaterialTheme.typography.bodySmall)
                    }
                }
                "rejected" -> Text(
                    tr("تم استرداد المبلغ إلى محفظتك."),
                    style = MaterialTheme.typography.bodySmall,
                    color = dangerColor()
                )
            }
        }
    }
}

@Composable
private fun RevealDialog(secrets: CardSecrets, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } },
        title = { Text(tr("تفاصيل البطاقة")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("تُخفى هذه التفاصيل تلقائياً بعد 30 ثانية."),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    secrets.cardNumber.orEmpty().chunked(4).joinToString(" "),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(tr("رمز الأمان") + ": " + secrets.cvv.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                Text(tr("الانتهاء") + ": " + secrets.expirationDate.orEmpty(), style = MaterialTheme.typography.bodyLarge)
            }
        }
    )
}

// ---------------------------------------------------------------- small pieces

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
private fun StatusChip(status: String) {
    val (label, color) = when (status) {
        "active", "issued" -> tr("نشطة") to successColor()
        "pending" -> tr("قيد التنفيذ") to warningColor()
        "rejected" -> tr("مرفوضة") to dangerColor()
        else -> status to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(12.dp), color = color.copy(alpha = 0.15f)) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = color
        )
    }
}

// ---------------------------------------------------------------- messages and formatting

private fun purchaseMessage(e: Throwable): String {
    val m = e.message.orEmpty()
    return when {
        "INSUFFICIENT_BALANCE" in m -> tr("رصيدك غير كافٍ لإتمام الشراء")
        "PRICE_MISMATCH" in m -> tr("تغيّرت الأسعار، حدّث الشاشة وحاول مجدداً")
        "INVALID_HOLDER_NAME" in m -> tr("أدخل اسم حامل البطاقة (من 1 إلى 100 حرف)")
        "INVALID_AMOUNT" in m || "INVALID_TIER" in m -> tr("هذه الباقة غير متاحة حالياً")
        "NOT_AUTHENTICATED" in m -> tr("يرجى تسجيل الدخول")
        else -> tr("تعذّر إتمام الطلب، حاول لاحقاً")
    }
}

private fun issueMessage(result: IssueResult?): String = when (result?.reason) {
    "manual_fulfilment" -> tr("تم استلام طلبك. سيتم تنفيذه وتسليم بيانات البطاقة عبر الدعم.")
    "order_not_pending" -> tr("هذا الطلب تمت معالجته بالفعل")
    else -> if (result?.status == "active") tr("تم إصدار بطاقتك بنجاح") else tr("طلبك قيد المعالجة، ستظهر التحديثات هنا")
}

private fun revealMessage(code: String?): String = when (code) {
    "card_not_issued_yet" -> tr("البطاقة ما زالت قيد الإصدار")
    "card_not_found" -> tr("البطاقة غير موجودة")
    else -> tr("تعذّر جلب تفاصيل البطاقة الآن، حاول لاحقاً")
}

private fun cardLabel(raw: String?): String = when (raw) {
    "ads_funding" -> tr("بطاقة الإعلانات")
    null, "" -> tr("بطاقة افتراضية")
    else -> raw
}

private fun expiry(month: String?, year: String?): String =
    if (month.isNullOrBlank() || year.isNullOrBlank()) "—" else "${month.padStart(2, '0')}/$year"

private fun fmt(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.US, "%.2f", value)

// ---------------------------------------------------------------- prepaid card showcase

/** Showcase designs only. Prices come from ads_funding_packages, matched by balance. Card digits are never shown here. */
private data class CardDesign(val balance: Int, val usage: String, val colors: List<Color>, val border: Color)

private val CARD_DESIGNS = listOf(
    CardDesign(5, "للألعاب ومتاجر Google & Apple", listOf(Color(0xFF022C22), Color(0xFF064E3B)), Color(0xFF34D399)),
    CardDesign(10, "لإعلانات فيسبوك (Add Funds)", listOf(Color(0xFF0F172A), Color(0xFF1E3A8A)), Color(0xFFF59E0B)),
    CardDesign(20, "لـ ChatGPT والذكاء الاصطناعي", listOf(Color(0xFF09090B), Color(0xFF27272A)), Color(0xFFFBBF24)),
    CardDesign(50, "لإعلانات تيك توك وسناب شات", listOf(Color(0xFF1E1B4B), Color(0xFF3B0764)), Color(0xFFF59E0B)),
    CardDesign(100, "للمنصات الرقمية والمشتريات الكبيرة", listOf(Color(0xFF1C1917), Color(0xFF451A03)), Color(0xFFFDE047))
)

private val GoldText = Color(0xFFF5D06F)

@Composable
private fun PrepaidCardCarousel(packages: List<VirtualCardPackage>, onPick: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        CARD_DESIGNS.forEach { design ->
            val price = packages.firstOrNull { it.balanceUsd.toInt() == design.balance }?.priceUsd
            PrepaidCardDesign(design = design, priceUsd = price, onClick = { onPick(design.balance) })
        }
    }
}

@Composable
private fun PrepaidCardDesign(design: CardDesign, priceUsd: Double?, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(300.dp)
            .height(185.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(design.colors))
            .border(1.5.dp, design.border, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(16.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    "♛ NUMBER ONE",
                    color = GoldText,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Surface(shape = RoundedCornerShape(8.dp), color = Color.White.copy(alpha = 0.14f)) {
                    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
                        Text("صالحة لشحنة واحدة", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        Text("PRELOADED CARD", color = GoldText, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 30.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFFFDE68A), Color(0xFFB45309))))
                )
                Spacer(Modifier.width(10.dp))
                Text("))))", color = GoldText, style = MaterialTheme.typography.titleMedium)
            }
            Surface(shape = RoundedCornerShape(12.dp), color = Color.Black.copy(alpha = 0.30f)) {
                Text(
                    design.usage,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    MASK_EMPTY,
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (priceUsd != null) "${fmt(design.balance.toDouble())} USD · ${fmt(priceUsd)} USDT" else tr("غير متاح"),
                    color = GoldText,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun GoldInstructionsBox() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0x1AF59E0B),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                tr("بطاقات NUMBER ONE المشحونة — تعليمات الاستخدام:"),
                color = GoldText,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall
            )
            Text(tr("1. البطاقة مشحونة مسبقاً وصالحة لعملية دفع واحدة (شحنة واحدة) بكامل رصيدها."), style = MaterialTheme.typography.bodySmall)
            Text(tr("2. عند استخدامها في منصات الإعلانات أو الاشتراكات، يُرجى شحن الرصيد المسبق (Add Funds) دفعة واحدة بقيمة البطاقة ثم إزالة البطاقة فوراً بعد إتمام الدفع."), style = MaterialTheme.typography.bodySmall)
            Text(tr("3. لا يُنصح بربط البطاقة كوسيلة دفع تلقائية للفواتير الآجلة لأنها تُغلق تلقائياً بعد الشحنة الواحدة."), style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---------------------------------------------------------------- honest usage guide and countdown

/** Usage guide. It states the facts and the risk. It does not promise acceptance. */
@Composable
private fun FacebookAddFundsGuide() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                tr("دليل شحن رصيد إعلانات فيسبوك:"),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall
            )
            Text(tr("1. افتح مدير الإعلانات (Ads Manager) ثم ادخل إلى الفوترة والمدفوعات (Billing & Payments)."), style = MaterialTheme.typography.bodySmall)
            Text(tr("2. اضغط على إضافة أموال (Add Funds) واكتب مبلغ البطاقة بالضبط."), style = MaterialTheme.typography.bodySmall)
            Text(tr("3. اختر بطاقة ائتمان أو خصم (Credit/Debit Card) وأدخل بيانات البطاقة كما هي."), style = MaterialTheme.typography.bodySmall)
            Text(tr("4. أدخل بيانات الفوترة الحقيقية الخاصة بك. لا تغيّرها ولا تستخدم بيانات غيرك."), style = MaterialTheme.typography.bodySmall)
            Text(tr("5. بعد إتمام الشحن، أزل البطاقة من حسابك الإعلاني."), style = MaterialTheme.typography.bodySmall)
            Text(
                tr("تنبيه: قبول البطاقة يخضع لشروط المنصة ومزوّد البطاقة، ولا نضمن قبول أي عملية. إن رُفضت العملية، تواصل مع الدعم."),
                color = warningColor(),
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                tr("المعالجة قد تستغرق حتى 30 دقيقة من وقت الطلب."),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/** Live countdown from the order's creation time. Uses only the timestamp, never card data. */
@Composable
private fun OrderCountdown(createdAt: String?) {
    val startMillis = remember(createdAt) {
        runCatching { java.time.OffsetDateTime.parse(createdAt).toInstant().toEpochMilli() }.getOrNull()
    } ?: return
    val windowMillis = 30L * 60L * 1000L
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startMillis) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val left = (startMillis + windowMillis - now).coerceAtLeast(0L)
    if (left == 0L) {
        Text(
            tr("تجاوزت المعالجة المدة المتوقعة. تواصل مع الدعم."),
            color = warningColor(),
            style = MaterialTheme.typography.bodySmall
        )
    } else {
        val totalSeconds = left / 1000
        Text(
            tr("الوقت المتوقع المتبقي") + ": " + String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60),
            fontFamily = FontFamily.Monospace,
            color = GoldText,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

// ---------------------------------------------------------------- window security

/** Blocks screenshots and screen recording while this screen is shown. Cleared when it leaves. */
@Composable
private fun SecureWindow() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
