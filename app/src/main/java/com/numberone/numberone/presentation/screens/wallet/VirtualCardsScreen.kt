package com.numberone.numberone.presentation.screens.wallet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.SupabaseClientProvider
import com.numberone.numberone.presentation.components.*
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class VirtualCardTierDto(
    val id: String = "",
    @SerialName("card_balance_usd") val cardBalanceUsd: Double = 0.0,
    @SerialName("price_usd") val priceUsd: Double = 0.0,
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
data class VirtualCardOrderDto(
    val id: String = "",
    @SerialName("card_tier") val cardTier: String = "",
    @SerialName("card_balance_usd") val cardBalanceUsd: Double = 0.0,
    @SerialName("price_paid_usd") val pricePaidUsd: Double = 0.0,
    @SerialName("holder_name") val holderName: String? = null,
    val status: String = "pending",
    @SerialName("card_number") val cardNumber: String? = null,
    @SerialName("expiry_date") val expiryDate: String? = null,
    @SerialName("card_pin_or_code") val cardPinOrCode: String? = null,
    @SerialName("admin_note") val adminNote: String? = null
)

@Composable
fun VirtualCardsScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val gold = Color(0xFFD4AF37)
    val cardDark = Color(0xFF141418)

    var tiers by remember { mutableStateOf<List<VirtualCardTierDto>>(emptyList()) }
    var selectedTier by remember { mutableStateOf<VirtualCardTierDto?>(null) }
    var holderName by remember { mutableStateOf("") }
    var orders by remember { mutableStateOf<List<VirtualCardOrderDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var submitting by remember { mutableStateOf(false) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    suspend fun loadData() {
        loading = true
        runCatching {
            val client = SupabaseClientProvider.client
            val fetched = client.postgrest["virtual_card_tiers"]
                .select { filter { eq("is_active", true) }; order("card_balance_usd", Order.ASCENDING) }
                .decodeList<VirtualCardTierDto>()
            tiers = fetched.ifEmpty {
                listOf(
                    VirtualCardTierDto("card_10", 10.0, 14.0, true),
                    VirtualCardTierDto("card_25", 25.0, 31.0, true),
                    VirtualCardTierDto("card_50", 50.0, 59.0, true)
                )
            }
            if (selectedTier == null) selectedTier = tiers.firstOrNull()
            orders = client.postgrest["virtual_card_orders"]
                .select { order("created_at", Order.DESCENDING) }
                .decodeList<VirtualCardOrderDto>()
        }
        loading = false
    }

    LaunchedEffect(Unit) { loadData() }

    NOScaffold(title = tr("البطاقات الافتراضية"), onBack = onBack) {
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                NOCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CreditCard, contentDescription = null, tint = gold)
                            Text(tr("بطاقات Visa / Mastercard افتراضية دولية"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = gold)
                        }
                        tiers.forEach { tier ->
                            val isSelected = selectedTier?.id == tier.id
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable { selectedTier = tier },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) gold.copy(alpha = 0.14f) else cardDark,
                                border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) gold else gold.copy(alpha = 0.25f))
                            ) {
                                Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("بطاقة مشحونة برصيد $${tier.cardBalanceUsd.toInt()}"), fontWeight = FontWeight.Bold, color = Color.White)
                                    Text("$${tier.priceUsd.toInt()} USD", fontWeight = FontWeight.ExtraBold, color = gold, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }
                        OutlinedTextField(value = holderName, onValueChange = { holderName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("الاسم على البطاقة (بالإنجليزية - اختياري)")) })
                        if (!feedbackMsg.isNullOrBlank()) {
                            Text(feedbackMsg!!, color = if (isError) MaterialTheme.colorScheme.error else Color(0xFF4ADE80), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                        NOButton(
                            text = if (submitting) tr("جاري تنفيذ الطلب...") else tr("شراء البطاقة الآن من المحفظة"),
                            enabled = !submitting && selectedTier != null,
                            onClick = {
                                val tier = selectedTier ?: return@NOButton
                                submitting = true; feedbackMsg = null
                                scope.launch {
                                    try {
                                        SupabaseClientProvider.client.postgrest.rpc(
                                            function = "purchase_virtual_card",
                                            parameters = buildJsonObject {
                                                put("p_tier", tier.id); put("p_card_balance", tier.cardBalanceUsd); put("p_price", tier.priceUsd)
                                                put("p_holder_name", holderName.trim().ifEmpty { "NUMBER ONE USER" })
                                            }
                                        )
                                        isError = false; feedbackMsg = tr("✅ تم استلام طلب البطاقة بنجاح!")
                                        holderName = ""; loadData()
                                    } catch (e: Exception) {
                                        isError = true
                                        feedbackMsg = if (e.message.orEmpty().contains("INSUFFICIENT_BALANCE", true)) tr("⚠️ رصيد محفظتك غير كافٍ.") else tr("تعذر إتمام الطلب، حاول مرة أخرى.")
                                    } finally { submitting = false }
                                }
                            }
                        )
                    }
                }
            }
            item { Text(tr("بطاقاتي وطلباتي (${orders.size})"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = gold) }
            if (loading) {
                item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = gold) } }
            } else {
                items(orders) { ord ->
                    val statusLabel = when (ord.status.lowercase()) { "issued" -> tr("🟢 صادرة وجاهزة"); "rejected" -> tr("🔴 مرفوضة"); else -> tr("🟡 قيد الإصدار") }
                    NOCard {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(tr("بطاقة رصيد $${ord.cardBalanceUsd.toInt()}"), fontWeight = FontWeight.Bold, color = gold)
                                Text(statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                            if (!ord.cardNumber.isNullOrBlank()) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${tr("رقم البطاقة:")} ${ord.cardNumber}", fontWeight = FontWeight.Bold)
                                    IconButton(onClick = { clipboard.setText(AnnotatedString(ord.cardNumber)) }) { Icon(Icons.Default.ContentCopy, null, tint = gold, modifier = Modifier.size(18.dp)) }
                                }
                            }
                            if (!ord.expiryDate.isNullOrBlank()) Text("${tr("تاريخ الانتهاء:")} ${ord.expiryDate}", style = MaterialTheme.typography.bodySmall)
                            if (!ord.cardPinOrCode.isNullOrBlank()) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${tr("كود / بيانات البطاقة:")} ${ord.cardPinOrCode}", fontWeight = FontWeight.Bold, color = Color(0xFF4ADE80))
                                    IconButton(onClick = { clipboard.setText(AnnotatedString(ord.cardPinOrCode)) }) { Icon(Icons.Default.ContentCopy, null, tint = gold, modifier = Modifier.size(18.dp)) }
                                }
                            }
                            if (!ord.adminNote.isNullOrBlank()) Text(ord.adminNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
