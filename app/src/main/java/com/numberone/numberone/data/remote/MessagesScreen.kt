package com.numberone.numberone.data.remote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.contacts.ContactNameResolver
import com.numberone.numberone.core.localization.*
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.core.util.parseInstantOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

// ---------------------------------------------------------------------------
// Messages: phone-style chat threads.
// List of conversations grouped by number → tap → full bubble chat with a reply bar.
// ---------------------------------------------------------------------------

private val E164_REGEX = Regex("""^\+[1-9]\d{6,14}$""")
private const val MAX_SMS_CHARS = 1600

/** Gold hairline for the OTP plate, incoming bubbles and avatars. */
private val OtpEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldLight.copy(alpha = 0.55f), NumberOneColors.GoldDeep.copy(alpha = 0.35f))
)

/** Gold wash over the card gradient, used behind the OTP code. */
private val OtpTintBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldMid.copy(alpha = 0.18f), NumberOneColors.Onyx)
)

/** Quiet edge for unfocused inputs and list surfaces. */
private val QuietEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldDeep.copy(alpha = 0.45f), NumberOneColors.DarkBorder)
)

// ----------------------------- Models --------------------------------------

private enum class SendState { SENDING, SENT, FAILED }

/** A message the user just sent, shown instantly until the server copy arrives. */
private data class LocalSend(
    val id: Long,
    val key: String,
    val from: String,
    val text: String,
    val state: SendState,
    val error: String? = null,
    val at: Instant = Instant.now()
)

/** One bubble in a chat, built from either a server message or a local send. */
private data class ChatLine(
    val text: String,
    val incoming: Boolean,
    val createdAt: String,
    val instant: Instant?,
    val local: LocalSend? = null
)

/** One row of the conversations list. */
private data class ThreadSummary(
    val key: String,
    val lastText: String,
    val lastIncoming: Boolean,
    val lastInstant: Instant?,
    val lastCreatedAt: String,
    val count: Int
)

private fun LocalSend.toLine() = ChatLine(text = text, incoming = false, createdAt = "", instant = at, local = this)

// ----------------------------- Helpers -------------------------------------

private fun isIncomingDirection(direction: String): Boolean =
    direction.equals("in", true) || direction.equals("inbound", true)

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

/** Conversation key: named senders (letters) stay as written, numbers get the display fix. */
private fun threadKey(raw: String): String {
    val t = raw.trim()
    return if (t.any { it.isLetter() }) t else displayNumber(t)
}

private fun chatClockTime(instant: Instant?): String =
    instant?.atZone(ZoneId.systemDefault())
        ?.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()))
        .orEmpty()

/** Phone-style time for the list: clock today, "أمس", weekday this week, date otherwise. */
private fun chatListTime(instant: Instant?, raw: String): String {
    if (instant == null) return if (raw.isBlank()) "" else formatDateTime(raw)
    val zone = ZoneId.systemDefault()
    val day = instant.atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when {
        day == today -> chatClockTime(instant)
        day == today.minusDays(1) -> tr("أمس")
        day.isAfter(today.minusDays(7)) -> day.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()))
        else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(Locale.getDefault()))
    }
}

private fun chatDayLabel(day: LocalDate): String {
    val today = LocalDate.now(ZoneId.systemDefault())
    return when (day) {
        today -> tr("اليوم")
        today.minusDays(1) -> tr("أمس")
        else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()))
    }
}

private fun lineDay(line: ChatLine): LocalDate? =
    line.instant?.atZone(ZoneId.systemDefault())?.toLocalDate()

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

