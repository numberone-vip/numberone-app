package com.numberone.numberone.data.remote

import androidx.compose.runtime.saveable.rememberSaveable

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.produceState
import com.numberone.numberone.core.util.parseInstantOrNull
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.ButtonDefaults
import com.numberone.numberone.core.theme.NumberOneColors
import androidx.compose.material3.MaterialTheme
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.*
import kotlinx.coroutines.launch
import java.io.IOException

private val E164_REGEX = Regex("""^\+[1-9]\d{6,14}$""")

/** Gold hairline for the OTP plate and incoming bubbles. */
private val OtpEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldLight.copy(alpha = 0.55f), NumberOneColors.GoldDeep.copy(alpha = 0.35f))
)

/** Gold wash over the card gradient, used behind the OTP code. */
private val OtpTintBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldMid.copy(alpha = 0.18f), NumberOneColors.Onyx)
)

private fun normalizeRecipient(raw: String): String {
    val cleaned = raw.trim().replace(" ", "").replace("-", "")
    return if (cleaned.isBlank() || cleaned.startsWith("+")) cleaned else "+$cleaned"
}

/** Maps a send failure to a short, user-facing message. Never shows raw server text. */
private fun sendErrorMessage(err: Throwable): String {
    if (err is IOException) return tr("تعذر الاتصال بالخادم، حاول مرة أخرى")
    val raw = err.message.orEmpty()
    val refunded = raw.contains("\"refunded\":true") || raw.contains("\"refunded\": true")
    val suffix = if (refunded) " — " + tr("تم استرجاع المبلغ لمحفظتك") else ""
    return when {
        raw.contains("alphanumeric sender ID", ignoreCase = true) ->
            tr("الوجهة غير مدعومة حالياً للإرسال") + suffix
        raw.contains("insufficient", ignoreCase = true) ->
            tr("رصيد المحفظة غير كافٍ لإرسال الرسالة")
        raw.contains("429") ->
            tr("تجاوزت الحد المسموح للرسائل في الدقيقة، انتظر قليلاً")
        else -> tr("تعذر إرسال الرسالة") + suffix
    }
}

private fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

/**
 * Pulls the one-time code out of a message. A 3+3 split form such as "125 393" is joined first,
 * then the first run of 4 to 8 digits that is not part of a longer number is returned.
 */
internal fun extractOtp(text: String): String? {
    Regex("""(?<!\d)(\d{3})[\s-](\d{3})(?!\d)""").find(text)?.let { return it.groupValues[1] + it.groupValues[2] }
    return Regex("""(?<!\d)\d{4,8}(?!\d)""").find(text)?.value
}

/**
 * Display-only fix: some stored numbers carry a trunk "0" after the country code
 * (e.g. +9630936... for Syria), so the same number appears under two spellings.
 * Stored data is not changed.
 */
private fun displayNumber(raw: String): String {
    val cleaned = raw.filter { it.isDigit() || it == '+' }
    return if (cleaned.startsWith("+9630")) "+963" + cleaned.removePrefix("+9630") else cleaned
}

/**
 * The verification code, shown as a gold-edged plate with one prominent gold button.
 * One tap copies the code and confirms with a short toast.
 */
@Composable
private fun OtpCodeBlock(code: String, onCopy: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(OtpTintBrush)
            .border(1.dp, OtpEdgeBrush, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            tr("رمز التحقق"),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = NumberOneColors.GoldLight
        )
        Text(
            text = code,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontFamily = FontFamily.Monospace,
                textDirection = TextDirection.Ltr,
                letterSpacing = 4.sp
            ),
            fontWeight = FontWeight.Black,
            color = NumberOneColors.Champagne,
            textAlign = TextAlign.Center
        )
        RoyalButton(text = tr("نسخ الرمز"), onClick = onCopy)
    }
}

