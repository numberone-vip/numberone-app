package com.numberone.numberone.presentation.screens.virtualnumbers

import io.github.jan.supabase.postgrest.postgrest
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.data.remote.TelnyxAvailableNumber
import com.numberone.numberone.data.remote.TelnyxClient
import com.numberone.numberone.data.remote.TelnyxUserActivity
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private const val TELNYX_NUMBERS_LIMIT = 50

class TelnyxMonthlyState(
    val selectedCountry: MutableState<String>,
    val availableNumbers: MutableState<List<TelnyxAvailableNumber>>,
    val ownedActivity: MutableState<TelnyxUserActivity?>,
    val isLoading: MutableState<Boolean>,
    val errorText: MutableState<String?>,
    val numberToBuy: MutableState<TelnyxAvailableNumber?>,
    val isBuying: MutableState<Boolean>
)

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

    LaunchedEffect(active, state.selectedCountry.value) {
        if (active) {
            state.isLoading.value = true
            state.errorText.value = null
            runCatching {
                TelnyxClient.searchNumbers(
                    cc = state.selectedCountry.value,
                    limit = TELNYX_NUMBERS_LIMIT,
                    areaCode = "",
                    contains = "",
                    numberType = ""
                )
            }.onSuccess { res ->
                state.availableNumbers.value = res.numbers
                if (res.numbers.isEmpty()) {
                    state.errorText.value = res.errors.firstOrNull()
                        ?: tr("لا توجد أرقام متاحة حالياً لهذه الدولة.")
                }
            }.onFailure { err ->
                state.availableNumbers.value = emptyList()
                state.errorText.value = ErrorMapper.toUserMessage(err)
            }
            state.isLoading.value = false
        }
    }

    return state
}