// ----------------------------- Entry point ---------------------------------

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
    val ownedNumbers = offer?.numbers.orEmpty().mapNotNull { it.phoneNumber }.filter { it.isNotBlank() }
    val messages = activity?.messages.orEmpty()

    // Sending line: kept if still owned, otherwise the first owned number.
    var selectedFrom by rememberSaveable { mutableStateOf("") }
    val effectiveFrom = ownedNumbers.firstOrNull { it == selectedFrom } ?: ownedNumbers.firstOrNull().orEmpty()

    // null = conversations list, otherwise the open conversation key.
    var openThread: String? by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<List<LocalSend>>(emptyList()) }

    // New chat + contacts picker.
    var newChatOpen by remember { mutableStateOf(false) }
    var newChatNumber by remember { mutableStateOf("") }
    var newChatError by remember { mutableStateOf<String?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var pickerContacts by remember { mutableStateOf<List<PhoneContactItem>>(emptyList()) }
    var pickerQuery by remember { mutableStateOf("") }
    var pendingPicker by remember { mutableStateOf(false) }

    val contactsPermission = android.Manifest.permission.READ_CONTACTS
    var contactsGranted by remember { mutableStateOf(ContactNameResolver.hasPermission(ctx)) }

    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        contactsGranted = granted
        if (granted && pendingPicker) {
            scope.launch {
                pickerContacts = withContext(Dispatchers.IO) { loadDeviceContacts(ctx) }
                pickerOpen = true
            }
        }
        pendingPicker = false
    }

    fun openPicker() {
        if (contactsGranted) {
            scope.launch {
                pickerContacts = withContext(Dispatchers.IO) { loadDeviceContacts(ctx) }
                pickerOpen = true
            }
        } else {
            pendingPicker = true
            contactsLauncher.launch(contactsPermission)
        }
    }

    fun closeNewChat() {
        newChatOpen = false
        newChatNumber = ""
        newChatError = null
    }

    /** Opens the chat for [raw] when it is a valid international number, otherwise explains why. */
    fun startChat(raw: String) {
        val n = normalizeRecipient(raw.filter { it.isDigit() || it == '+' })
        if (E164_REGEX.matches(n)) {
            closeNewChat()
            openThread = threadKey(n)
        } else {
            newChatNumber = raw.filter { it.isDigit() || it == '+' }
            newChatError = tr("أدخل الرقم بالصيغة الدولية مع رمز الدولة، مثل +12025550143")
            newChatOpen = true
        }
    }

    // Server messages of the selected line, grouped into conversations (oldest → newest).
    val linesByKey: Map<String, List<ChatLine>> = remember(messages, effectiveFrom, ownedNumbers.isEmpty()) {
        messages
            .filter { msg ->
                if (ownedNumbers.isEmpty()) true else {
                    val own = if (isIncomingDirection(msg.direction)) msg.toNumber else msg.fromNumber
                    own.isNullOrBlank() || own == effectiveFrom
                }
            }
            .groupBy(
                keySelector = { threadKey(it.counterparty) },
                valueTransform = { m ->
                    ChatLine(
                        text = m.text,
                        incoming = isIncomingDirection(m.direction),
                        createdAt = m.createdAt,
                        instant = parseInstantOrNull(m.createdAt)
                    )
                }
            )
            .mapValues { (_, list) -> list.sortedBy { it.instant ?: Instant.MIN } }
    }

    fun isDelivered(p: LocalSend): Boolean =
        linesByKey[p.key].orEmpty().any { !it.incoming && it.text.trim() == p.text }

    // Local bubbles disappear once the same message comes back from the server.
    val visiblePending = pending.filter { it.state == SendState.FAILED || !isDelivered(it) }
    LaunchedEffect(linesByKey) {
        pending = pending.filterNot { it.state == SendState.SENT && isDelivered(it) }
    }

    val threads: List<ThreadSummary> = (linesByKey.keys + visiblePending.map { it.key })
        .distinct()
        .mapNotNull { key ->
            val server = linesByKey[key].orEmpty()
            val all = server + visiblePending.filter { it.key == key }.map { it.toLine() }
            val last = all.maxByOrNull { it.instant ?: Instant.MIN } ?: return@mapNotNull null
            ThreadSummary(key, last.text, last.incoming, last.instant, last.createdAt, all.size)
        }
        .sortedByDescending { it.lastInstant ?: Instant.MIN }

    val threadKeys = threads.map { it.key }
    val contactNames by produceState(emptyMap<String, String>(), threadKeys, openThread, contactsGranted) {
        value = if (!contactsGranted) emptyMap() else withContext(Dispatchers.IO) {
            (threadKeys + listOfNotNull(openThread)).distinct().mapNotNull { n ->
                ContactNameResolver.lookup(ctx, n)?.let { n to it }
            }.toMap()
        }
    }

    fun sendNow(key: String, text: String, retryOf: LocalSend? = null) {
        val clean = text.trim()
        if (clean.isBlank() || effectiveFrom.isBlank()) return
        val item = retryOf?.copy(state = SendState.SENDING, error = null, from = effectiveFrom, at = Instant.now())
            ?: LocalSend(id = System.nanoTime(), key = key, from = effectiveFrom, text = clean, state = SendState.SENDING)
        pending = if (retryOf != null) pending.map { if (it.id == item.id) item else it } else pending + item
        scope.launch {
            TelnyxClient.sendSms(item.from, item.key, item.text)
                .onSuccess {
                    pending = pending.map { if (it.id == item.id) it.copy(state = SendState.SENT) else it }
                    onRefreshAll()
                }
                .onFailure { err ->
                    pending = pending.map {
                        if (it.id == item.id) it.copy(state = SendState.FAILED, error = sendErrorMessage(err)) else it
                    }
                }
        }
    }

    // Deep link from elsewhere in the app: open that number's chat straight away.
    LaunchedEffect(initialRecipient) {
        val raw = initialRecipient
        if (!raw.isNullOrBlank()) {
            startChat(raw)
            onClearInitialRecipient()
        }
    }
    LaunchedEffect(Unit) { onRefreshAll() }
    BackHandler(enabled = openThread != null) { openThread = null }

    val copyText: (String) -> Unit = { text ->
        copyToClipboard(ctx, "sms", text)
        Toast.makeText(ctx, tr("تم نسخ الرسالة"), Toast.LENGTH_SHORT).show()
    }
    val copyOtp: (String) -> Unit = { code ->
        copyToClipboard(ctx, "otp", code)
        Toast.makeText(ctx, tr("تم نسخ الرمز"), Toast.LENGTH_SHORT).show()
    }

    val current = openThread
    if (current == null) {
        ThreadListScreen(
            ownedNumbers = ownedNumbers,
            selectedFrom = effectiveFrom,
            onSelectFrom = { selectedFrom = it },
            onCopyNumber = {
                copyToClipboard(ctx, "number", it)
                Toast.makeText(ctx, tr("تم نسخ الرقم"), Toast.LENGTH_SHORT).show()
            },
            threads = threads,
            names = contactNames,
            contactsGranted = contactsGranted,
            onEnableContacts = { contactsLauncher.launch(contactsPermission) },
            onOpenThread = { openThread = it },
            onNewChat = { newChatOpen = true },
            onRefresh = onRefreshAll,
            onLegacy = onOpenLegacySmsInbox
        )
    } else {
        val lines = linesByKey[current].orEmpty() +
            visiblePending.filter { it.key == current }.sortedBy { it.at }.map { it.toLine() }
        val blocker = when {
            ownedNumbers.isEmpty() -> tr("امتلك رقماً خاصاً لتتمكن من الرد من هنا")
            !E164_REGEX.matches(current) -> tr("هذا المرسل لا يستقبل الردود")
            else -> null
        }
        ChatScreen(
            key = current,
            name = contactNames[current],
            ownedNumbers = ownedNumbers,
            from = effectiveFrom,
            onSelectFrom = { selectedFrom = it },
            lines = lines,
            replyBlocker = blocker,
            onSend = { text -> sendNow(current, text) },
            onRetry = { p -> sendNow(p.key, p.text, retryOf = p) },
            onDiscard = { p -> pending = pending.filterNot { it.id == p.id } },
            onBack = { openThread = null },
            onCopyNumber = {
                copyToClipboard(ctx, "number", current)
                Toast.makeText(ctx, tr("تم نسخ الرقم"), Toast.LENGTH_SHORT).show()
            },
            onCopyText = copyText,
            onCopyOtp = copyOtp
        )
    }

    if (newChatOpen) {
        NewChatDialog(
            number = newChatNumber,
            onNumberChange = { newChatNumber = it.filter { c -> c.isDigit() || c == '+' }.take(16); newChatError = null },
            error = newChatError,
            ownedNumbers = ownedNumbers,
            selectedFrom = effectiveFrom,
            onSelectFrom = { selectedFrom = it },
            onPickContact = { openPicker() },
            onStart = { startChat(newChatNumber) },
            onDismiss = { closeNewChat() }
        )
    }

    if (pickerOpen) {
        ContactPickerDialog(
            contacts = pickerContacts,
            query = pickerQuery,
            onQueryChange = { pickerQuery = it },
            onPick = { person ->
                pickerOpen = false
                pickerQuery = ""
                startChat(person.phone)
            },
            onDismiss = { pickerOpen = false; pickerQuery = "" }
        )
    }
}

