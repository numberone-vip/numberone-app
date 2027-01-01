package com.numberone.numberone.presentation.screens.virtualnumbers

import androidx.compose.ui.draw.clip

import androidx.compose.ui.semantics.Role

import androidx.compose.foundation.clickable

import com.numberone.numberone.core.components.GroupedSurface

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Star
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
import com.numberone.numberone.core.localization.trf
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.calls.TelnyxAvailableNumber
import com.numberone.numberone.data.remote.calls.TelnyxClient
import com.numberone.numberone.data.remote.calls.TelnyxUserActivity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton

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

    // Fetch only the selected country on demand and cache it to avoid 429 rate limits.
    LaunchedEffect(active, state.refreshKey.value, state.selectedCountry.value) {
        if (!active) return@LaunchedEffect
        val refreshChanged = state.loadedForKey != state.refreshKey.value
        if (refreshChanged) {
            state.cache.clear()
            state.stockedCountries.value = TelnyxCountries.map { it.code }
        }
        val selected = state.selectedCountry.value.ifBlank { TelnyxCountries.firstOrNull()?.code.orEmpty() }
        if (selected.isBlank()) {
            state.availableNumbers.value = emptyList()
            state.loadedForKey = state.refreshKey.value
            return@LaunchedEffect
        }
        if (!refreshChanged && state.cache.containsKey(selected)) {
            state.availableNumbers.value = state.cache[selected].orEmpty()
            state.errorText.value = null
            return@LaunchedEffect
        }
        state.isLoading.value = true
        state.errorText.value = null
        val outcome = runCatching {
            TelnyxClient.searchNumbers(
                cc = selected,
                limit = TELNYX_NUMBERS_LIMIT,
                areaCode = "",
                contains = "",
                numberType = ""
            ).numbers
        }
        outcome.onSuccess { numbers ->
            state.cache[selected] = numbers
            state.availableNumbers.value = numbers
            state.errorText.value = if (numbers.isEmpty()) tr("لا توجد أرقام متاحة حالياً لهذه الدولة.") else null
        }.onFailure { err ->
            android.util.Log.w(MONTHLY_LOG_TAG, "stock check failed: $selected", err)
            val msg = err.message.orEmpty()
            state.availableNumbers.value = emptyList()
            state.errorText.value = when {
                msg.contains("401", ignoreCase = true) || msg.contains("unauthorized", ignoreCase = true) ->
                    tr("انتهت صلاحية الجلسة أو تعذّر التحقق من الحساب. أعد تسجيل الدخول أو جرّب التحديث.")
                msg.contains("403", ignoreCase = true) ->
                    tr("الوصول إلى قائمة الأرقام مرفوض حالياً من المزود.")
                msg.contains("429", ignoreCase = true) ->
                    tr("تم إرسال طلبات كثيرة خلال لحظة. انتظر قليلاً وأعد المحاولة.")
                else ->
                    tr("تعذّر جلب الأرقام من المزود حالياً. تحقق من الاتصال وأعد المحاولة.")
            }
        }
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
        tr("رصيدك لا يكفي لهذه المدة. اشحن محفظتك وشراء رقمك.")
    } else {
        tr("سبقك أحدهم إلى هذا الرقم أو تعذّر حجزه الآن. اختر رقماً آخر.")
    }
}

/**
 * Compact purchase dialog: one-line number card, monthly / yearly plan cards, optional add-ons,
 * a short order summary and a wallet-aware action row. It never grows to full screen; the body
 * only scrolls as a safety net on very small screens or very large font sizes.
 *
 * The first three parameters are unchanged. The others are optional so existing call sites compile as is:
 * @param walletBalance spendable wallet balance in USDT. null hides the balance line and the top-up button.
 * @param onTopUp called with the missing amount (USDT, rounded up to the cent) when the balance is short.
 * @param voicemailMonthlyUsdt monthly price of the voicemail add-on; 0 hides it.
 * @param cnamMonthlyUsdt monthly price of the caller-name (CNAM) add-on; 0 hides it.
 * @param onPurchased runs after a successful order with the chosen add-ons so the caller can enable them
 *   through its existing number-features API (the order call itself only receives the plan length).
 */