@Composable
fun MessagesTab(
    offer: TelnyxOffer?,
    activity: TelnyxUserActivity?,
    initialRecipient: String?,
    onClearInitialRecipient: () -> Unit,
    onOpenLegacySmsInbox: () -> Unit,
    onRefreshAll: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ownedNumbers = offer?.numbers.orEmpty()
    val messages = activity?.messages.orEmpty()

    var composeOpen by remember { mutableStateOf(!initialRecipient.isNullOrBlank()) }
    var selectedFrom by remember(ownedNumbers) { mutableStateOf(ownedNumbers.firstOrNull()?.phoneNumber.orEmpty()) }
    // Only messages of the selected custom number: outbound by from_number, inbound by to_number. Unknown numbers stay visible.
    val scopedMessages = messages.filter { msg ->
        val own = if (msg.direction == "in" || msg.direction == "inbound") msg.toNumber else msg.fromNumber
        own.isNullOrBlank() || own == selectedFrom
    }
    var toPhone by remember(initialRecipient) { mutableStateOf(initialRecipient.orEmpty()) }
    var smsText by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    // Conversation view: null = list of numbers, otherwise the number whose messages are open.
    var openThread: String? by rememberSaveable { mutableStateOf<String?>(null) }
    val threads = scopedMessages
        .groupBy { displayNumber(it.counterparty) }
        .toList()
        .sortedByDescending { (_, list) -> list.mapNotNull { parseInstantOrNull(it.createdAt) }.maxOrNull() ?: Instant.MIN }
    val contactsPermission = android.Manifest.permission.READ_CONTACTS
    var contactsGranted by remember { mutableStateOf(com.numberone.numberone.core.contacts.ContactNameResolver.hasPermission(ctx)) }

    // Contact picker state for the SMS compose dialog.
    var pickerOpen by remember { mutableStateOf(false) }
    var pickerContacts by remember { mutableStateOf<List<PhoneContactItem>>(emptyList()) }
    var pickerQuery by remember { mutableStateOf("") }
    var pendingPicker by remember { mutableStateOf(false) }

    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        contactsGranted = granted
        // If the customer asked for the picker before granting permission, open it now.
        if (granted && pendingPicker) {
            scope.launch {
                pickerContacts = withContext(Dispatchers.IO) { loadDeviceContacts(ctx) }
                pickerOpen = true
            }
        }
        pendingPicker = false
    }
    // Names are read off the main thread, once per list change.
    val contactNames by produceState(initialValue = emptyMap<String, String>(), threads, contactsGranted) {
        value = if (!contactsGranted) emptyMap() else withContext(Dispatchers.IO) {
            threads.mapNotNull { (number, _) ->
                com.numberone.numberone.core.contacts.ContactNameResolver.lookup(ctx, number)?.let { number to it }
            }.toMap()
        }
    }
    val threadMessages = openThread
        ?.let { key -> scopedMessages.filter { displayNumber(it.counterparty) == key }.sortedBy { parseInstantOrNull(it.createdAt) ?: Instant.MAX } }
        .orEmpty()

    val recipient = normalizeRecipient(toPhone)
    val validRecipient = E164_REGEX.matches(recipient)

    LaunchedEffect(Unit) { onRefreshAll() }

    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr("الرسائل الدولية"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenLegacySmsInbox) {
                    Text(tr("السجل القديم"), style = MaterialTheme.typography.labelMedium, color = Color(0xFFE5C158))
                }
                IconButton(onClick = onRefreshAll) {
                    Icon(Icons.Filled.Refresh, contentDescription = tr("تحديث"))
                }
            }

            if (ownedNumbers.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    ownedNumbers.forEach { n ->
                        Surface(
                            onClick = { copyToClipboard(ctx, "number", n.phoneNumber) },
                            shape = RoundedCornerShape(12.dp),
                            color = BrandGold.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, BrandGold.copy(alpha = 0.45f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    ltr(n.phoneNumber),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandGoldSoft
                                )
                                Icon(Icons.Filled.ContentCopy, null, tint = BrandGoldSoft, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }

            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(bottom = 64.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Message,
                        null,
                        tint = BrandGold.copy(alpha = 0.65f),
                        modifier = Modifier.size(54.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(tr("صندوق الرسائل الدولية جاهز للاستقبال"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("جميع المراسلات النصية الدولية الصادرة والواردة لخطوط أعمالك الخاصة ستُؤرشف هنا فورياً."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else if (openThread == null) {
                if (!contactsGranted) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("أظهر أسماء جهات الاتصال"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    tr("تُقرأ الأسماء من جهازك لعرضها بجانب الأرقام فقط، ولا تُرسل إلى الخادم."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { contactsLauncher.launch(contactsPermission) }) {
                                Text(tr("تفعيل"), fontWeight = FontWeight.Bold, color = BrandGoldSoft)
                            }
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 72.dp)
                ) {
                    items(threads, key = { it.first }) { (number, list) ->
                        val last = list.sortedBy { parseInstantOrNull(it.createdAt) ?: Instant.MIN }.last()
                        val lastIncoming = last.direction.equals("in", true) || last.direction.equals("inbound", true)
                        Surface(
                            onClick = { openThread = number },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (lastIncoming) BrandGold.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier.size(44.dp).clip(CircleShape).background(BrandGold.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Message, null, tint = BrandGoldSoft)
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        contactNames[number] ?: ltr(number),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        (if (lastIncoming) "" else "↗ ") + last.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (last.createdAt.isNotBlank()) {
                                        Text(
                                            formatDateTime(last.createdAt),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        list.size.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = BrandGoldSoft
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    IconButton(onClick = { openThread = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("رجوع"))
                    }
                    Text(
                        openThread?.let { contactNames[it] } ?: ltr(openThread.orEmpty()),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 72.dp)
                ) {
                    items(threadMessages) { msg ->
                        val isIncoming = msg.direction.equals("in", true) || msg.direction.equals("inbound", true)
                        var expanded by remember(msg.text) { mutableStateOf(false) }
                        val otp = if (isIncoming) extractOtp(msg.text) else null
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (isIncoming) BrandGold.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (isIncoming) "📩 ${tr("واردة من")} ${ltr(displayNumber(msg.counterparty))}"
                                        else "📤 ${tr("صادرة إلى")} ${ltr(displayNumber(msg.counterparty))}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isIncoming) BrandGoldSoft else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { copyToClipboard(ctx, "sms", msg.text) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ"), modifier = Modifier.size(16.dp))
                                    }
                                }
                                if (otp != null) {
                                    OtpCodeBlock(
                                        code = otp,
                                        onCopy = {
                                            copyToClipboard(ctx, "otp", otp)
                                            Toast.makeText(ctx, tr("تم نسخ الرمز"), Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                    TextButton(onClick = { expanded = !expanded }) {
                                        Text(
                                            if (expanded) tr("إخفاء الرسالة") else tr("عرض الرسالة كاملة"),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = BrandGoldSoft
                                        )
                                    }
                                    if (expanded) {
                                        Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                } else {
                                    Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                }
                                if (msg.createdAt.isNotBlank()) {
                                    Text(
                                        formatDateTime(msg.createdAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { composeOpen = true },
            containerColor = BrandGold,
            contentColor = BrandInk,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.align(Alignment.BottomStart).padding(bottom = 8.dp)
        ) {
            Icon(Icons.Filled.Create, contentDescription = tr("رسالة جديدة"))
        }
    }

    if (pickerOpen) {
        val filteredPick = pickerContacts.filter { c ->
            pickerQuery.isBlank() || c.name.contains(pickerQuery, true) || c.phone.contains(pickerQuery)
        }
        AlertDialog(
            onDismissRequest = { pickerOpen = false; pickerQuery = "" },
            title = { Text(tr("اختر من جهات الاتصال"), fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = pickerQuery,
                        onValueChange = { pickerQuery = it },
                        singleLine = true,
                        placeholder = { Text(tr("بحث بالاسم أو الرقم…")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (filteredPick.isEmpty()) {
                        Text(tr("لا توجد جهات مطابقة"), style = MaterialTheme.typography.bodySmall)
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                        items(filteredPick) { person ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        // Fills the recipient field with the chosen number and closes the picker.
                                        toPhone = person.phone.filter { ch -> ch.isDigit() || ch == '+' }
                                        pickerOpen = false
                                        pickerQuery = ""
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                            ) {
                                Text(person.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    ltr(person.phone),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickerOpen = false; pickerQuery = "" }) { Text(tr("إغلاق")) }
            }
        )
    }

    if (composeOpen) {
        val toastContext = LocalContext.current
        // Tells the user exactly what is missing instead of a silently disabled button.
        val sendBlocker: String? = when {
            ownedNumbers.isEmpty() -> null
            selectedFrom.isBlank() -> tr("اختر الرقم المرسل أولاً")
            toPhone.isBlank() -> tr("أدخل رقم المستلم")
            !validRecipient -> tr("أدخل الرقم بالصيغة الدولية، مثل +12025550143")
            smsText.isBlank() -> tr("اكتب نص الرسالة")
            else -> null
        }
        AlertDialog(
            onDismissRequest = { if (!sending) { composeOpen = false; onClearInitialRecipient() } },
            title = { Text(tr("رسالة SMS دولية"), fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (ownedNumbers.isEmpty()) {
                        Text(
                            tr("لا تملك أي رقم نشط بعد. اشترِ رقماً أولاً لإرسال SMS."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        Text(tr("من"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            ownedNumbers.forEach { item ->
                                val sel = selectedFrom == item.phoneNumber
                                FilterChip(
                                    selected = sel,
                                    onClick = { selectedFrom = item.phoneNumber },
                                    label = { Text(ltr(item.phoneNumber), fontWeight = FontWeight.Bold) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = toPhone,
                        onValueChange = { toPhone = it.filter { c -> c.isDigit() || c == '+' } },
                        label = { Text(tr("رقم المستلم (مثل +12025550143)")) },
                        trailingIcon = {
                            IconButton(onClick = {
                                if (contactsGranted) {
                                    scope.launch {
                                        pickerContacts = withContext(Dispatchers.IO) { loadDeviceContacts(ctx) }
                                        pickerOpen = true
                                    }
                                } else {
                                    pendingPicker = true
                                    contactsLauncher.launch(contactsPermission)
                                }
                            }) {
                                Icon(Icons.Filled.Contacts, contentDescription = tr("اختر من جهات الاتصال"))
                            }
                        },
                        textStyle = LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                        isError = toPhone.isNotBlank() && !validRecipient,
                        supportingText = {
                            if (toPhone.isNotBlank() && !validRecipient) Text(tr("صيغة الرقم غير صحيحة"))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = smsText,
                        onValueChange = { smsText = it.take(1600) },
                        label = { Text(tr("نص الرسالة")) },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${smsText.length} / 1600 • ${smsSegmentCount(smsText)} ${tr("رسالة")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (smsText.length >= 1600) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (sendBlocker != null && !sending) {
                        Text(sendBlocker, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    statusMsg?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                if (ownedNumbers.isNotEmpty()) {
                    Button(
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NumberOneColors.GoldMid,
                            contentColor = NumberOneColors.InkOnGold,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        enabled = !sending && selectedFrom.isNotBlank() && validRecipient && smsText.isNotBlank(),
                        onClick = {
                            sending = true
                            statusMsg = null
                            scope.launch {
                                TelnyxClient.sendSms(selectedFrom, recipient, smsText)
                                    .onSuccess {
                                        sending = false
                                        smsText = ""
                                        composeOpen = false
                                        onClearInitialRecipient()
                                        Toast.makeText(toastContext, tr("تم إرسال الرسالة"), Toast.LENGTH_SHORT).show()
                                        onRefreshAll()
                                    }
                                    .onFailure { err ->
                                        sending = false
                                        statusMsg = sendErrorMessage(err)
                                    }
                            }
                        }
                    ) {
                        Text(if (sending) tr("جاري الإرسال...") else tr("إرسال الآن"))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { if (!sending) { composeOpen = false; onClearInitialRecipient() } },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                ) {
                    Text(tr("إلغاء"), fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

/**
 * Number of SMS parts the text will be billed as. Arabic (any non-ASCII character) uses UCS-2:
 * 70 characters fit one part and 67 per part when split. Plain Latin text uses GSM-7: 160 and 153.
 */
internal fun smsSegmentCount(text: String): Int {
    if (text.isEmpty()) return 1
    val unicode = text.any { it.code > 127 }
    val single = if (unicode) 70 else 160
    val multi = if (unicode) 67 else 153
    return if (text.length <= single) 1 else (text.length + multi - 1) / multi
}
