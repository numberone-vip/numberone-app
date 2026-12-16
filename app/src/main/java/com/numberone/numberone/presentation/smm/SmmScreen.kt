package com.numberone.numberone.presentation.smm

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.numberone.numberone.data.remote.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val BASE = "https://rlxcsnposxvsyhwtmgbz.supabase.co"
private const val KEY = "sb_publishable_0JRFmUNoVPY-SJjde4UmRg_MiFs94lD"
private val Gold = Color(0xFFF59E0B)

private val platforms = listOf(
    "telegram" to "تيليغرام", "instagram" to "إنستغرام", "tiktok" to "تيك توك",
    "youtube" to "يوتيوب", "facebook" to "فيسبوك"
)

private data class Look(val icon: ImageVector, val color: Color)

private fun platformLook(key: String) = when (key) {
    "telegram" -> Look(Icons.AutoMirrored.Filled.Send, Color(0xFF29A9EB))
    "instagram" -> Look(Icons.Filled.PhotoCamera, Color(0xFFE1306C))
    "tiktok" -> Look(Icons.Filled.MusicNote, Color(0xFF14B8C4))
    "youtube" -> Look(Icons.Filled.SmartDisplay, Color(0xFFFF3B30))
    else -> Look(Icons.Filled.ThumbUp, Color(0xFF1877F2))
}

/** اسم الباقة يبدأ بنوع الخدمة، فنختار الأيقونة منه. */
private fun kindIcon(name: String): ImageVector = when {
    name.startsWith("متابعين") -> Icons.Filled.PersonAdd
    name.startsWith("أعضاء") -> Icons.Filled.Groups
    name.startsWith("مشتركين") -> Icons.Filled.Subscriptions
    name.startsWith("مشاهدات") || name.startsWith("ساعات") -> Icons.Filled.Visibility
    name.startsWith("إعجابات") -> Icons.Filled.Favorite
    name.startsWith("تعليقات") -> Icons.Filled.ChatBubble
    name.startsWith("تفاعلات") -> Icons.Filled.EmojiEmotions
    name.startsWith("مشاركات") -> Icons.Filled.Share
    name.startsWith("حفظ") -> Icons.Filled.Bookmark
    else -> Icons.Filled.TrendingUp
}

/** أيقونة النوع بلون المنصة، حتى تتضح المنصة والنوع معاً. */
@Composable
private fun ServiceIcon(name: String) {
    val key = platforms.firstOrNull { it.second in name }?.first ?: ""
    val color = platformLook(key).color
    Box(Modifier.size(44.dp).clip(CircleShape).background(color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
        Icon(kindIcon(name), contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
    }
}

private data class Service(val id: Long, val name: String, val rate: Double, val min: Int, val max: Int, val platform: String, val refill: Boolean)
private data class Order(val id: String, val name: String, val qty: Int, val cost: Double, val status: String, val remains: Long?)

private suspend fun call(path: String, body: JSONObject? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
    val token = SupabaseClientProvider.client.auth.currentAccessTokenOrNull() ?: error("no session")
    val c = URL(BASE + path).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 15_000
        c.readTimeout = 45_000
        c.setRequestProperty("apikey", KEY)
        c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = c.responseCode
        val stream = if (code < 400) c.inputStream else c.errorStream
        code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
    } finally {
        c.disconnect()
    }
}

private suspend fun rows(path: String): List<JSONObject> {
    val (code, text) = call(path)
    check(code == 200)
    val a = JSONArray(text)
    return List(a.length()) { a.getJSONObject(it) }
}

/** يوحّد الهمزات والتاء المربوطة والأرقام العربية لتسهيل البحث. */
private fun normalize(t: String) = t.trim().lowercase()
    .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
    .map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("")

@Composable
private fun Badge(refill: Boolean) {
    val color = if (refill) Color(0xFF22C55E) else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.15f)) {
        Text(if (refill) "مضمون (تعويض)" else "عادي", Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

private fun money(v: Double) = "$" + String.format(Locale.US, "%.4f", v)

private fun statusText(s: String) = when (s) {
    "completed" -> "مكتمل"
    "in_progress" -> "قيد التنفيذ"
    "partial" -> "مكتمل جزئياً، أُعيد الباقي"
    "canceled" -> "ملغى، أُعيد الرصيد"
    "failed" -> "تعذر التنفيذ، أُعيد الرصيد"
    "review" -> "قيد المراجعة"
    else -> "قيد المعالجة"
}

@Composable
fun SmmScreen(onBack: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                TextButton(onClick = onBack) { Text("رجوع", color = Gold) }
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, onClick = { tab = 0 }, text = { Text("طلب جديد") })
                    Tab(tab == 1, onClick = { tab = 1 }, text = { Text("طلباتي") })
                }
                if (tab == 0) NewOrder(onDone = { tab = 1 }) else History()
            }
        }
    }
}

