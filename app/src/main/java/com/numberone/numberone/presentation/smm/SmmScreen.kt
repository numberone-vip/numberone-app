package com.numberone.numberone.presentation.smm

import com.numberone.numberone.core.diagnostics.ConflictForensicsEngine
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.numberone.numberone.data.remote.services.SmmDataSource
import com.numberone.numberone.data.repository.SmmRepositoryImpl
import com.numberone.numberone.domain.model.SmmOrder
import com.numberone.numberone.domain.model.SmmService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private val Gold = Color(0xFFF59E0B)

private val platforms = listOf(
    "telegram" to "تيليغرام",
    "instagram" to "إنستغرام",
    "tiktok" to "تيك توك",
    "youtube" to "يوتيوب",
    "facebook" to "فيسبوك"
)

private data class Look(val icon: ImageVector, val color: Color)

private fun platformLook(key: String) = when (key) {
    "telegram" -> Look(Icons.AutoMirrored.Filled.Send, Color(0xFF29A9EB))
    "instagram" -> Look(Icons.Filled.PhotoCamera, Color(0xFFE1306C))
    "tiktok" -> Look(Icons.Filled.MusicNote, Color(0xFF14B8C4))
    "youtube" -> Look(Icons.Filled.SmartDisplay, Color(0xFFFF3B30))
    else -> Look(Icons.Filled.ThumbUp, Color(0xFF1877F2))
}

/** Service icon based on service name */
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

/** Icon with platform color background */
@Composable
private fun ServiceIcon(name: String) {
    val key = platforms.firstOrNull { it.second in name }?.first ?: ""
    val color = platformLook(key).color
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(color.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            kindIcon(name),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(24.dp)
        )
    }
}

/** Normalizes Arabic text for search */
private fun normalize(t: String) = t.trim().lowercase()
    .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
    .map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("")

/** Refill badge component */
@Composable
private fun RefillBadge(refill: Boolean) {
    val color = if (refill) Color(0xFF22C55E) else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.15f)
    ) {
        Text(
            if (refill) "مضمون (تعويض)" else "عادي",
            Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun money(v: Double) = "$" + String.format(Locale.US, "%.4f", v)

/** Maps order status to user-friendly text */
private fun statusText(s: String) = when (s) {
    "completed" -> "مكتمل"
    "in_progress" -> "قيد التنفيذ"
    "partial" -> "مكتمل جزئياً، أُعيد الباقي"
    "canceled" -> "ملغى، أُعيد الرصيد"
    "failed" -> "تعذر التنفيذ، أُعيد الرصيد"
    "review" -> "قيد المراجعة"
    else -> "قيد المعالجة"
}

/** Main SMM Screen */
@Composable
fun SmmScreen(onBack: () -> Unit,
    onSessionExpired: (() -> Unit)? = null) {
    val repository = remember { SmmRepositoryImpl(SmmDataSource()) }
    var tab by remember { mutableIntStateOf(0) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                TextButton(onClick = onBack) { Text("رجوع", color = Gold) }
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, onClick = { tab = 0 }, text = { Text("طلب جديد") })
                    Tab(tab == 1, onClick = { tab = 1 }, text = { Text("طلباتي") })
                }
                if (tab == 0) NewOrder(repository, onDone = { tab = 1 }, onSessionExpired = onSessionExpired)
                else History(repository)
            }
        }
    }
}