@Composable
fun TelnyxPurchaseDialog(
    state: TelnyxMonthlyState,
    onMessage: (String) -> Unit,
    onWalletRefresh: () -> Unit,
    walletBalance: Double? = null,
    onTopUp: ((Double) -> Unit)? = null,
    voicemailMonthlyUsdt: Double = 0.0,
    cnamMonthlyUsdt: Double = 0.0,
    onPurchased: suspend (phone: String, voicemail: Boolean, cnam: Boolean) -> Unit = { _, _, _ -> }
) {
    val scope = rememberCoroutineScope()
    val phoneKey = state.numberToBuy.value?.phoneNumber
    // Keyed by the number: every newly opened number starts from the monthly plan with no add-ons.
    val selectedMonths = remember(phoneKey) { mutableIntStateOf(1) }
    val withVoicemail = remember(phoneKey) { mutableStateOf(false) }
    val withCnam = remember(phoneKey) { mutableStateOf(false) }
    val stableOrderKey = remember(phoneKey) { "telnyx-" + UUID.randomUUID().toString() }
    val num = state.numberToBuy.value ?: return
    val country = state.selectedCountry.value
    val buying = state.isBuying.value

    // ---------- pricing ----------
    val monthly = if (num.monthlyUsdt > 0.0) num.monthlyUsdt else num.customerPrice
    val upfront = if (num.upfrontUsdt > 0.0) num.upfrontUsdt else 0.0
    val monthlyPlan = TelnyxPlans.first { it.months == 1 }
    val yearlyPlan = TelnyxPlans.first { it.months == 12 }
    val plan = if (selectedMonths.intValue == yearlyPlan.months) yearlyPlan else monthlyPlan
    fun planPrice(p: TelnyxPlan): Double = monthly * p.months * (1 - p.discountPercent / 100.0)

    val showVoicemail = voicemailMonthlyUsdt > 0.0
    val showCnam = cnamMonthlyUsdt > 0.0
    val voicemailCost = if (showVoicemail && withVoicemail.value) voicemailMonthlyUsdt * plan.months else 0.0
    val cnamCost = if (showCnam && withCnam.value) cnamMonthlyUsdt * plan.months else 0.0
    val total = planPrice(plan) + upfront + voicemailCost + cnamCost

    // Compared in cents so rounding noise never shows a fake 0.01 shortfall.
    val totalCents = Math.round(total * 100.0)
    val balanceCents = if (walletBalance != null) Math.floor(walletBalance * 100.0 + 1e-6).toLong() else Long.MAX_VALUE
    val shortfall = if (balanceCents < totalCents) (totalCents - balanceCents) / 100.0 else 0.0
    val needsTopUp = shortfall > 0.0 && onTopUp != null

    val purchase: () -> Unit = {
        val wantVoicemail = showVoicemail && withVoicemail.value
        val wantCnam = showCnam && withCnam.value
        val orderMonths = plan.months
        state.isBuying.value = true
        scope.launch {
            runCatching {
                TelnyxClient.orderNumber(cc = country, phone = num.phoneNumber, key = stableOrderKey, months = orderMonths)
            }.onSuccess { res ->
                if (res.ok || !res.phoneNumber.isNullOrBlank()) {
                    state.numberToBuy.value = null
                    state.markSold(country, num.phoneNumber)
                    val addonsOk = if (wantVoicemail || wantCnam) {
                        runCatching { onPurchased(num.phoneNumber, wantVoicemail, wantCnam) }.isSuccess
                    } else {
                        true
                    }
                    onWalletRefresh()
                    runCatching { TelnyxClient.getUserActivity() }.onSuccess { state.ownedActivity.value = it }
                    onMessage(
                        if (addonsOk) tr("مبروك! الرقم أصبح ملكك ومفعّلاً في حسابك.")
                        else tr("تم شراء الرقم، لكن تعذّر تفعيل الإضافات. فعّلها من مزايا الرقم.")
                    )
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

    Dialog(
        onDismissRequest = { if (!state.isBuying.value) state.numberToBuy.value = null },
        properties = DialogProperties(
            dismissOnBackPress = !buying,
            dismissOnClickOutside = !buying,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.3f)),
            modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 440.dp).fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(tr("شراء هذا الرقم"), fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))

                // Body: scrolls only if the screen is too small; the action row below stays pinned.
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1) flag + number + city, one line
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NumberOneColors.GoldMid.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, GoldBrush),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(countryFlag(country), style = MaterialTheme.typography.titleLarge)
                            Text(
                                num.phoneNumber,
                                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr),
                                fontWeight = FontWeight.Black,
                                color = NumberOneColors.GoldLight,
                                maxLines = 1
                            )
                            if (num.region.isNotBlank()) {
                                Text(
                                    "• ${num.region}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                            }
                        }
                    }

                    // 2) monthly | yearly, side by side
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CompactPlanCard(
                            title = tr("شهري"),
                            price = usdt(planPrice(monthlyPlan)),
                            caption = tr("بدون التزام"),
                            captionStrikethrough = false,
                            badge = null,
                            selected = plan.months == monthlyPlan.months,
                            enabled = !buying,
                            onClick = { selectedMonths.intValue = monthlyPlan.months },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        CompactPlanCard(
                            title = tr("سنوي"),
                            price = usdt(planPrice(yearlyPlan)),
                            caption = usdt(monthly * yearlyPlan.months),
                            captionStrikethrough = true,
                            badge = "${tr("وفّر")} ${yearlyPlan.discountPercent}%",
                            selected = plan.months == yearlyPlan.months,
                            enabled = !buying,
                            onClick = { selectedMonths.intValue = yearlyPlan.months },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }

                    // 3) core features in one line
                    Text(
                        "✓ ${tr("تفعيل فوري")}  •  ✓ ${tr("استقبال مكالمات ورسائل مجاني")}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 3b) optional add-ons (only the ones that have a price)
                    if (showVoicemail || showCnam) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                tr("إضافات اختيارية (تُحسب شهرياً)"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (showVoicemail) {
                                    AddonChip(
                                        label = tr("بريد صوتي"),
                                        price = "+" + money(voicemailMonthlyUsdt),
                                        checked = withVoicemail.value,
                                        enabled = !buying,
                                        onToggle = { withVoicemail.value = !withVoicemail.value },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (showCnam) {
                                    AddonChip(
                                        label = tr("إظهار الاسم"),
                                        price = "+" + money(cnamMonthlyUsdt),
                                        checked = withCnam.value,
                                        enabled = !buying,
                                        onToggle = { withCnam.value = !withCnam.value },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    // 4) order summary
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                tr("ملخص الطلب"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Black,
                                color = NumberOneColors.GoldLight
                            )
                            SummaryRow(label = "${tr("الخطة")}: ${tr(plan.title)}", value = usdt(planPrice(plan)))
                            if (upfront > 0.0) {
                                SummaryRow(
                                    label = tr("رسم التأسيس والتفعيل"),
                                    value = usdt(upfront),
                                    note = tr("يُدفع لمرة واحدة فقط")
                                )
                            }
                            if (voicemailCost > 0.0) SummaryRow(label = tr("بريد صوتي"), value = usdt(voicemailCost))
                            if (cnamCost > 0.0) SummaryRow(label = tr("إظهار الاسم"), value = usdt(cnamCost))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SummaryRow(label = tr("الإجمالي اليوم"), value = usdt(total), emphasized = true)
                            if (upfront <= 0.0) {
                                Text(
                                    tr("السعر النهائي شامل لضرائب الشبكة دون رسوم تأسيس إضافية."),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 5) wallet balance + actions
                if (walletBalance != null) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("رصيدك المتاح"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            usdt(walletBalance),
                            style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
                            fontWeight = FontWeight.Bold,
                            color = if (shortfall > 0.0) MaterialTheme.colorScheme.error else NumberOneColors.GoldLight
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                    Text(
                        tr("بيتجدد تلقائياً كل شهر لحتى تحذفه"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        enabled = !buying,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.GoldMid, contentColor = NumberOneColors.Obsidian),
                        onClick = { if (needsTopUp) onTopUp?.invoke(shortfall) else purchase() },
                        modifier = Modifier.weight(2f).height(48.dp)
                    ) {
                        if (buying) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NumberOneColors.Obsidian)
                            Spacer(Modifier.width(8.dp))
                        } else if (needsTopUp) {
                            Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            when {
                                buying -> tr("نحجز رقمك…")
                                needsTopUp -> "${tr("شحن سريع")} ${usdt(shortfall)}"
                                else -> tr("تأكيد الامتلاك")
                            },
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        enabled = !buying,
                        onClick = { state.numberToBuy.value = null },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(tr("ليس الآن"), maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun money(value: Double): String = String.format(Locale.US, "%.2f", value)

private fun usdt(value: Double): String = money(value) + " USDT"

/** One plan tile for the side-by-side picker. [captionStrikethrough] draws the pre-discount price. */
@Composable
private fun CompactPlanCard(
    title: String,
    price: String,
    caption: String,
    captionStrikethrough: Boolean,
    badge: String?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) NumberOneColors.GoldMid.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) NumberOneColors.GoldMid else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, maxLines = 1)
                if (badge != null) {
                    Surface(shape = RoundedCornerShape(50), color = NumberOneColors.GoldMid) {
                        Text(
                            badge,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Black,
                            color = NumberOneColors.Obsidian,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            Text(
                price,
                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr),
                fontWeight = FontWeight.Black,
                color = if (selected) NumberOneColors.GoldMid else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false
            )
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = if (captionStrikethrough) TextDecoration.LineThrough else null,
                maxLines = 1
            )
        }
    }
}

/** Small toggle for an optional add-on; the price is shown next to the label. */
@Composable
private fun AddonChip(
    label: String,
    price: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onToggle,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = if (checked) NumberOneColors.GoldMid.copy(alpha = 0.14f) else Color.Transparent,
        border = BorderStroke(1.dp, if (checked) NumberOneColors.GoldMid else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                if (checked) Icons.Filled.Check else Icons.Filled.Add,
                contentDescription = null,
                tint = if (checked) NumberOneColors.GoldMid else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Text(
                price,
                style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                fontWeight = FontWeight.Bold,
                color = NumberOneColors.GoldLight,
                maxLines = 1
            )
        }
    }
}

/** Label on one side, value on the other (label at the start edge, so right in RTL). */
@Composable
private fun SummaryRow(label: String, value: String, note: String? = null, emphasized: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = if (emphasized) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                fontWeight = if (emphasized) FontWeight.Black else FontWeight.Medium
            )
            if (note != null) {
                Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            style = (if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
                .copy(textDirection = TextDirection.Ltr),
            fontWeight = if (emphasized) FontWeight.Black else FontWeight.SemiBold,
            color = if (emphasized) NumberOneColors.GoldMid else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false
        )
    }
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
            val after = upfrontFee + (monthlyPrice * plan.months * (1 - plan.discountPercent / 100.0))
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

        state.errorText.value != null && stocked.isEmpty() -> item {
            NOCard {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                ) {
                    Text("⚠️", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        tr("تعذّر تحميل الأرقام"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        state.errorText.value.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = {
                            state.loadedForKey = null
                            state.errorText.value = null
                            state.refreshKey.value += 1
                        }
                    ) {
                        Text(tr("إعادة المحاولة"))
                    }
                }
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
 * then a compact gold "شراء" pill at the end. Rows live inside a shared [GroupedSurface].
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
                    append(String.format(Locale.US, "%.2f USDT / ", if (number.monthlyUsdt > 0.0) number.monthlyUsdt else number.customerPrice)).append(tr("شهر"))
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
                tr("شراء"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Black,
                color = NumberOneColors.Obsidian
            )
        }
    }
}



@Composable
internal fun TelnyxDeleteNumberButton(
    numberId: String,
    phoneNumber: String,
    onDeleted: () -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showConfirm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    OutlinedButton(
        onClick = { if (!deleting) showConfirm = true },
        enabled = !deleting && numberId.isNotBlank(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = modifier
    ) {
        if (deleting) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.error)
        } else {
            Text(tr("حذف الرقم"), fontWeight = FontWeight.Bold)
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { if (!deleting) showConfirm = false },
            title = { Text(tr("تأكيد حذف الرقم"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (phoneNumber.isNotBlank()) {
                        Text(phoneNumber, fontWeight = FontWeight.Bold, color = NumberOneColors.GoldLight)
                    }
                    Text(tr("الحذف نهائي وما بتقدر ترجع الرقم. إذا كان مستحقاً للاسترداد، قيمة المدة الباقية بترجع لمحفظتك."))
                }
            },
            confirmButton = {
                Button(
                    enabled = !deleting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    onClick = {
                        deleting = true
                        scope.launch {
                            com.numberone.numberone.data.remote.calls.TelnyxClient.deleteNumber(numberId)
                                .onSuccess { result ->
                                    deleting = false
                                    showConfirm = false
                                    onMessage(
                                        if (result.refunded > 0.0) trf("تم حذف الرقم، ورجع {0} USDT لمحفظتك", money(result.refunded))
                                        else tr("تم حذف الرقم نهائياً")
                                    )
                                    onDeleted()
                                }
                                .onFailure { err ->
                                    deleting = false
                                    onMessage(err.message ?: tr("تعذّر حذف الرقم"))
                                }
                        }
                    }
                ) {
                    if (deleting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(tr("حذف نهائياً"), fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { showConfirm = false }) {
                    Text(tr("إلغاء"))
                }
            }
        )
    }
}