// ----------------------------- Conversations list --------------------------

@Composable
private fun ThreadListScreen(
    ownedNumbers: List<String>,
    selectedFrom: String,
    onSelectFrom: (String) -> Unit,
    onCopyNumber: (String) -> Unit,
    threads: List<ThreadSummary>,
    names: Map<String, String>,
    contactsGranted: Boolean,
    onEnableContacts: () -> Unit,
    onOpenThread: (String) -> Unit,
    onNewChat: () -> Unit,
    onRefresh: () -> Unit,
    onLegacy: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr("الرسائل"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                    color = NumberOneColors.Ivory,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onLegacy) {
                    Text(tr("السجل القديم"), style = MaterialTheme.typography.labelMedium, color = NumberOneColors.GoldMid)
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = tr("تحديث"), tint = NumberOneColors.Champagne)
                }
            }

            if (ownedNumbers.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                SenderChips(ownedNumbers, selectedFrom, onSelectFrom, onCopyNumber)
            }

            if (!contactsGranted && threads.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                RoyalCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                tr("أظهر أسماء جهات الاتصال"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = NumberOneColors.Ivory
                            )
                            Text(
                                tr("تُقرأ الأسماء من جهازك لعرضها بجانب الأرقام فقط، ولا تُرسل إلى الخادم."),
                                style = MaterialTheme.typography.bodySmall,
                                color = NumberOneColors.DarkMutedText
                            )
                        }
                        TextButton(onClick = onEnableContacts) {
                            Text(tr("تفعيل"), fontWeight = FontWeight.Bold, color = NumberOneColors.GoldLight)
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (threads.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(bottom = 96.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .clip(CircleShape)
                            .background(NumberOneColors.CardGradient)
                            .border(1.dp, OtpEdgeBrush, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Message,
                            null,
                            tint = NumberOneColors.GoldMid,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        tr("لا توجد محادثات بعد"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = NumberOneColors.Ivory
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tr("كل رسالة تصل إلى رقمك الخاص أو ترسلها منه تظهر هنا كمحادثة أنيقة ومنظمة."),
                        style = MaterialTheme.typography.bodySmall,
                        color = NumberOneColors.DarkMutedText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(20.dp))
                    RoyalButton(
                        text = tr("ابدأ محادثة جديدة"),
                        onClick = onNewChat,
                        modifier = Modifier.widthIn(max = 260.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 104.dp)
                ) {
                    items(threads, key = { it.key }) { t ->
                        ThreadRow(t, names[t.key], onClick = { onOpenThread(t.key) })
                        HorizontalDivider(
                            color = NumberOneColors.DarkBorder.copy(alpha = 0.6f),
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 66.dp)
                        )
                    }
                }
            }
        }

        if (threads.isNotEmpty()) {
            val fabShape = RoundedCornerShape(18.dp)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
                    .shadow(12.dp, fabShape, ambientColor = NumberOneColors.GoldMid, spotColor = NumberOneColors.GoldMid)
                    .clip(fabShape)
                    .background(NumberOneColors.GoldGradient)
                    .border(1.dp, Color.White.copy(alpha = 0.22f), fabShape)
                    .clickable(onClick = onNewChat)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.Create, contentDescription = null, tint = NumberOneColors.InkOnGold, modifier = Modifier.size(20.dp))
                Text(tr("محادثة جديدة"), color = NumberOneColors.InkOnGold, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SenderChips(
    ownedNumbers: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    onCopy: (String) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
    ) {
        ownedNumbers.forEach { n ->
            val active = n == selected
            val shape = RoundedCornerShape(14.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(shape)
                    .background(if (active) NumberOneColors.GoldGradient else NumberOneColors.CardGradient)
                    .border(1.dp, if (active) SolidColor(Color.White.copy(alpha = 0.22f)) else QuietEdgeBrush, shape)
                    .clickable { onSelect(n) }
                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
            ) {
                Text(
                    ltr(n),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (active) NumberOneColors.InkOnGold else NumberOneColors.Champagne
                )
                Icon(
                    Icons.Filled.ContentCopy,
                    contentDescription = tr("نسخ الرقم"),
                    tint = if (active) NumberOneColors.InkOnGold else NumberOneColors.GoldMid,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .clickable { onCopy(n) }
                        .padding(4.dp)
                )
            }
        }
    }
}

@Composable
private fun ThreadAvatar(name: String?, size: Int) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, OtpEdgeBrush, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val initial = name?.trim()?.firstOrNull { it.isLetter() }?.uppercaseChar()
        if (initial != null) {
            Text(
                initial.toString(),
                color = NumberOneColors.Champagne,
                fontWeight = FontWeight.Black,
                fontSize = (size * 0.4f).sp
            )
        } else {
            Icon(Icons.Filled.Person, null, tint = NumberOneColors.GoldMid, modifier = Modifier.size((size * 0.5f).dp))
        }
    }
}

