package com.numberone.numberone.presentation.screens.wallet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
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

private data class AdPackage(val id: String, val title: String, val adBudget: Double, val priceUsd: Double)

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

    val adPackages = remember {
        listOf(
            AdPackage("ad_5", "حملة إعلانية بقيمة \$5", 5.0, 6.5),
            AdPackage("ad_10", "حملة إعلانية بقيمة \$10", 10.0, 12.5),
            AdPackage("ad_25", "حملة إعلانية بقيمة \$25", 25.0, 30.0),
            AdPackage("ad_50", "حملة إعلانية بقيمة \$50", 50.0, 58.0),
            AdPackage("ad_100", "حملة إعلانية بقيمة \$100", 100.0, 115.0)
        )
    }

    var mode by remember { mutableStateOf(0) } // 0 = Meta Ads Top-Up, 1 = Ready Prepaid Cards
    var selectedAd by remember { mutableStateOf(adPackages.first()) }
    var postLink by remember { mutableStateOf("") }
    var targetCity by remember { mutableStateOf("سوريا - كل المحافظات") }
    var targetGender by remember { mutableStateOf("الكل") }
    var targetAge by remember { mutableStateOf("18 - 65") }
    var adDuration by remember { mutableStateOf("3 أيام") }

    var tiers by remember { mutableStateOf<List<CardTierDto>>(emptyList()) }
    var cards by remember { mutableStateOf<List<VirtualCardDto>>(emptyList()) }
    var selectedTier by remember { mutableStateOf<CardTierDto?>(null) }

    var holderName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf(SupabaseClientProvider.client.auth.currentUserOrNull()?.email.orEmpty()) }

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

    NOScaffold(title = tr("تمويل الإعلانات والبطاقات"), onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilterChip(
                        selected = mode == 0,
                        onClick = { mode = 0; feedbackMsg = null },
                        modifier = Modifier.weight(1f),
                        label = { Text(tr("📢 تمويل إعلانات فيسبوك"), maxLines = 1) }
                    )
                    FilterChip(
                        selected = mode == 1,
                        onClick = { mode = 1; feedbackMsg = null },
                        modifier = Modifier.weight(1f),
                        label = { Text(tr("💳 بطاقات اشتراكات جاهزة"), maxLines = 1) }
                    )
                }
            }

            item {
                NOCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (mode == 0) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Campaign, contentDescription = null, tint = gold)
                                Text(tr("تمويل وإطلاق إعلانات فيسبوك وإنستغرام"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = gold)
                            }
                            Text(tr("اختر ميزانية الحملة وأدخل رابط المنشور، وسنقوم بإطلاق الإعلان وتفعيله فوراً."), style = MaterialTheme.typography.bodySmall)
                            adPackages.forEach { pkg ->
                                val isSelected = selectedAd.id == pkg.id
                                Surface(
                                    modifier = Modifier.fillMaxWidth().clickable { selectedAd = pkg },
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (isSelected) gold.copy(alpha = 0.14f) else cardDark,
                                    border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) gold else gold.copy(alpha = 0.25f))
                                ) {
                                    Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(tr(pkg.title), fontWeight = FontWeight.Bold, color = Color.White)
                                        Text("\$${pkg.priceUsd} USD", fontWeight = FontWeight.ExtraBold, color = gold, style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                            }
                            OutlinedTextField(value = postLink, onValueChange = { postLink = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("رابط المنشور أو الصفحة (Facebook / Instagram)")) })
                            OutlinedTextField(value = targetCity, onValueChange = { targetCity = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("المحافظات / المدن المستهدفة")) })
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(value = targetAge, onValueChange = { targetAge = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr("العمر (مثلاً 18-45)")) })
                                OutlinedTextField(value = adDuration, onValueChange = { adDuration = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr("المدة (مثلاً 3 أيام)")) })
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                listOf("الكل", "رجال", "نساء").forEach { g ->
                                    FilterChip(
                                        selected = targetGender == g,
                                        onClick = { targetGender = g },
                                        modifier = Modifier.weight(1f),
                                        label = { Text(tr(g), maxLines = 1) }
                                    )
                                }
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.CreditCard, contentDescription = null, tint = gold)
                                Text(tr("بطاقات Visa / Mastercard مشحونة جاهزة"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = gold)
                            }
                            Text(tr("مخصصة للاشتراكات والتسوق (ChatGPT, Google Play, Apple, Amazon) — غير مخصصة لإعلانات فيسبوك."), style = MaterialTheme.typography.bodySmall)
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
                            OutlinedTextField(value = holderName, onValueChange = { holderName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("الاسم الكامل")) })
                            OutlinedTextField(value = email, onValueChange = { email = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("البريد الإلكتروني للاستلام")) })
                        }

                        if (!feedbackMsg.isNullOrBlank()) {
                            Text(feedbackMsg!!, color = if (isError) MaterialTheme.colorScheme.error else Color(0xFF4ADE80), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }

                        val canSubmit = if (mode == 0) postLink.isNotBlank() else (selectedTier != null && holderName.isNotBlank())
                        NOButton(
                            text = if (submitting) tr("جاري إرسال الطلب...") else if (mode == 0) tr("اطلب تمويل الإعلان الآن") else tr("اطلب البطاقة المشحونة الآن"),
                            enabled = !submitting && canSubmit,
                            onClick = {
                                submitting = true; feedbackMsg = null
                                scope.launch {
                                    try {
                                        val tierId = if (mode == 0) (selectedTier?.id ?: "ads_funding") else selectedTier!!.id
                                        val balUsd = if (mode == 0) selectedAd.adBudget else selectedTier!!.cardBalanceUsd
                                        val payUsd = if (mode == 0) selectedAd.priceUsd else selectedTier!!.priceUsd
                                        val note = if (mode == 0) "ADS | الرابط: ${postLink.trim()} | المحافظة: ${targetCity.trim()} | الجنس: $targetGender | العمر: ${targetAge.trim()} | المدة: ${adDuration.trim()}" else "${holderName.trim()} | ${email.trim()}"
                                        val rpcRes = SupabaseClientProvider.client.postgrest.rpc(
                                            "purchase_virtual_card",
                                            buildJsonObject {
                                                put("p_tier_id", tierId)
                                                put("p_card_balance", balUsd)
                                                put("p_price", payUsd)
                                                put("p_holder_name", note)
                                            }
                                        ).data
                                        val orderId = runCatching { JSONObject(rpcRes).optString("order_id").ifBlank { JSONObject(rpcRes).optString("id") } }.getOrDefault("")
                                        if (orderId.isNotBlank()) {
                                            callEdgeFn("issue-virtual-card", JSONObject().put("order_id", orderId))
                                        }
                                        isError = false
                                        feedbackMsg = if (mode == 0) tr("تم استلام طلب تمويل الإعلان! سيتم إطلاقه خلال دقائق.") else tr("تم إرسال طلب البطاقة المشحونة بنجاح!")
                                        if (mode == 0) postLink = ""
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
                Text(tr("طلباتي وبطاقاتي (${cards.size})"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = gold)
            }

            if (loading) {
                item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = gold) } }
            } else {
                items(cards) { card ->
                    val statusLabel = when (card.status.lowercase()) {
                        "active" -> tr("🟢 مكتمل / مفعّل")
                        "frozen" -> tr("❄️ مجمّد")
                        else -> tr("🟡 قيد التنفيذ")
                    }
                    NOCard {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${card.cardLabel ?: "طلب بطاقة / إعلان"} (\$${card.initialBalanceUsd.toInt()})", fontWeight = FontWeight.Bold, color = gold)
                                Text(statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                            if (!card.cardNumber.isNullOrBlank()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("${tr("البيانات:")} ${card.cardNumber}", fontWeight = FontWeight.Bold)
                                    IconButton(onClick = { clipboard.setText(AnnotatedString(card.cardNumber)) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.ContentCopy, null, tint = gold, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
