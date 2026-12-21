package com.numberone.numberone.presentation.screens.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.components.dangerColor
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.support.SupportDataSource
import com.numberone.numberone.data.remote.support.SupportMessageDto
import com.numberone.numberone.data.remote.support.SupportThreadDto
import com.numberone.numberone.presentation.screens.support.ChatComposer
import com.numberone.numberone.presentation.screens.support.ChatEntryView
import com.numberone.numberone.presentation.screens.support.PresenceLine
import com.numberone.numberone.presentation.screens.support.chatEntries
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Admin support inbox: conversation list (newest first, unread badges) and, when opened, a real
 * bubble timeline with customer presence, a gold send button and a close action. Refreshes every 2 seconds.
 */
@Composable
fun AdminSupportCard() {
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    var threads by remember { mutableStateOf<List<SupportThreadDto>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<SupportMessageDto>>(emptyList()) }
    var customerOnline by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Inbox refresh every 2 seconds, plus the admin heartbeat.
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            try {
                threads = SupportDataSource.adminThreads()
                error = null
            } catch (e: Exception) {
                error = tr("تعذّر تحميل المحادثات")
            }
            if (tick % 10 == 0) runCatching { SupportDataSource.heartbeat() }
            tick++
            delay(2_000)
        }
    }

    // Open conversation: messages, read receipts and customer presence, every 2 seconds.
    LaunchedEffect(selectedId) {
        val id = selectedId ?: return@LaunchedEffect
        while (true) {
            try {
                val fresh = SupportDataSource.threadMessages(id)
                messages = fresh
                fresh.filter { it.sender_role == "user" && !it.is_read }
                    .forEach { runCatching { SupportDataSource.markRead(it.id) } }
                val uid = threads.firstOrNull { it.thread_id == id }?.thread_user_id
                customerOnline = uid != null && SupportDataSource.customerOnline(uid)
            } catch (e: Exception) {
                error = tr("تعذّر تحميل الرسائل")
            }
            delay(2_000)
        }
    }

    // Keep the newest bubble in view.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) scrollState.animateScrollTo(scrollState.maxValue)
    }

    val selected = threads.firstOrNull { it.thread_id == selectedId }

    NOCard {
        if (selected == null) {
            SectionTitle(tr("الدعم الفني"), tr("المحادثات مرتبة حسب الأحدث"))
            error?.let { Text(it, color = dangerColor(), style = MaterialTheme.typography.bodySmall) }
            if (threads.isEmpty()) {
                Text(tr("لا توجد محادثات بعد."), style = MaterialTheme.typography.bodySmall)
            }
            threads.forEach { t ->
                ThreadRow(t) {
                    messages = emptyList()
                    reply = ""
                    selectedId = t.thread_id
                }
                HorizontalDivider()
            }
        } else {
            val title = selected.customer_email ?: selected.guest_email ?: selected.thread_user_id.orEmpty()
            val isOpen = selected.thread_status == "open"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { selectedId = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("رجوع"))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (selected.thread_user_id != null) {
                        PresenceLine(online = customerOnline, onlineText = tr("العميل متصل الآن"), offlineText = tr("العميل غير متصل"))
                    }
                }
                if (isOpen) {
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                SupportDataSource.closeThread(selected.thread_id)
                                threads = SupportDataSource.adminThreads()
                            } catch (e: Exception) {
                                error = tr("تعذّر إغلاق المحادثة")
                            }
                        }
                    }) { Text(tr("إغلاق المحادثة"), color = dangerColor(), fontWeight = FontWeight.Bold) }
                } else {
                    Text(tr("مغلقة"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            error?.let { Text(it, color = dangerColor(), style = MaterialTheme.typography.bodySmall) }

            // Scrollable bubble timeline with a fixed height inside the card.
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(380.dp).padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(
                    items = chatEntries(messages),
                    key = { entry -> entry.hashCode() }
                ) { entry ->
                    ChatEntryView(entry) { it.sender_role == "admin" }
                }
            }

            if (isOpen) {
                ChatComposer(
                    draft = reply,
                    onDraft = { reply = it },
                    enabled = !sending,
                    onSend = {
                        val text = reply.trim()
                        reply = ""
                        sending = true
                        scope.launch {
                            try {
                                SupportDataSource.adminReply(selected, text)
                                messages = SupportDataSource.threadMessages(selected.thread_id)
                                threads = SupportDataSource.adminThreads()
                                error = null
                            } catch (e: Exception) {
                                reply = text
                                error = tr("تعذّر إرسال الرد")
                            } finally {
                                sending = false
                            }
                        }
                    }
                )
            } else {
                Text(
                    tr("المحادثة مغلقة. سترسل ردك كمحادثة جديدة عند الكتابة للعميل."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Inbox row: avatar initial, customer email, last message, time and unread badge. */
@Composable
private fun ThreadRow(t: SupportThreadDto, onClick: () -> Unit) {
    val title = t.customer_email ?: t.guest_email ?: t.thread_user_id.orEmpty()
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(shape = CircleShape, color = NumberOneColors.GoldMid, modifier = Modifier.size(42.dp)) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                Text(title.take(1).uppercase(), color = Color.Black, fontWeight = FontWeight.Black)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(chatTimeOf(t.last_at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    t.last_message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (t.unread_count > 0) CountPill(t.unread_count.toString(), dangerColor())
            }
        }
    }
}

/** HH:mm in the device time zone for a server timestamp (UTC). */
private fun chatTimeOf(iso: String): String = runCatching {
    val utc = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    val date = utc.parse(iso.take(19)) ?: return@runCatching ""
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(date)
}.getOrDefault("")