/** New Order Screen */
@Composable
private fun NewOrder(repository: SmmRepositoryImpl, onDone: () -> Unit, onSessionExpired: (() -> Unit)? = null) {
    var platform by remember { mutableStateOf("telegram") }
    var services by remember { mutableStateOf<List<SmmService>?>(null) }
    var selected by remember { mutableStateOf<SmmService?>(null) }
    var query by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var qtyText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // Remains constant for retry attempts of the same order to avoid double charging
    var requestId by remember(selected, link, qtyText) { mutableStateOf(repository.newRequestId()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reload) {
        services = null
        try {
            val result = repository.getServices(null)
            services = result.getOrNull()
            message = result.exceptionOrNull()?.message
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "تعذر تحميل الباقات، تحقق من اتصالك"
        }
    }

    val qty = qtyText.toIntOrNull()
    val s = selected
    val valid = s != null && qty != null && qty in s.minQuantity..s.maxQuantity && link.trim().length >= 3

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                platforms.forEach { (key, label) ->
                    FilterChip(
                        selected = platform == key,
                        enabled = !busy,
                        onClick = {
                            platform = key
                            selected = null
                            query = ""
                            message = null
                        },
                        label = { Text(label) },
                        leadingIcon = {
                            val look = platformLook(key)
                            Icon(
                                look.icon,
                                contentDescription = null,
                                tint = look.color,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }
        }

        if (s == null) {
            item {
                OutlinedTextField(
                    query,
                    { query = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("بحث سريع: نوع الخدمة أو المنصة أو الرقم") },
                    trailingIcon = {
                        if (query.isNotEmpty())
                            TextButton(onClick = { query = "" }) { Text("مسح") }
                    }
                )
            }
            // Search includes all platforms; without search, only the selected platform is shown
            val words = normalize(query).split(' ').filter { it.isNotBlank() }
            val list = services?.filter { x ->
                if (words.isEmpty()) x.platform == platform
                else normalize(x.name).let { n -> words.all { it in n } }
            }

            if (list == null) {
                item {
                    if (message == null)
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold)
                    else
                        TextButton(onClick = { message = null; reload++ }) { Text("إعادة المحاولة") }
                }
            } else if (list.isEmpty()) {
                item {
                    Text(if (words.isEmpty()) "لا توجد باقات لهذه المنصة حالياً" else "لا توجد نتائج، جرّب كلمة أخرى")
                }
            } else {
                items(list, key = { it.serviceId }) { x ->
                    Card(
                        onClick = { selected = x },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ServiceIcon(x.name)
                            Column(Modifier.weight(1f)) {
                                Text(x.name, fontWeight = FontWeight.Bold)
                                Text("${money(x.rate)} لكل 1000", color = Gold)
                                Text(
                                    "الحد ${x.minQuantity} إلى ${x.maxQuantity}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                RefillBadge(x.refill)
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
                    RefillBadge(s.refill)
                    TextButton(enabled = !busy, onClick = { selected = null }) {
                        Text("تغيير الباقة", color = Gold)
                    }
                    OutlinedTextField(
                        link,
                        { link = it.trim() },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        label = { Text("رابط الحساب أو المنشور") }
                    )
                    OutlinedTextField(
                        qtyText,
                        { v -> qtyText = v.filter(Char::isDigit).take(9) },
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        label = { Text("الكمية (${s.minQuantity} إلى ${s.maxQuantity})") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    val cost = if (qty == null) 0.0
                        else kotlin.math.ceil(qty * s.rate * 10 - 1e-6) / 10000
                    Text(
                        "السعر: ${money(cost)}",
                        style = MaterialTheme.typography.titleLarge,
                        color = Gold
                    )
                    Button(
                        enabled = valid && !busy,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Gold,
                            contentColor = Color.Black
                        ),
                        onClick = {
                            busy = true
                            message = null
                            scope.launch {
                                try {
                                    val result = repository.createOrder(
                                        serviceId = s.serviceId,
                                        link = link,
                                        quantity = qty!!,
                                        requestId = requestId
                                    )

                                    if (result.isSuccess) {
                                        onDone()
                                    } else {
                                        // Only generate new request ID for 400 errors to allow retries
                                        val errorMessage = result.exceptionOrNull()?.message ?: ""
                                        val lowerError = errorMessage.lowercase()
                                        requestId = if (errorMessage.contains("400")) {
                                            repository.newRequestId()
                                        } else {
                                            requestId
                                        }


                                                                                val isAuthExpired = lowerError.contains("401") ||
                            lowerError.contains("sign in required") ||
                            lowerError.contains("session") ||
                            lowerError.contains("jwt") ||
                            lowerError.contains("unauthorized")
                        if (isAuthExpired) {
                            val traceId = ConflictForensicsEngine.newTraceId("smm_ui")
                            ConflictForensicsEngine.recordApiResult(
                                traceId = traceId,
                                source = "SmmScreen.NewOrder",
                                httpCode = 401,
                                hasSessionToken = false,
                                detail = errorMessage
                            )
                            onSessionExpired?.invoke()
                            scope.launch {
                                delay(2600L)
                                ConflictForensicsEngine.verify401Recovery(2500L)
                            }
                        }
                        message = when {
                            isAuthExpired -> "انتهت جلستك، سجّل دخول من جديد"
                                                                                    lowerError.contains("order_under_review") || lowerError.contains("under_review") ->
                                                                                        "الطلب قيد المراجعة، لا تعد إرساله."
                                                                                    errorMessage.contains("insufficient_balance") ->
                                                                                        "رصيدك غير كافٍ، اشحن المحفظة ثم أعد المحاولة"
                                                                                    errorMessage.contains("invalid_quantity") ->
                                                                                        "الكمية خارج الحدود المسموحة"
                                                                                    errorMessage.contains("order_rejected") ->
                                                                                        "تعذر تنفيذ الطلب وأُعيد الرصيد، تحقق من الرابط"
                                                                                    errorMessage.contains("service_unavailable") ->
                                                                                        "هذه الباقة غير متاحة حالياً"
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

/** Order History Screen */
@Composable
private fun History(repository: SmmRepositoryImpl) {
    var orders by remember { mutableStateOf<List<SmmOrder>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        scope.launch {
            while (true) {
                try {
                    val result = repository.getOrders(limit = 100)
                    orders = result.getOrNull()
                    failed = result.isFailure
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed = true
                }
                delay(30_000)
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (failed) item { Text("تعذر تحديث السجل، ستُعاد المحاولة تلقائياً") }
        val list = orders
        if (list == null) {
            if (!failed) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold) }
        } else if (list.isEmpty()) {
            item { Text("لا توجد طلبات بعد") }
        } else {
            items(list, key = { it.id }) { o ->
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ServiceIcon(o.serviceName)
                        Column(Modifier.weight(1f)) {
                            Text(o.serviceName, fontWeight = FontWeight.Bold)
                            Text("الكمية ${o.quantity}، السعر ${money(o.totalCost)}")
                            Text(statusText(o.status), color = Gold)
                            o.remains?.let {
                                if (o.status == "in_progress") Text("المتبقي $it")
                            }
                        }
                    }
                }
            }
        }
    }
}
