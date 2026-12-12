package com.numberone.numberone.presentation.screens.wallet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.BuildConfig
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.SupabaseClientProvider
import com.numberone.numberone.presentation.components.NOButton
import com.numberone.numberone.presentation.components.NOCard
import com.numberone.numberone.presentation.components.NOScaffold
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

@Serializable
private data class CardTierDto(
    val id: String,
    @SerialName("title_ar") val titleAr: String = "",
    @SerialName("card_balance_usd") val cardBalanceUsd: Double = 0.0,
    @SerialName("price_usd") val priceUsd: Double = 0.0,
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
private data class VirtualCardDto(
    val id: String,
    @SerialName("order_id") val orderId: String? = null,
    @SerialName("card_label") val cardLabel: String? = null,
    @SerialName("card_number") val cardNumber: String? = null,
    @SerialName("exp_month") val expMonth: String? = null,
    @SerialName("exp_year") val expYear: String? = null,
    @SerialName("initial_balance_usd") val initialBalanceUsd: Double = 0.0,
    @SerialName("price_paid_usd") val pricePaidUsd: Double = 0.0,
    @SerialName("provider_card_id") val providerCardId: String? = null,
    val status: String = "pending"
)

private data class LiveCardDetails(
    val cardNumber: String,
    val cvv: String,
    val expirationDate: String,
    val balance: String,
    val password3ds: String
)

private suspend fun callEdgeFn(fnName: String, payload: JSONObject): Pair<Int, String> = withContext(Dispatchers.IO) {
    val token = runCatching { SupabaseClientProvider.client.auth.currentAccessTokenOrNull() }
        .getOrNull()?.takeIf { it.isNotBlank() } ?: BuildConfig.SUPABASE_ANON_KEY
    val conn = (URL("${BuildConfig.SUPABASE_URL.trimEnd('/')}/functions/v1/$fnName").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; connectTimeout = 15000; readTimeout = 30000; doOutput = true
        setRequestProperty("Content-Type", "application/json; charset=utf-8")
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
    }
    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
    val code = conn.responseCode
    val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    conn.disconnect()
    code to body
}

@Composable
fun VirtualCardsScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val gold = Color(0xFFD4AF37)
    val cardDark = Color(0xFF141418)

    var tiers by remember { mutableStateOf<List<CardTierDto>>(emptyList()) }
    var cards by remember { mutableStateOf<List<VirtualCardDto>>(emptyList()) }
    var selectedTier by remember { mutableStateOf<CardTierDto?>(null) }

    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var birthDate by remember { mutableStateOf("01.01.1995") }
    var phone by remember { mutableStateOf("+963900000000") }
    var email by remember { mutableStateOf(SupabaseClientProvider.client.auth.currentUserOrNull()?.email.orEmpty()) }
    var address by remember { mutableStateOf("Main Street 1") }
    var city by remember { mutableStateOf("Damascus") }
    var postCode by remember { mutableStateOf("10001") }
    var countryCode by remember { mutableStateOf("AE") }

    var loading by remember { mutableStateOf(true) }
    var submitting by remember { mutableStateOf(false) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    var revealingCardId by remember { mutableStateOf<String?>(null) }
    var revealedDetails by remember { mutableStateOf<Map<String, LiveCardDetails>>(emptyMap()) }

    fun loadData() {
        scope.launch {
            loading = true
            runCatching {
                val t = SupabaseClientProvider.client.postgrest["virtual_card_tiers"]
                    .select { filter { eq("is_active", true) }; order("price_usd", Order.ASCENDING) }
                    .decodeList<CardTierDto>()
                val c = SupabaseClientProvider.client.postgrest["virtual_cards"]
                    .select { order("created_at", Order.DESCENDING) }
                    .decodeList<VirtualCardDto>()
                tiers = t
                if (selectedTier == null && t.isNotEmpty()) selectedTier = t.first()
                cards = c
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadData() }

    NOScaffold(title = tr("البطاقات الافتراضية"), onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                NOCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CreditCard, contentDescription = null, tint = gold)
                            Text(tr("إصدار بطاقة Visa / Mastercard افتراضية"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = gold)
                        }
                        tiers.forEach { tier ->
                            val isSelected = selectedTier?.id == tier.id
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable { selectedTier = tier },
                                shape = MaterialTheme.shapes.medium,
                                color = if (isSelected) gold.copy(alpha = 0.14f) else cardDark,
                                border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) gold else gold.copy(alpha = 0.25f))
                            ) {
                                Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("${tier.titleAr} (\$${tier.cardBalanceUsd.toInt()})", fontWeight = FontWeight.Bold, color = Color.White)
                                    Text("\$${tier.priceUsd.toInt()} USD", fontWeight = FontWeight.ExtraBold, color = gold, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(value = firstName, onValueChange = { firstName = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr("الاسم الأول (EN)")) })
                            OutlinedTextField(value = lastName, onValueChange = { lastName = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr("الكنية (EN)")) })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(value = birthDate, onValueChange = { birthDate = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr("الميلاد DD.MM.YYYY")) })
                            OutlinedTextField(value = phone, onValueChange = { phone = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr("الهاتف الدولي")) })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(value = city, onValueChange = { city = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr("المدينة (EN)")) })
                            OutlinedTextField(value = postCode, onValueChange = { postCode = it }, modifier = Modifier.weight(0.7f), singleLine = true, label = { Text(tr("الرمز البريدي")) })
                            OutlinedTextField(value = countryCode, onValueChange = { countryCode = it.uppercase().take(2) }, modifier = Modifier.weight(0.6f), singleLine = true, label = { Text(tr("الدولة")) })
                        }
                        OutlinedTextField(value = address, onValueChange = { address = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("العنوان (EN)")) })
                        OutlinedTextField(value = email, onValueChange = { email = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("البريد الإلكتروني")) })

                        if (!feedbackMsg.isNullOrBlank()) {
                            Text(feedbackMsg!!, color = if (isError) MaterialTheme.colorScheme.error else Color(0xFF4ADE80), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }

                        NOButton(
                            text = if (submitting) tr("جاري الإصدار...") else tr("إصدار البطاقة الآن"),
                            enabled = !submitting && selectedTier != null && firstName.isNotBlank() && lastName.isNotBlank(),
                            onClick = {
                                val tier = selectedTier ?: return@NOButton
                                submitting = true; feedbackMsg = null
                                scope.launch {
                                    try {
                                        val fullName = "${firstName.trim()} ${lastName.trim()}".trim()
                                        val rpcRes = SupabaseClientProvider.client.postgrest.rpc(
                                            "purchase_virtual_card",
                                            buildJsonObject {
                                                put("p_tier_id", tier.id)
                                                put("p_card_balance_usd", tier.cardBalanceUsd)
                                                put("p_price_usd", tier.priceUsd)
                                                put("p_holder_name", fullName)
                                            }
                                        ).data
                                        val orderId = runCatching { JSONObject(rpcRes).optString("order_id").ifBlank { JSONObject(rpcRes).optString("id") } }.getOrDefault("")
                                        if (orderId.isNotBlank()) {
                                            val holderObj = JSONObject()
                                                .put("first_name", firstName.trim())
                                                .put("last_name", lastName.trim())
                                                .put("sur_name", lastName.trim())
                                                .put("date_birth", birthDate.trim())
                                                .put("phone_number", phone.trim())
                                                .put("address", address.trim())
                                                .put("city", city.trim())
                                                .put("region", city.trim())
                                                .put("post_code", postCode.trim())
                                                .put("email", email.trim())
                                                .put("country_code", countryCode.trim())
                                            callEdgeFn("issue-virtual-card", JSONObject().put("order_id", orderId).put("holder", holderObj))
                                        }
                                        isError = false
                                        feedbackMsg = tr("تم إرسال طلب البطاقة بنجاح! ستظهر بطاقتك أدناه.")
                                        loadData()
                                    } catch (e: Exception) {
                                        isError = true
                                        feedbackMsg = if (e.message?.contains("INSUFFICIENT_BALANCE", true) == true) tr("رصيد محفظتك غير كافٍ.") else tr("تعذر إتمام الطلب، حاول مرة أخرى.")
                                    } finally {
                                        submitting = false
                                    }
                                }
                            }
                        )
                    }
                }
            }

            item {
                Text(tr("بطاقاتي (${cards.size})"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = gold)
            }

            if (loading) {
                item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = gold) } }
            } else {
                items(cards) { card ->
                    val live = revealedDetails[card.id]
                    val statusLabel = when (card.status.lowercase()) {
                        "active" -> tr("🟢 مفعّلة")
                        "frozen" -> tr("❄️ مجمّدة")
                        else -> tr("🟡 قيد التفعيل")
                    }
                    NOCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${card.cardLabel ?: "Virtual Card"} (\$${card.initialBalanceUsd.toInt()})", fontWeight = FontWeight.Bold, color = gold)
                                Text(statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                            val displayNumber = live?.cardNumber?.ifBlank { null } ?: card.cardNumber
                            if (!displayNumber.isNullOrBlank()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("${tr("الرقم:")} $displayNumber", fontWeight = FontWeight.Bold)
                                    IconButton(onClick = { clipboard.setText(AnnotatedString(displayNumber)) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.ContentCopy, null, tint = gold, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            val displayExp = live?.expirationDate?.ifBlank { null } ?: listOfNotNull(card.expMonth, card.expYear).joinToString("/").takeIf { it.isNotBlank() }
                            if (!displayExp.isNullOrBlank()) {
                                Text("${tr("الانتهاء:")} $displayExp", style = MaterialTheme.typography.bodySmall)
                            }
                            if (live != null) {
                                if (live.cvv.isNotBlank()) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("CVV: ${live.cvv}", fontWeight = FontWeight.Bold, color = Color(0xFF4ADE80))
                                        IconButton(onClick = { clipboard.setText(AnnotatedString(live.cvv)) }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Default.ContentCopy, null, tint = gold, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                                if (live.password3ds.isNotBlank()) {
                                    Text("3DS Code: ${live.password3ds}", fontWeight = FontWeight.Bold, color = gold)
                                }
                                if (live.balance.isNotBlank()) {
                                    Text("${tr("الرصيد الحالي:")} \$${live.balance}", style = MaterialTheme.typography.bodySmall, color = gold)
                                }
                            } else if (card.status.equals("active", true) && !card.providerCardId.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        revealingCardId = card.id
                                        scope.launch {
                                            val (code, body) = callEdgeFn("get-virtual-card-details", JSONObject().put("card_id", card.id))
                                            if (code in 200..299 && body.isNotBlank()) {
                                                val j = JSONObject(body)
                                                revealedDetails = revealedDetails + (card.id to LiveCardDetails(
                                                    cardNumber = j.optString("card_number"),
                                                    cvv = j.optString("cvv"),
                                                    expirationDate = j.optString("expiration_date"),
                                                    balance = j.optString("balance"),
                                                    password3ds = j.optString("password")
                                                ))
                                            }
                                            revealingCardId = null
                                        }
                                    },
                                    enabled = revealingCardId != card.id,
                                    modifier = Modifier.fillMaxWidth(),
                                    border = BorderStroke(1.dp, gold.copy(alpha = 0.7f))
                                ) {
                                    Icon(Icons.Default.Visibility, null, tint = gold, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (revealingCardId == card.id) tr("جاري جلب البيانات...") else tr("إظهار بيانات البطاقة (CVV / 3DS)"), color = gold, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
