package com.numberone.numberone.presentation.screens.support

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.SupportDataSource
import com.numberone.numberone.data.remote.SupportMessageDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Live support chat. Loads the full history, refreshes every 2 seconds while open,
 * marks admin replies as read, and shows a sent message immediately (before the server confirms).
 */
@Composable
fun SupportChatScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var messages by remember { mutableStateOf<List<SupportMessageDto>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Live refresh every 2 seconds while the screen is open; unread admin replies are marked read.
    LaunchedEffect(Unit) {
        while (true) {
            try {
                val fresh = SupportDataSource.myMessages()
                messages = fresh
                SupportDataSource.markCustomerRead(fresh.filter { it.sender_role == "admin" && !it.is_read }.map { it.id })
                error = null
            } catch (e: Exception) {
                error = tr("تعذّر تحميل الرسائل")
            }
            delay(2_000)
        }
    }
    // Keep the newest message in view whenever the list grows.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    NOScaffold(title = tr("الدعم الفني المباشر"), onBack = onBack) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        tr("ابدأ محادثتك مع فريق الدعم، وسيصلك الرد هنا مباشرة."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.id }) { ChatBubble(it) }
                }
            }

            error?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 2000) draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(tr("اكتب رسالتك…")) },
                    maxLines = 4
                )
                IconButton(
                    enabled = draft.isNotBlank() && !sending,
                    onClick = {
                        val text = draft.trim()
                        draft = ""
                        sending = true
                        // Show the message immediately; the server copy replaces it on the next refresh.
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
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = tr("إرسال"))
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: SupportMessageDto) {
    val mine = message.sender_role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(modifier = Modifier.padding(12.dp).widthIn(max = 280.dp)) {
                Text(
                    if (mine) tr("أنت") else tr("فريق الدعم"),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (mine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    message.message_text,
                    color = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
