package com.numberone.numberone.data.remote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.*
import kotlinx.coroutines.launch
import java.io.IOException

private val E164_REGEX = Regex("""^\+[1-9]\d{6,14}$""")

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
    var toPhone by remember(initialRecipient) { mutableStateOf(initialRecipient.orEmpty()) }
    var smsText by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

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
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 72.dp)
                ) {
                    items(messages) { msg ->
                        val isIncoming = msg.direction.equals("in", true) || msg.direction.equals("inbound", true)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (isIncoming) BrandGold.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (isIncoming) "📩 ${tr("واردة من")} ${ltr(msg.counterparty)}"
                                        else "📤 ${tr("صادرة إلى")} ${ltr(msg.counterparty)}",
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
                                Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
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

    if (composeOpen) {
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
                        Text(tr("الرقم المرسل"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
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
                        onValueChange = { toPhone = it },
                        label = { Text(tr("رقم المستلم (مثل +12025550143)")) },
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
                        "${smsText.length} / 1600",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (smsText.length >= 1600) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    statusMsg?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                if (ownedNumbers.isNotEmpty()) {
                    Button(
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
                TextButton(onClick = { if (!sending) { composeOpen = false; onClearInitialRecipient() } }) {
                    Text(tr("إلغاء"))
                }
            }
        )
    }
}