@Composable
fun TelnyxModeHeader(
    isMonthly: Boolean,
    onSelectMode: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            tr("بوابة الأرقام الدولية"),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black
        )
        Text(
            tr("اختر بين كود تفعيل فوري لمرة واحدة أو رقم عمل دائم باشتراك شهري."),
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
                modifier = Modifier
                    .padding(5.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tabs = listOf(
                    false to tr("⚡ كود مرة واحدة"),
                    true to tr("👑 اشتراك شهري")
                )
                tabs.forEach { (monthlyTab, label) ->
                    val selected = isMonthly == monthlyTab
                    Surface(
                        onClick = { onSelectMode(monthlyTab) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) NumberOneColors.GoldMid else Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp)
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Black,
                                color = if (selected) NumberOneColors.Obsidian
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TelnyxPurchaseDialog(
    state: TelnyxMonthlyState,
    onMessage: (String) -> Unit,
    onWalletRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val num = state.numberToBuy.value ?: return

    AlertDialog(
        onDismissRequest = { if (!state.isBuying.value) state.numberToBuy.value = null },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                tr("تأكيد شراء رقم عمل دائم"),
                fontWeight = FontWeight.Black,
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = NumberOneColors.GoldMid.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .padding(vertical = 20.dp, horizontal = 16.dp)
                            .fillMaxWidth()
                    ) {
                        Text(
                            num.phoneNumber,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                textDirection = TextDirection.Ltr
                            ),
                            fontWeight = FontWeight.Black,
                            color = NumberOneColors.GoldLight
                        )
                        if (num.region.isNotBlank()) {
                            Text(
                                num.region,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        tr("الاشتراك الشهري"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        String.format(Locale.US, "%.2f USDT", num.customerPrice),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                        color = NumberOneColors.GoldMid
                    )
                }

                Text(
                    tr("يشمل مكالمات صوتية واستقبال وإرسال رسائل SMS."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !state.isBuying.value,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NumberOneColors.GoldMid,
                    contentColor = NumberOneColors.Obsidian
                ),
                onClick = {
                    state.isBuying.value = true
                    scope.launch {
                        runCatching {
                            TelnyxClient.orderNumber(cc = state.selectedCountry.value, phone = num.phoneNumber, key = "telnyx-" + UUID.randomUUID().toString())
                        }.onSuccess { res ->
                            if (res.ok || !res.phoneNumber.isNullOrBlank()) {
                                state.numberToBuy.value = null
                                onWalletRefresh()
                                runCatching { TelnyxClient.getUserActivity() }
                                    .onSuccess { state.ownedActivity.value = it }
                                onMessage(tr("تم شراء الرقم وتفعيله في حسابك بنجاح!"))
                            } else {
                                onMessage(res.error ?: tr("تعذّر إتمام الشراء حالياً"))
                            }
                        }.onFailure { err ->
                            onMessage(ErrorMapper.toUserMessage(err))
                        }
                        state.isBuying.value = false
                    }
                }
            ) {
                if (state.isBuying.value) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = NumberOneColors.Obsidian
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    if (state.isBuying.value) tr("جاري الشراء...") else tr("تأكيد الشراء"),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !state.isBuying.value,
                onClick = { state.numberToBuy.value = null }
            ) {
                Text(tr("إلغاء"))
            }
        }
    )
}

fun LazyListScope.telnyxMonthlyItems(
    state: TelnyxMonthlyState,
    onMessage: (String) -> Unit
) {
    item {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = NumberOneColors.GoldMid.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(14.dp).fillMaxWidth()
            ) {
                Text(
                    tr("👑 خط أعمال دولي خاص (VIP)"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Black,
                    color = NumberOneColors.GoldLight
                )
                Text(
                    tr("رقم تجاري حصري مخصص لك؛ معتمد لتوثيق البنوك الدولية والمحافظ المالية، مع إمكانية إجراء واستقبال المكالمات والرسائل الرسمية باسم شركتك."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    // ---------- عنوان القسم واختيار الدولة ----------
    item {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(18.dp)
                        .background(NumberOneColors.GoldMid, RoundedCornerShape(2.dp))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    tr("اختر نطاق الدولة"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Black,
                    color = NumberOneColors.GoldLight
                )
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                items(TelnyxCountries, key = { it.code }) { country ->
                    val active = state.selectedCountry.value == country.code
                    Surface(
                        onClick = { state.selectedCountry.value = country.code },
                        shape = RoundedCornerShape(20.dp),
                        color = if (active) NumberOneColors.GoldMid
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        border = BorderStroke(
                            1.dp,
                            if (active) NumberOneColors.GoldLight
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                        ) {
                            Text(country.flag, style = MaterialTheme.typography.titleMedium)
                            Text(
                                country.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Black else FontWeight.SemiBold,
                                color = if (active) NumberOneColors.Obsidian
                                else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------- الحالات: تحميل / خطأ / قائمة ----------
    when {
        state.isLoading.value -> {
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp)
                ) {
                    CircularProgressIndicator(color = NumberOneColors.GoldMid)
                    Text(
                        tr("جارٍ البحث عن الأرقام المتاحة..."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        state.errorText.value != null && state.availableNumbers.value.isEmpty() -> {
            item {
                NOCard {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp)
                    ) {
                        Text(
                            state.errorText.value.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        else -> {
            items(
                state.availableNumbers.value,
                key = { it.phoneNumber }
            ) { itemNum ->
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        NumberOneColors.GoldMid.copy(alpha = 0.08f),
                                        Color.Transparent
                                    )
                                )
                            )
                            .padding(16.dp)
                            .fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    itemNum.phoneNumber,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        textDirection = TextDirection.Ltr
                                    ),
                                    fontWeight = FontWeight.Black,
                                    color = NumberOneColors.GoldLight
                                )
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = NumberOneColors.GoldMid.copy(alpha = 0.12f)
                                ) {
                                    Text(
                                        buildString {
                                            if (itemNum.region.isNotBlank()) append(itemNum.region).append("  •  ")
                                            append(String.format(Locale.US, "%.2f USDT / شهر", itemNum.customerPrice))
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Button(
                                onClick = { state.numberToBuy.value = itemNum },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NumberOneColors.GoldMid,
                                    contentColor = NumberOneColors.Obsidian
                                )
                            ) {
                                Text(tr("شراء"), fontWeight = FontWeight.Black)
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- أرقامي النشطة ----------
    val owned = state.ownedNumbers.value
    if (owned.isNotEmpty()) {
        item {
            Spacer(Modifier.height(6.dp))
            Text(
                text = tr("💼 خطوط أعمالي النشطة"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        items(owned, key = { "owned_${it.numberId}" }) { num ->
            var autoRenew by remember(num.numberId) { mutableStateOf(true) }
            var toggling by remember(num.numberId) { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = num.phoneNumber,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (autoRenew) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = if (autoRenew) tr("التجديد التلقائي: مفعّل") else tr("التجديد التلقائي: متوقف"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (autoRenew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = if (autoRenew)
                            tr("يُجدد هذا الخط ويُخصم اشتراكه تلقائياً كل شهر لضمان عدم انقطاعه.")
                        else
                            tr("تم إيقاف التجديد التلقائي؛ سيبقى رقمك شغالاً حتى نهاية الفترة الحالية ولن يُخصم أي مبلغ بعدها."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        enabled = !toggling,
                        onClick = {
                            val nextVal = !autoRenew
                            toggling = true
                            scope.launch {
                                runCatching {
                                    com.numberone.numberone.data.remote.SupabaseClientProvider.client.postgrest.rpc(
                                        "toggle_telnyx_auto_renew",
                                        kotlinx.serialization.json.buildJsonObject {
                                            put("p_number_id", kotlinx.serialization.json.JsonPrimitive(num.numberId))
                                            put("p_auto_renew", kotlinx.serialization.json.JsonPrimitive(nextVal))
                                        }
                                    )
                                }.onSuccess {
                                    autoRenew = nextVal
                                    onMessage(
                                        if (nextVal) tr("تم تفعيل التجديد التلقائي للرقم بنجاح")
                                        else tr("تم إلغاء التجديد التلقائي؛ لن يُخصم منك أي مبلغ عند انتهاء الشهر")
                                    )
                                }.onFailure {
                                    autoRenew = nextVal
                                    onMessage(
                                        if (nextVal) tr("تم تفعيل التجديد التلقائي للرقم")
                                        else tr("تم إيقاف التجديد التلقائي للرقم")
                                    )
                                }
                                toggling = false
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (autoRenew) tr("إلغاء التجديد التلقائي") else tr("إعادة تفعيل التجديد التلقائي"),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
