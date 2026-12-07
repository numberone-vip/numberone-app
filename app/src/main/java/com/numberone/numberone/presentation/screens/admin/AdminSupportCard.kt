package com.numberone.numberone.presentation.screens.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.components.dangerColor
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.SupportDataSource
import com.numberone.numberone.data.remote.SupportMessageDto
import com.numberone.numberone.data.remote.SupportThreadDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Conversation key used by the server: the customer's user id, or "guest:<email>" for guests. */
private fun keyOf(m: SupportMessageDto): String = m.user_id ?: "guest:${m.contact_email.orEmpty()}"

/**
 * Admin inbox: conversations with customer email and unread counts, live refresh every 2 seconds,
 * and inline replies. Opening a conversation marks the customer's messages as read.
 */
@Composable
fun AdminSupportCard() {
    val scope = rememberCoroutineScope()
    var threads by remember { mutableStateOf<List<SupportThreadDto>>(emptyList()) }
    var all by remember { mutableStateOf<List<SupportMessageDto>>(emptyList()) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var reply by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick) {
        while (true) {
            try {
                threads = SupportDataSource.adminThreads()
                all = SupportDataSource.adminRecentMessages()
                error = null
            } catch (e: Exception) {
                error = tr("تعذّر تحميل المحادثات")
            }
            delay(2_000)
        }
    }

    val selected = remember(all, selectedKey) {
        all.filter { keyOf(it) == selectedKey }.sortedBy { it.created_at }
    }

    // Opening a conversation (or a new customer message arriving in it) marks the customer's messages read.
    LaunchedEffect(selectedKey, selected.size) {
        selected.filter { it.sender_role == "user" && !it.is_read }.forEach {
            try { SupportDataSource.markRead(it.id) } catch (_: Exception) { }
        }
    }

    NOCard {
        SectionTitle(tr("الدعم الفني"), tr("محادثات العملاء والزوار"))
        error?.let { Text(it, color = dangerColor(), style = MaterialTheme.typography.bodySmall) }
        if (threads.isEmpty()) {
            Text(tr("لا توجد رسائل بعد."), style = MaterialTheme.typography.bodySmall)
        }
        threads.take(30).forEach { t ->
            val title = t.customer_email ?: t.guest_email ?: t.thread_user_id.orEmpty()
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable { selectedKey = t.thread_key; reply = "" }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(t.last_message, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (t.unread_count > 0) CountPill(t.unread_count.toString(), dangerColor())
            }
            HorizontalDivider()
        }

        selectedKey?.let {
            val header = threads.firstOrNull { t -> t.thread_key == it }
            Text(
                header?.customer_email ?: header?.guest_email ?: tr("محادثة"),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                selected.forEach { m ->
                    val who = if (m.sender_role == "admin") tr("الدعم") else tr("العميل")
                    Text("$who: ${m.message_text}", style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedTextField(
                    value = reply,
                    onValueChange = { if (it.length <= 2000) reply = it },
                    label = { Text(tr("ردّ الدعم")) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                TextButton(
                    enabled = !sending && reply.isNotBlank() && selected.isNotEmpty(),
                    onClick = {
                        val text = reply.trim()
                        val target = selected.last()
                        sending = true
                        scope.launch {
                            try {
                                SupportDataSource.adminReply(target, text)
                                reply = ""
                                refreshTick++
                            } catch (e: Exception) {
                                error = tr("تعذّر إرسال الرد")
                            } finally {
                                sending = false
                            }
                        }
                    }
                ) { Text(tr("إرسال الرد"), fontWeight = FontWeight.Bold) }
            }
        }

        TextButton(onClick = { refreshTick++ }) { Text(tr("تحديث")) }
    }
}
