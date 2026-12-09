package com.numberone.numberone.presentation.screens.virtualnumbers

import androidx.compose.ui.draw.clip

import androidx.compose.ui.semantics.Role

import androidx.compose.foundation.clickable

import com.numberone.numberone.core.components.GroupedSurface

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.TelnyxAvailableNumber
import com.numberone.numberone.data.remote.TelnyxClient
import com.numberone.numberone.data.remote.TelnyxUserActivity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private const val TELNYX_NUMBERS_LIMIT = 50
private const val MONTHLY_LOG_TAG = "MonthlyNumbers"

class TelnyxMonthlyState(
    val selectedCountry: MutableState<String>,
    val availableNumbers: MutableState<List<TelnyxAvailableNumber>>,
    val ownedActivity: MutableState<TelnyxUserActivity?>,
    val isLoading: MutableState<Boolean>,
    val errorText: MutableState<String?>,
    val numberToBuy: MutableState<TelnyxAvailableNumber?>,
    val isBuying: MutableState<Boolean>,
    /** Countries that currently have numbers to sell; null while the first stock check runs. */
    val stockedCountries: MutableState<List<String>?> = mutableStateOf(null),
    val refreshKey: MutableState<Int> = mutableStateOf(0)
) {
    internal val cache: MutableMap<String, List<TelnyxAvailableNumber>> = mutableMapOf()
    internal var loadedForKey: Int? = null

    /** Re-checks stock in every country (pull-to-refresh). */
    fun refresh() { refreshKey.value = refreshKey.value + 1 }

    /** Removes a sold number locally so it disappears at once; hides the country if it ran out. */
    internal fun markSold(country: String, phone: String) {
        val left = cache[country].orEmpty().filterNot { it.phoneNumber == phone }
        cache[country] = left
        if (selectedCountry.value == country) availableNumbers.value = left
        if (left.isEmpty()) {
            val stocked = stockedCountries.value.orEmpty().filterNot { it == country }
            stockedCountries.value = stocked
            stocked.firstOrNull()?.let { next ->
                selectedCountry.value = next
                availableNumbers.value = cache[next].orEmpty()
            }
        }
    }
}

private data class TelnyxCountry(
    val code: String,
    val flag: String,
    val name: String
)

private val TelnyxCountries: List<TelnyxCountry> by lazy {
    listOf(
        TelnyxCountry("US", "🇺🇸", "أمريكا"),
        TelnyxCountry("CA", "🇨🇦", "كندا"),
        TelnyxCountry("GB", "🇬🇧", "بريطانيا"),
        TelnyxCountry("AU", "🇦🇺", "أستراليا"),
        TelnyxCountry("NZ", "🇳🇿", "نيوزيلندا"),
        TelnyxCountry("PR", "🇵🇷", "بورتوريكو"),
        TelnyxCountry("SE", "🇸🇪", "السويد"),
        TelnyxCountry("FI", "🇫🇮", "فنلندا"),
        TelnyxCountry("DK", "🇩🇰", "الدنمارك"),
        TelnyxCountry("NO", "🇳🇴", "النرويج"),
        TelnyxCountry("IE", "🇮🇪", "أيرلندا"),
        TelnyxCountry("CL", "🇨🇱", "تشيلي"),
        TelnyxCountry("BR", "🇧🇷", "البرازيل"),
        TelnyxCountry("MX", "🇲🇽", "المكسيك")
    )
}

private fun countryFlag(code: String): String = TelnyxCountries.firstOrNull { it.code == code }?.flag ?: "🌍"

private val GoldBrush: Brush
    get() = Brush.linearGradient(listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep))

