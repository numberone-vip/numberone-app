package com.numberone.numberone.presentation.screens.support

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.support.SupportDataSource
import com.numberone.numberone.data.remote.support.SupportMessageDto
import com.numberone.numberone.data.remote.support.SupportSessionExpiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import com.numberone.numberone.core.components.NOTopBar

/** Poll interval while everything is healthy. */
private const val POLL_INTERVAL_MS = 2_000L

/** Upper bound for the poll interval after repeated failures. */
private const val MAX_BACKOFF_MS = 60_000L

// ---------------------------------------------------------------------------
// Shared chat building blocks (also used by the admin inbox).
// ---------------------------------------------------------------------------

/** One row of the timeline: either a date divider or a message bubble. */
internal data class ChatEntry(
    val key: String,
    val dayLabel: String?,
    val message: SupportMessageDto?,
    val time: String
)

private data class ChatStamp(val dayKey: String, val time: String)

/** Parses a server timestamp (UTC) and returns the local day key and HH:mm. */
private fun chatStamp(iso: String): ChatStamp {
    val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val date: Date = runCatching { utc.parse(iso.take(19)) }.getOrNull() ?: return ChatStamp("", "")
    return ChatStamp(
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date),
        SimpleDateFormat("HH:mm", Locale.US).format(date)
    )
}

private fun dayLabel(dayKey: String): String {
    if (dayKey.isEmpty()) return ""
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val today = fmt.format(Date())
    val yesterday = fmt.format(Date(System.currentTimeMillis() - 86_400_000L))
    return when (dayKey) {
        today -> tr("اليوم")
        yesterday -> tr("أمس")
        else -> dayKey
    }
}

/** Builds the timeline: a centred date divider whenever the day changes. */
internal fun chatEntries(messages: List<SupportMessageDto>): List<ChatEntry> {
    val out = mutableListOf<ChatEntry>()
    var lastDay: String? = null
    for (m in messages) {
        val stamp = chatStamp(m.created_at)
        if (stamp.dayKey.isNotEmpty() && stamp.dayKey != lastDay) {
            out += ChatEntry("day-${m.id}", dayLabel(stamp.dayKey), null, "")
            lastDay = stamp.dayKey
        }
        out += ChatEntry(m.id, null, m, stamp.time)
    }
    return out
}

@Composable
internal fun ChatEntryView(entry: ChatEntry, isMine: (SupportMessageDto) -> Boolean) {
    val label = entry.dayLabel
    if (label != null) {
        DateDivider(label)
    } else {
        entry.message?.let { MessageBubble(it, mine = isMine(it), time = entry.time) }
    }
}

@Composable
internal fun DateDivider(label: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                label,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun MessageBubble(message: SupportMessageDto, mine: Boolean, time: String) {
    val shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = if (mine) 16.dp else 4.dp,
        bottomEnd = if (mine) 4.dp else 16.dp
    )
    val textColor = if (mine) Color.Black else MaterialTheme.colorScheme.onSurface
    val timeColor = if (mine) Color.Black.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = shape,
            color = if (mine) NumberOneColors.GoldMid else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(message.message_text, style = MaterialTheme.typography.bodyMedium, color = textColor)
                Text(
                    if (message.created_at.isEmpty()) "…" else time,
                    style = MaterialTheme.typography.labelSmall,
                    color = timeColor,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
    }
}