@Composable
private fun ThreadRow(t: ThreadSummary, name: String?, onClick: () -> Unit) {
    val otp = if (t.lastIncoming) extractOtp(t.lastText) else null
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 2.dp)
    ) {
        ThreadAvatar(name, 50)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name ?: ltr(t.key),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = NumberOneColors.Ivory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    chatListTime(t.lastInstant, t.lastCreatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (t.lastIncoming) NumberOneColors.GoldMid else NumberOneColors.DarkMutedText
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        otp != null -> tr("رمز التحقق") + ": " + otp
                        t.lastIncoming -> t.lastText
                        else -> tr("أنت") + ": " + t.lastText
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (otp != null) NumberOneColors.GoldLight else NumberOneColors.DarkMutedText,
                    fontWeight = if (otp != null) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(NumberOneColors.GoldMid.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        t.count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = NumberOneColors.GoldLight
                    )
                }
            }
        }
    }
}

// ----------------------------- Chat ----------------------------------------

@Composable
private fun ChatScreen(
    key: String,
    name: String?,
    ownedNumbers: List<String>,
    from: String,
    onSelectFrom: (String) -> Unit,
    lines: List<ChatLine>,
    replyBlocker: String?,
    onSend: (String) -> Unit,
    onRetry: (LocalSend) -> Unit,
    onDiscard: (LocalSend) -> Unit,
    onBack: () -> Unit,
    onCopyNumber: () -> Unit,
    onCopyText: (String) -> Unit,
    onCopyOtp: (String) -> Unit
) {
    var draft by rememberSaveable(key) { mutableStateOf("") }
    val listState = rememberLazyListState()
    val newestFirst = lines.asReversed()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(0)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(NumberOneColors.DarkSurfaceLow)
                .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("رجوع"), tint = NumberOneColors.Champagne)
            }
            ThreadAvatar(name, 40)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    name ?: ltr(key),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = NumberOneColors.Ivory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (name != null) {
                    Text(ltr(key), style = MaterialTheme.typography.labelSmall, color = NumberOneColors.DarkMutedText)
                }
                if (ownedNumbers.isNotEmpty()) {
                    SenderPicker(ownedNumbers, from, onSelectFrom)
                }
            }
            IconButton(onClick = onCopyNumber) {
                Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ الرقم"), tint = NumberOneColors.GoldMid, modifier = Modifier.size(20.dp))
            }
        }
        HorizontalDivider(color = NumberOneColors.DarkBorder, thickness = 0.5.dp)

        // Messages
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (lines.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Message, null, tint = NumberOneColors.GoldMid.copy(alpha = 0.7f), modifier = Modifier.size(44.dp))
                    Text(
                        tr("ابدأ المحادثة بكتابة رسالتك الأولى"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NumberOneColors.DarkMutedText,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)
                ) {
                    itemsIndexed(newestFirst) { index, line ->
                        val older = newestFirst.getOrNull(index + 1)
                        val day = lineDay(line)
                        val showDay = day != null && (older == null || lineDay(older) != day)
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (showDay && day != null) DayChip(chatDayLabel(day))
                            ChatBubble(
                                line = line,
                                onCopyText = onCopyText,
                                onCopyOtp = onCopyOtp,
                                onRetry = { line.local?.let(onRetry) },
                                onDiscard = { line.local?.let(onDiscard) }
                            )
                        }
                    }
                }
            }
        }

        ChatComposer(
            draft = draft,
            onDraftChange = { draft = it.take(MAX_SMS_CHARS) },
            blocker = replyBlocker,
            canSend = from.isNotBlank(),
            onSend = {
                onSend(draft)
                draft = ""
            }
        )
    }
}