@Composable
fun rememberTelnyxMonthlyState(active: Boolean): TelnyxMonthlyState {
    val state = remember {
        TelnyxMonthlyState(
            selectedCountry = mutableStateOf("US"),
            availableNumbers = mutableStateOf(emptyList()),
            ownedActivity = mutableStateOf(null),
            isLoading = mutableStateOf(false),
            errorText = mutableStateOf(null),
            numberToBuy = mutableStateOf(null),
            isBuying = mutableStateOf(false)
        )
    }

    LaunchedEffect(Unit) {
        runCatching { TelnyxClient.getUserActivity() }
            .onSuccess { state.ownedActivity.value = it }
    }

    // One parallel stock check per country; only countries with real numbers are kept.
    LaunchedEffect(active, state.refreshKey.value) {
        if (!active || state.loadedForKey == state.refreshKey.value) return@LaunchedEffect
        state.isLoading.value = true
        state.errorText.value = null
        val results = coroutineScope {
            TelnyxCountries.map { country ->
                async {
                    val numbers = runCatching {
                        TelnyxClient.searchNumbers(
                            cc = country.code,
                            limit = TELNYX_NUMBERS_LIMIT,
                            areaCode = "",
                            contains = "",
                            numberType = ""
                        ).numbers
                    }.onFailure { android.util.Log.w(MONTHLY_LOG_TAG, "stock check failed: ${country.code}", it) }
                        .getOrDefault(emptyList())
                    country.code to numbers
                }
            }.awaitAll()
        }
        state.cache.clear()
        results.forEach { (code, numbers) -> if (numbers.isNotEmpty()) state.cache[code] = numbers }
        val stocked = TelnyxCountries.map { it.code }.filter { state.cache[it].orEmpty().isNotEmpty() }
        state.stockedCountries.value = stocked
        if (state.selectedCountry.value !in stocked) stocked.firstOrNull()?.let { state.selectedCountry.value = it }
        state.availableNumbers.value = state.cache[state.selectedCountry.value].orEmpty()
        state.loadedForKey = state.refreshKey.value
        state.isLoading.value = false
    }

    // Switching country is instant: numbers come from the stock check above.
    LaunchedEffect(state.selectedCountry.value) {
        if (state.stockedCountries.value != null) {
            state.availableNumbers.value = state.cache[state.selectedCountry.value].orEmpty()
        }
    }

    return state
}