@Composable
private fun NewOrder(onDone: () -> Unit) {
    var platform by remember { mutableStateOf("telegram") }
    var services by remember { mutableStateOf<List<Service>?>(null) }
    var selected by remember { mutableStateOf<Service?>(null) }
    var query by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var qtyText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // يبقى ثابتاً عند إعادة المحاولة لنفس الطلب حتى لا يُخصم مرتين
    var requestId by remember(selected, link, qtyText) { mutableStateOf(UUID.randomUUID().toString()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reload) {
        services = null
        try {
            services = rows("/rest/v1/smm_services?select=service_id,name_ar,sell_rate,min_qty,max_qty,platform,refill&order=refill.desc,sell_rate.asc,service_id.asc")
                .map {
                    Service(it.getLong("service_id"), it.getString("name_ar"), it.getDouble("sell_rate"), it.getInt("min_qty"),
                        it.getInt("max_qty"), it.getString("platform"), it.getBoolean("refill"))
                }
            message = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "تعذر تحميل الباقات، تحقق من اتصالك"
        }
    }

    val qty = qtyText.toIntOrNull()
    val s = selected
    val valid = s != null && qty != null && qty in s.min..s.max && link.trim().length >= 3

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                platforms.forEach { (key, label) ->
                    FilterChip(selected = platform == key, enabled = !busy, onClick = { platform = key; selected = null; query = ""; message = null }, label = { Text(label) },
                        leadingIcon = {
                            val look = platformLook(key)
                            Icon(look.icon, contentDescription = null, tint = look.color, modifier = Modifier.size(18.dp))
                        })
                }
            }
        }
        if (s == null) {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("بحث سريع: نوع الخدمة أو المنصة أو الرقم") },
                    trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("مسح") } })
            }
            // البحث يشمل كل المنصات، وبدونه تظهر باقات المنصة المختارة
            val words = normalize(query).split(' ').filter { it.isNotBlank() }
            val list = services?.filter { x ->
                if (words.isEmpty()) x.platform == platform
                else normalize(x.name).let { n -> words.all { it in n } }
            }
            if (list == null) {
                item {
                    if (message == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold)
                    else TextButton(onClick = { message = null; reload++ }) { Text("إعادة المحاولة") }
                }
            } else if (list.isEmpty()) {
                item { Text(if (words.isEmpty()) "لا توجد باقات لهذه المنصة حالياً" else "لا توجد نتائج، جرّب كلمة أخرى") }
            } else {
                items(list, key = { it.id }) { x ->
                    Card(onClick = { selected = x }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ServiceIcon(x.name)
                            Column(Modifier.weight(1f)) {
                                Text(x.name, fontWeight = FontWeight.Bold)
                                Text("${money(x.rate)} لكل 1000", color = Gold)
                                Text("الحد ${x.min} إلى ${x.max}", style = MaterialTheme.typography.bodySmall)
                                Badge(x.refill)
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ServiceIcon(s.name)
                    Text(s.name, fontWeight = FontWeight.Bold)
                    Badge(s.refill)
                    TextButton(enabled = !busy, onClick = { selected = null }) { Text("تغيير الباقة", color = Gold) }
                    OutlinedTextField(link, { link = it.trim() }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                        label = { Text("رابط الحساب أو المنشور") })
                    OutlinedTextField(qtyText, { v -> qtyText = v.filter(Char::isDigit).take(9) }, Modifier.fillMaxWidth(),
                        enabled = !busy, singleLine = true, label = { Text("الكمية (${s.min} إلى ${s.max})") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    val cost = if (qty == null) 0.0 else kotlin.math.ceil(qty * s.rate * 10 - 1e-6) / 10000
                    Text("السعر: ${money(cost)}", style = MaterialTheme.typography.titleLarge, color = Gold)
                    Button(
                        enabled = valid && !busy,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color.Black),
                        onClick = {
                            busy = true
                            message = null
                            scope.launch {
                                try {
                                    val (code, text) = call(
                                        "/functions/v1/smm-create-order",
                                        JSONObject().put("service_id", s.id).put("link", link).put("quantity", qty).put("request_id", requestId)
                                    )
                                    if (code == 200) onDone()
                                    else {
                                        requestId = UUID.randomUUID().toString().takeIf { code == 400 } ?: requestId
                                        message = when (runCatching { JSONObject(text).optString("error") }.getOrNull()) {
                                            "insufficient_balance" -> "رصيدك غير كافٍ، اشحن المحفظة ثم أعد المحاولة"
                                            "invalid_quantity" -> "الكمية خارج الحدود المسموحة"
                                            "order_rejected" -> "تعذر تنفيذ الطلب وأُعيد الرصيد، تحقق من الرابط"
                                            "service_unavailable" -> "هذه الباقة غير متاحة حالياً"
                                            else -> "تعذر إرسال الطلب، راجع تبويب طلباتي"
                                        }
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    message = "انقطع الاتصال، راجع تبويب طلباتي قبل إعادة المحاولة"
                                }
                                busy = false
                            }
                        }
                    ) { Text(if (busy) "جارٍ الإرسال..." else "تأكيد الطلب") }
                }
            }
        }
        message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
    }
}

@Composable
private fun History() {
    var orders by remember { mutableStateOf<List<Order>?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            try {
                orders = rows("/rest/v1/smm_orders?select=id,service_name,quantity,total_cost,status,remains&order=created_at.desc&limit=100")
                    .map {
                        Order(it.getString("id"), it.getString("service_name"), it.getInt("quantity"), it.getDouble("total_cost"),
                            it.getString("status"), if (it.isNull("remains")) null else it.getLong("remains"))
                    }
                failed = false
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            }
            delay(30_000)
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (failed) item { Text("تعذر تحديث السجل، ستُعاد المحاولة تلقائياً") }
        val list = orders
        if (list == null) {
            if (!failed) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold) }
        } else if (list.isEmpty()) {
            item { Text("لا توجد طلبات بعد") }
        } else {
            items(list, key = { it.id }) { o ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ServiceIcon(o.name)
                        Column(Modifier.weight(1f)) {
                            Text(o.name, fontWeight = FontWeight.Bold)
                            Text("الكمية ${o.qty}، السعر ${money(o.cost)}")
                            Text(statusText(o.status), color = Gold)
                            o.remains?.let { if (o.status == "in_progress") Text("المتبقي $it") }
                        }
                    }
                }
            }
        }
    }
}