/** Small status line: green dot + text when online, grey dot otherwise. */
@Composable
internal fun PresenceLine(online: Boolean, onlineText: String, offlineText: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            shape = CircleShape,
            color = if (online) Color(0xFF25D366) else Color(0xFF9E9E9E),
            modifier = Modifier.size(8.dp)
        ) {}
        Text(
            if (online) onlineText else offlineText,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Compact bottom bar: rounded input and a round gold send button. */
@Composable
internal fun ChatComposer(draft: String, onDraft: (String) -> Unit, enabled: Boolean, onSend: () -> Unit) {
    val canSend = enabled && draft.isNotBlank()
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = { if (it.length <= 2000) onDraft(it) },
            modifier = Modifier.weight(1f),
            placeholder = { Text(tr("اكتب رسالة…")) },
            maxLines = 4,
            shape = RoundedCornerShape(24.dp)
        )
        Surface(
            onClick = onSend,
            enabled = canSend,
            shape = CircleShape,
            color = if (canSend) NumberOneColors.GoldMid else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(48.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = tr("إرسال"),
                    tint = if (canSend) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}


// ---------------------------------------------------------------------------
// Customer chat screen (full-screen Scaffold: top bar, scrolling timeline, bottom input)
// ---------------------------------------------------------------------------

@Composable
fun SupportChatScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var messages by remember { mutableStateOf<List<SupportMessageDto>>(emptyList()) }
    var status by remember { mutableStateOf("open") }
    // True from "start new conversation" until the first message is sent. While set, a stale "closed" from the poll is ignored.
    var pinnedOpen by remember { mutableStateOf(false) }
    var adminOnline by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Live refresh every 2 seconds while healthy; backs off exponentially on errors.
    // Stops entirely when the session has expired, and restarts only when the screen is re-entered after sign-in.
    LaunchedEffect(Unit) {
        var tick = 0
        var intervalMs = POLL_INTERVAL_MS
        while (true) {
            try {
                val fresh = SupportDataSource.myMessages()
                messages = fresh
                val serverStatus = SupportDataSource.myThreadStatus()
                if (!pinnedOpen || serverStatus != "closed") status = serverStatus
                adminOnline = SupportDataSource.adminOnline()
                SupportDataSource.markCustomerRead(fresh.filter { it.sender_role == "admin" && !it.is_read }.map { it.id })
                error = null
                intervalMs = POLL_INTERVAL_MS

                // Presence heartbeat every ~20 seconds. Only an expired session is fatal here.
                if (tick % 10 == 0) {
                    try {
                        SupportDataSource.heartbeat()
                    } catch (e: SupportSessionExpiredException) {
                        throw e
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Presence is best-effort; ignore other failures.
                    }
                }
            } catch (e: SupportSessionExpiredException) {
                // Not signed in or session rejected after refresh: stop polling; do not retry.
                error = tr("انتهت الجلسة. سجّل الدخول مجدداً.")
                return@LaunchedEffect
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = tr("تعذّر تحميل الرسائل")
                intervalMs = (intervalMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
            tick++
            delay(intervalMs)
        }
    }
    // Keep the newest message in view whenever the timeline grows.
    LaunchedEffect(messages.size) {
        // Index 0 is the welcome bubble; the last timeline entry is at index chatEntries(messages).size.
        if (messages.isNotEmpty()) listState.animateScrollToItem(chatEntries(messages).size)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            Column {
                NOTopBar(title = tr("الدعم الفني المباشر"), onBack = onBack)
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    PresenceLine(online = adminOnline, onlineText = tr("متصل الآن"), offlineText = tr("غير متصل"))
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 14.dp))
                }
                if (status == "closed") {
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp).fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(tr("تم إغلاق المحادثة"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black)
                            Text(
                                tr("يمكنك بدء محادثة جديدة في أي وقت."),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    pinnedOpen = true
                                    status = "none"
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.GoldMid, contentColor = Color.Black),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text(tr("بدء محادثة جديدة"), fontWeight = FontWeight.Bold) }
                        }
                    }
                } else {
                    ChatComposer(
                        draft = draft,
                        onDraft = { draft = it },
                        enabled = !sending,
                        onSend = {
                            val text = draft.trim()
                            draft = ""
                            sending = true
                            val pending = SupportMessageDto(
                                id = "pending-${System.nanoTime()}",
                                sender_role = "user",
                                message_text = text,
                                created_at = ""
                            )
                            messages = messages + pending
                            scope.launch {
                                try {
                                    SupportDataSource.sendAsCustomer(text)
                                    messages = SupportDataSource.myMessages()
                                    status = SupportDataSource.myThreadStatus()
                                    pinnedOpen = false
                                    error = null
                                } catch (e: Exception) {
                                    messages = messages.filterNot { it.id == pending.id }
                                    draft = text
                                    error = tr("تعذّر إرسال الرسالة. حاول مجدداً.")
                                } finally {
                                    sending = false
                                }
                            }
                        }
                    )
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item(key = "welcome") { WelcomeBubble() }
            items(chatEntries(messages), key = { it.key }) { entry ->
                ChatEntryView(entry) { it.sender_role == "user" }
            }
        }
    }
}

@Composable
private fun WelcomeBubble() {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(tr("فريق الدعم"), style = MaterialTheme.typography.labelSmall, color = NumberOneColors.GoldLight)
                Text(
                    tr("مرحباً بك في الدعم الفني. اكتب استفسارك هنا وسنرد عليك في أقرب وقت."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