/** Two-way switch shown only when the screen is opened without a specific section. */
@Composable
fun TelnyxModeHeader(
    isMonthly: Boolean,
    onSelectMode: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            tr("عالمك الخاص من الأرقام"),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black
        )
        Text(
            tr("رقم يبقى لك، أو رمز يصلك في ثوانٍ. اختر ما يناسب لحظتك."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(5.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(false to tr("تفعيل فوري"), true to tr("رقم خاص شهري")).forEach { (monthlyTab, label) ->
                    val selected = isMonthly == monthlyTab
                    Surface(
                        onClick = { onSelectMode(monthlyTab) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) NumberOneColors.GoldMid else Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp)) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Black,
                                color = if (selected) NumberOneColors.Obsidian else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Premium hero that gives each section its own identity: private monthly number or instant activation. */
@Composable
fun NumbersSectionHero(monthly: Boolean) {
    val badge = if (monthly) tr("حصري • باسمك وحدك") else tr("أسرع من انتظارك")
    val title = if (monthly) tr("رقمك الخاص… هويتك الدولية") else tr("رمزك يصل قبل أن تنتظر")
    val body = if (monthly) {
        tr("رقم دائم لا يشاركك فيه أحد. مكالمات ورسائل بخصوصية تامة، جاهز في لحظات.")
    } else {
        tr("رقم جاهز في ثانية لتفعيل حساباتك بسرية تامة. لم يصل الرمز؟ يعود رصيدك كاملاً.")
    }
    val perks = if (monthly) {
        listOf(tr("خصوصية مطلقة"), tr("تفعيل لحظي"), tr("تجديد مرن"))
    } else {
        listOf(tr("خلال ثوانٍ"), tr("سرية تامة"), tr("استرداد مضمون"))
    }
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, GoldBrush),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(NumberOneColors.GoldMid.copy(alpha = 0.16f), Color.Transparent)))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(modifier = Modifier.size(40.dp).background(GoldBrush, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(if (monthly) Icons.Filled.Star else Icons.Filled.Bolt, null, tint = NumberOneColors.Obsidian, modifier = Modifier.size(22.dp))
                }
                Surface(shape = RoundedCornerShape(50), color = NumberOneColors.GoldMid.copy(alpha = 0.16f)) {
                    Text(
                        badge,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Black,
                        color = NumberOneColors.GoldLight
                    )
                }
            }
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                perks.forEach { perk ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.45f))
                    ) {
                        Text(
                            perk,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = NumberOneColors.GoldLight,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** Never shows raw server text: only a short, friendly reason. */
private fun friendlyPurchaseError(raw: String?): String {
    val r = raw.orEmpty().lowercase()
    return if (r.contains("balance") || r.contains("insufficient") || r.contains("رصيد")) {
        tr("رصيدك لا يكفي لهذه المدة. اشحن محفظتك وامتلك رقمك.")
    } else {
        tr("سبقك أحدهم إلى هذا الرقم أو تعذّر حجزه الآن. اختر رقماً آخر.")
    }
}

@Composable
fun TelnyxPurchaseDialog(
    state: TelnyxMonthlyState,
    onMessage: (String) -> Unit,
    onWalletRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val selectedMonths = remember { mutableIntStateOf(1) }
    val num = state.numberToBuy.value ?: return
    val country = state.selectedCountry.value

    AlertDialog(
        onDismissRequest = { if (!state.isBuying.value) state.numberToBuy.value = null },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text(tr("امتلك هذا الرقم"), fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = NumberOneColors.GoldMid.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, GoldBrush),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(vertical = 20.dp, horizontal = 16.dp).fillMaxWidth()
                    ) {
                        Text(countryFlag(country), style = MaterialTheme.typography.headlineMedium)
                        Text(
                            num.phoneNumber,
                            style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr),
                            fontWeight = FontWeight.Black,
                            color = NumberOneColors.GoldLight
                        )
                        if (num.region.isNotBlank()) {
                            Text(num.region, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (num.monthlyUsdt > 0.0 && num.upfrontUsdt > 0.0) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFFFD54F).copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Color(0xFFFFD54F).copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = Color(0xFFFFD54F),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "${tr("رسم التأسيس والتفعيل")}: ${String.format(java.util.Locale.US, "%.2f", num.upfrontUsdt)} USDT (${tr("يُدفع لمرة واحدة فقط")})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFFD54F)
                        )
                    }
                }
            }
            TelnyxPlanSelector(
                    monthlyPrice = if (num.monthlyUsdt > 0.0) num.monthlyUsdt else num.customerPrice,
                upfrontFee = if (num.monthlyUsdt > 0.0) num.upfrontUsdt else 0.0,
                    selectedMonths = selectedMonths.intValue,
                    onSelect = { selectedMonths.intValue = it },
                    serverTotals = num.planTotals
                )

                Text(
                    (if (num.monthlyUsdt > 0.0 && num.upfrontUsdt > 0.0) "${tr("يشمل رسم تأسيس لمرة واحدة")}: ${String.format(java.util.Locale.US, "%.2f", num.upfrontUsdt)} USDT" else tr("السعر النهائي شامل لضرائب الشبكة دون رسوم تأسيس إضافية.")) + "\n" + tr("مكالمات ورسائل من أي مكان، مسجّل باسمك وحدك."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            val stableOrderKey = remember(num.phoneNumber) { "telnyx-" + UUID.randomUUID().toString() }
            Button(
                enabled = !state.isBuying.value,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.GoldMid, contentColor = NumberOneColors.Obsidian),
                onClick = {
                    state.isBuying.value = true
                    scope.launch {
                        runCatching {
                            TelnyxClient.orderNumber(cc = country, phone = num.phoneNumber, key = stableOrderKey, months = selectedMonths.intValue)
                        }.onSuccess { res ->
                            if (res.ok || !res.phoneNumber.isNullOrBlank()) {
                                state.numberToBuy.value = null
                                state.markSold(country, num.phoneNumber)
                                onWalletRefresh()
                                runCatching { TelnyxClient.getUserActivity() }.onSuccess { state.ownedActivity.value = it }
                                onMessage(tr("مبروك! الرقم أصبح ملكك ومفعّلاً في حسابك."))
                            } else {
                                android.util.Log.w(MONTHLY_LOG_TAG, "order refused: ${res.error}")
                                onMessage(friendlyPurchaseError(res.error))
                            }
                        }.onFailure { err ->
                            android.util.Log.w(MONTHLY_LOG_TAG, "order failed", err)
                            onMessage(friendlyPurchaseError(err.message))
                        }
                        state.isBuying.value = false
                    }
                }
            ) {
                if (state.isBuying.value) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NumberOneColors.Obsidian)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (state.isBuying.value) tr("نحجز رقمك…") else tr("تأكيد الامتلاك"), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !state.isBuying.value, onClick = { state.numberToBuy.value = null }) {
                Text(tr("ليس الآن"))
            }
        }
    )
}