@Composable
private fun SenderPicker(ownedNumbers: List<String>, from: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = ownedNumbers.size > 1) { open = true }
                .padding(vertical = 2.dp)
        ) {
            Text(
                tr("عبر") + " " + ltr(from),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = NumberOneColors.GoldMid
            )
            if (ownedNumbers.size > 1) {
                Icon(Icons.Filled.ArrowDropDown, null, tint = NumberOneColors.GoldMid, modifier = Modifier.size(16.dp))
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.background(NumberOneColors.Onyx)
        ) {
            ownedNumbers.forEach { n ->
                DropdownMenuItem(
                    text = { Text(ltr(n), color = NumberOneColors.Ivory, fontWeight = FontWeight.SemiBold) },
                    onClick = { onSelect(n); open = false },
                    trailingIcon = {
                        if (n == from) Icon(Icons.Filled.Check, null, tint = NumberOneColors.GoldMid)
                    }
                )
            }
        }
    }
}

@Composable
private fun DayChip(label: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = NumberOneColors.DarkMutedText,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(NumberOneColors.Graphite.copy(alpha = 0.8f))
                .padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}

/**
 * The verification code, shown as a gold-edged plate with one prominent gold button.
 * One tap copies the code and confirms with a short toast.
 */
@Composable
private fun OtpCodeBlock(code: String, onCopy: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(OtpTintBrush)
            .border(1.dp, OtpEdgeBrush, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatBubble(
    line: ChatLine,
    onCopyText: (String) -> Unit,
    onCopyOtp: (String) -> Unit,
    onRetry: () -> Unit,
    onDiscard: () -> Unit
) {
    val incoming = line.incoming
    val otp = if (incoming) extractOtp(line.text) else null
    var expanded by remember(line.text, line.createdAt) { mutableStateOf(false) }
    val shape = if (incoming) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    }
    val local = line.local
    val failed = local?.state == SendState.FAILED

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (incoming) Arrangement.Start else Arrangement.End
    ) {
        Column(
            horizontalAlignment = if (incoming) Alignment.Start else Alignment.End,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(shape)
                    .background(if (incoming) NumberOneColors.CardGradient else NumberOneColors.GoldGradient)
                    .border(
                        1.dp,
                        when {
                            failed -> SolidColor(NumberOneColors.DangerOnDark)
                            incoming -> OtpEdgeBrush
                            else -> SolidColor(Color.White.copy(alpha = 0.20f))
                        },
                        shape
                    )
                    .combinedClickable(
                        onClick = { if (otp != null) expanded = !expanded },
                        onLongClick = { onCopyText(line.text) }
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (otp != null) {
                    OtpCodeBlock(code = otp, onCopy = { onCopyOtp(otp) })
                    Text(
                        if (expanded) tr("إخفاء الرسالة") else tr("عرض الرسالة كاملة"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NumberOneColors.GoldMid,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { expanded = !expanded }
                            .padding(vertical = 2.dp)
                    )
                    if (expanded) {
                        Text(line.text, style = MaterialTheme.typography.bodyMedium, color = NumberOneColors.Ivory)
                    }
                } else {
                    Text(
                        line.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (incoming) NumberOneColors.Ivory else NumberOneColors.InkOnGold
                    )
                }
            }

            // Time + delivery state under the bubble
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                val time = chatClockTime(line.instant)
                if (time.isNotBlank() && local?.state != SendState.SENDING) {
                    Text(time, style = MaterialTheme.typography.labelSmall, color = NumberOneColors.DarkMutedText)
                }
                when (local?.state) {
                    SendState.SENDING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            strokeWidth = 1.5.dp,
                            color = NumberOneColors.GoldMid
                        )
                        Text(tr("جاري الإرسال…"), style = MaterialTheme.typography.labelSmall, color = NumberOneColors.DarkMutedText)
                    }
                    SendState.FAILED -> Unit
                    else -> {
                        if (!incoming) {
                            Icon(Icons.Filled.Check, contentDescription = tr("تم الإرسال"), tint = NumberOneColors.GoldMid, modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }

            if (failed && local != null) {
                Text(
                    local.error ?: tr("تعذر إرسال الرسالة"),
                    style = MaterialTheme.typography.labelSmall,
                    color = NumberOneColors.DangerOnDark,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text(
                        tr("إعادة المحاولة"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NumberOneColors.GoldLight,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onRetry).padding(2.dp)
                    )
                    Text(
                        tr("حذف"),
                        style = MaterialTheme.typography.labelMedium,
                        color = NumberOneColors.DarkMutedText,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onDiscard).padding(2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatComposer(
    draft: String,
    onDraftChange: (String) -> Unit,
    blocker: String?,
    canSend: Boolean,
    onSend: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(NumberOneColors.DarkSurfaceLow)
            .imePadding()
    ) {
        HorizontalDivider(color = NumberOneColors.DarkBorder, thickness = 0.5.dp)
        if (blocker != null) {
            Text(
                blocker,
                style = MaterialTheme.typography.bodySmall,
                color = NumberOneColors.DarkMutedText,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)
            )
        } else {
            ComposerInput(draft, onDraftChange, canSend, onSend)
        }
    }
}

@Composable
private fun ComposerInput(
    draft: String,
    onDraftChange: (String) -> Unit,
    canSend: Boolean,
    onSend: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        val fieldShape = RoundedCornerShape(24.dp)
        val active = canSend && draft.isNotBlank()

        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(fieldShape)
                    .background(NumberOneColors.CardGradient)
                    .border(1.dp, if (focused) NumberOneColors.GoldGradient else QuietEdgeBrush, fieldShape)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (draft.isEmpty()) {
                    Text(tr("اكتب رسالة…"), style = MaterialTheme.typography.bodyLarge, color = NumberOneColors.DarkMutedText)
                }
                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    maxLines = 5,
                    interactionSource = interaction,
                    cursorBrush = SolidColor(NumberOneColors.GoldMid),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = NumberOneColors.Ivory),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .shadow(if (active) 8.dp else 0.dp, CircleShape, ambientColor = NumberOneColors.GoldMid, spotColor = NumberOneColors.GoldMid)
                    .clip(CircleShape)
                    .background(if (active) NumberOneColors.GoldGradient else SolidColor(NumberOneColors.Graphite))
                    .clickable(enabled = active, onClick = onSend),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = tr("إرسال"),
                    tint = if (active) NumberOneColors.InkOnGold else NumberOneColors.DarkMutedText,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        if (draft.isNotEmpty()) {
            Text(
                "${draft.length} / $MAX_SMS_CHARS • ${smsSegmentCount(draft)} ${tr("رسالة")}",
                style = MaterialTheme.typography.labelSmall,
                color = if (draft.length >= MAX_SMS_CHARS) NumberOneColors.DangerOnDark else NumberOneColors.DarkMutedText,
                modifier = Modifier.padding(start = 26.dp, bottom = 8.dp)
            )
        }
    }
}

// ----------------------------- Dialogs -------------------------------------

@Composable
private fun NewChatDialog(
    number: String,
    onNumberChange: (String) -> Unit,
    error: String?,
    ownedNumbers: List<String>,
    selectedFrom: String,
    onSelectFrom: (String) -> Unit,
    onPickContact: () -> Unit,
    onStart: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NumberOneColors.Onyx,
        shape = RoundedCornerShape(24.dp),
        title = { Text(tr("محادثة جديدة"), fontWeight = FontWeight.Black, color = NumberOneColors.Ivory) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PhoneNumberField(
                    value = number,
                    onValueChange = onNumberChange,
                    isError = error != null,
                    onPickContact = onPickContact
                )
                Text(
                    error ?: tr("اكتب الرقم بالصيغة الدولية مع رمز الدولة"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error != null) NumberOneColors.DangerOnDark else NumberOneColors.DarkMutedText
                )

                val rowShape = RoundedCornerShape(14.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rowShape)
                        .background(NumberOneColors.CardGradient)
                        .border(1.dp, QuietEdgeBrush, rowShape)
                        .clickable(onClick = onPickContact)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Filled.Contacts, null, tint = NumberOneColors.GoldMid)
                    Text(
                        tr("اختر من جهات الاتصال"),
                        fontWeight = FontWeight.SemiBold,
                        color = NumberOneColors.Champagne
                    )
                }

                if (ownedNumbers.size > 1) {
                    Text(tr("الإرسال من"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = NumberOneColors.DarkMutedText)
                    SenderChips(ownedNumbers, selectedFrom, onSelectFrom, onCopy = {})
                } else if (ownedNumbers.isEmpty()) {
                    Text(
                        tr("امتلك رقماً خاصاً لتتمكن من إرسال الرسائل."),
                        style = MaterialTheme.typography.bodySmall,
                        color = NumberOneColors.WarningOnDark
                    )
                }

                RoyalButton(text = tr("بدء المحادثة"), onClick = onStart, enabled = number.isNotBlank())
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("إلغاء"), color = NumberOneColors.DarkMutedText, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

/** Gold-edged phone input. Numbers are always laid out left-to-right so "+" stays in front. */
@Composable
private fun PhoneNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean,
    onPickContact: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(16.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(
                1.dp,
                when {
                    isError -> SolidColor(NumberOneColors.DangerOnDark)
                    focused -> NumberOneColors.GoldGradient
                    else -> QuietEdgeBrush
                },
                shape
            )
            .padding(start = 16.dp, end = 4.dp)
    ) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    ltr("+12025550143"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = NumberOneColors.DarkMutedText
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                interactionSource = interaction,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                cursorBrush = SolidColor(NumberOneColors.GoldMid),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = NumberOneColors.Ivory,
                    textDirection = TextDirection.Ltr,
                    fontWeight = FontWeight.SemiBold
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
        IconButton(onClick = onPickContact) {
            Icon(Icons.Filled.Contacts, contentDescription = tr("اختر من جهات الاتصال"), tint = NumberOneColors.GoldMid)
        }
    }
}

@Composable
private fun ContactPickerDialog(
    contacts: List<PhoneContactItem>,
    query: String,
    onQueryChange: (String) -> Unit,
    onPick: (PhoneContactItem) -> Unit,
    onDismiss: () -> Unit
) {
    val filtered = contacts.filter { c ->
        query.isBlank() || c.name.contains(query, true) || c.phone.contains(query)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NumberOneColors.Onyx,
        shape = RoundedCornerShape(24.dp),
        title = { Text(tr("جهات الاتصال"), fontWeight = FontWeight.Black, color = NumberOneColors.Ivory) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text(tr("بحث بالاسم أو الرقم…")) },
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NumberOneColors.GoldMid,
                        unfocusedBorderColor = NumberOneColors.DarkBorder,
                        cursorColor = NumberOneColors.GoldMid,
                        focusedTextColor = NumberOneColors.Ivory,
                        unfocusedTextColor = NumberOneColors.Ivory
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (filtered.isEmpty()) {
                    Text(tr("لا توجد جهات مطابقة"), style = MaterialTheme.typography.bodySmall, color = NumberOneColors.DarkMutedText)
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    items(filtered) { person ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onPick(person) }
                                .padding(vertical = 10.dp, horizontal = 4.dp)
                        ) {
                            ThreadAvatar(person.name, 38)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    person.name,
                                    fontWeight = FontWeight.Bold,
                                    color = NumberOneColors.Ivory,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(ltr(person.phone), style = MaterialTheme.typography.bodySmall, color = NumberOneColors.DarkMutedText)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("إغلاق"), color = NumberOneColors.DarkMutedText, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