private data class TelnyxPlan(val months: Int, val discountPercent: Int, val title: String, val isBest: Boolean = false)

private val TelnyxPlans = listOf(
    TelnyxPlan(1, 0, "شهر واحد"),
    TelnyxPlan(3, 10, "3 أشهر"),
    TelnyxPlan(6, 15, "6 أشهر"),
    TelnyxPlan(12, 20, "سنة كاملة", isBest = true)
)

/** Plan picker: prices before/after the automatic discount, savings in USDT, and a highlighted best-value plan. */
@Composable
fun TelnyxPlanSelector(
    monthlyPrice: Double,
    upfrontFee: Double = 0.0,
    selectedMonths: Int,
    onSelect: (Int) -> Unit,
    serverTotals: Map<String, Double> = emptyMap()
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            tr("اختر مدة التملّك"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Black,
            color = NumberOneColors.GoldLight,
            maxLines = 1,
            softWrap = false
        )
        TelnyxPlans.forEach { plan ->
            val active = plan.months == selectedMonths
            val serverAfter = serverTotals[plan.months.toString()]
            val after = serverAfter ?: (upfrontFee + (monthlyPrice * plan.months * (1 - plan.discountPercent / 100.0)))
        val before = upfrontFee + (monthlyPrice * plan.months)
        val savings = before - after
            val border = when {
                plan.isBest -> Brush.horizontalGradient(listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid))
                active -> Brush.horizontalGradient(listOf(NumberOneColors.GoldMid, NumberOneColors.GoldMid))
                else -> Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.outlineVariant, MaterialTheme.colorScheme.outlineVariant))
            }
            Surface(
                onClick = { onSelect(plan.months) },
                shape = RoundedCornerShape(18.dp),
                color = if (active) NumberOneColors.GoldMid.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(if (active || plan.isBest) 2.dp else 1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    if (plan.isBest) {
                        Surface(color = NumberOneColors.GoldMid, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                tr("الأكثر توفيراً • القيمة الملكية"),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Black,
                                color = Color.Black,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.padding(14.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (active) NumberOneColors.GoldMid else Color.Transparent,
                            border = BorderStroke(2.dp, NumberOneColors.GoldMid),
                            modifier = Modifier.size(20.dp)
                        ) {}
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    tr(plan.title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (plan.discountPercent > 0) DiscountChip(plan.discountPercent)
                            }
                            if (plan.discountPercent > 0) {
                                Text(
                                    "${tr("وفّرت")} ${String.format(Locale.US, "%.2f USDT", savings)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NumberOneColors.GoldLight,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    String.format(Locale.US, "%.2f USDT", before),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textDecoration = TextDecoration.LineThrough,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                String.format(Locale.US, "%.2f USDT", after),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Black,
                                color = NumberOneColors.GoldMid,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                String.format(Locale.US, "%.2f USDT / شهر", after / plan.months),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscountChip(percent: Int) {
    Surface(shape = RoundedCornerShape(8.dp), color = NumberOneColors.GoldMid.copy(alpha = 0.2f)) {
        Text(
            "${tr("خصم")} $percent%",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Black,
            color = NumberOneColors.GoldLight,
            maxLines = 1,
            softWrap = false
        )
    }
}

fun LazyListScope.telnyxMonthlyItems(
    state: TelnyxMonthlyState,
    @Suppress("UNUSED_PARAMETER") onMessage: (String) -> Unit
) {
    val stocked = state.stockedCountries.value
    val visibleCountries = TelnyxCountries.filter { stocked.orEmpty().contains(it.code) }

    // ---------- الوجهات المتاحة فقط (الدول ذات المخزون) ----------
    if (visibleCountries.isNotEmpty()) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.width(4.dp).height(18.dp).background(NumberOneColors.GoldMid, RoundedCornerShape(2.dp)))
                    Spacer(Modifier.width(8.dp))
                    Text(tr("اختر وجهتك"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black, color = NumberOneColors.GoldLight)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
                    items(visibleCountries, key = { it.code }) { country ->
                        val active = state.selectedCountry.value == country.code
                        Surface(
                            onClick = { state.selectedCountry.value = country.code },
                            shape = RoundedCornerShape(20.dp),
                            color = if (active) NumberOneColors.GoldMid else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            border = BorderStroke(1.dp, if (active) NumberOneColors.GoldLight else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                            ) {
                                Text(country.flag, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    tr(country.name),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (active) FontWeight.Black else FontWeight.SemiBold,
                                    color = if (active) NumberOneColors.Obsidian else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- الحالات: تحميل / نفاد مؤقت / الأرقام ----------
    when {
        state.isLoading.value || stocked == null -> item {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp)
            ) {
                CircularProgressIndicator(color = NumberOneColors.GoldMid)
                Text(tr("ننتقي لك أرقاماً مميزة…"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        stocked.isEmpty() || state.availableNumbers.value.isEmpty() -> item {
            NOCard {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                ) {
                    Text("✨", style = MaterialTheme.typography.headlineMedium)
                    Text(tr("الأرقام الحصرية نفدت مؤقتاً"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                    Text(
                        tr("نجهّز لك دفعة جديدة الآن. اسحب الشاشة للتحديث بعد قليل."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        else -> {
            val flag = countryFlag(state.selectedCountry.value)
            val numbers = state.availableNumbers.value
            item {
                GroupedSurface {
                    numbers.forEachIndexed { index, itemNum ->
                        NumberBankRow(number = itemNum, flag = flag, onBuy = { state.numberToBuy.value = itemNum })
                        if (index < numbers.lastIndex) HorizontalDivider(
                            modifier = Modifier.padding(start = 56.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }
        }
    }
}

/**
 * One number as a horizontal banking row: flag, then the number and its price in the middle,
 * then a compact gold "امتلك" pill at the end. Rows live inside a shared [GroupedSurface].
 */
@Composable
private fun NumberBankRow(number: TelnyxAvailableNumber, flag: String, onBuy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) {
            Text(flag, style = MaterialTheme.typography.titleMedium)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = number.phoneNumber,
                style = MaterialTheme.typography.titleMedium.copy(
                    textDirection = TextDirection.Ltr,
                    letterSpacing = 0.5.sp
                ),
                fontWeight = FontWeight.Bold,
                color = NumberOneColors.GoldLight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                buildString {
                    if (number.region.isNotBlank()) append(number.region).append("  •  ")
                    append(String.format(Locale.US, "%.2f USDT / ", number.customerPrice)).append(tr("شهر"))
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(GoldBrush)
                .clickable(role = Role.Button, onClick = onBuy)
                .padding(horizontal = 16.dp, vertical = 9.dp)
        ) {
            Text(
                tr("امتلك"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Black,
                color = NumberOneColors.Obsidian
            )
        }
    }
}


