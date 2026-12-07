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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.components.dangerColor
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.SupportDataSource
import com.numberone.numberone.data.remote.SupportMessageDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Admin inbox: customer and guest conversations, with unread counts and inline replies. */
@Composable
fun AdminSupportCard() {
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<SupportMessageDto>>(emptyList()) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var reply by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }

    // Reloads on demand (refreshTick) and every 10 seconds while the admin is on this tab.
    LaunchedEffect(refreshTick) {
        while (true) {
            try {
                all = SupportDataSource.adminRecentMessages()
                error = null
            } catch (e: Exception) {
                error = tr("تعذّر تحميل المحادثات")
            }
            delay(10_000)
        }
    }

    val threads = remember(all) {
        all.groupBy { it.user_id ?: "guest:${it.contact_email.orEmpty()}" }
            .map { (key, list) -> key to list.sortedBy { it.created_at } }
            .sortedByDescending { it.second.last().created_at }
    }
    val selected = threads.firstOrNull { it.first == selectedKey }?.second.orEmpty()

    // Mark the customer's unread messages as read when a thread is opened.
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
        threads.take(20).forEach { (key, msgs) ->
            val last = msgs.last()
            val unread = msgs.count { it.sender_role == "user" && !it.is_read }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable { selectedKey = key; reply = "" }
                    .padding(vertical = 8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(last.contact_email ?: last.user_id.orEmpty(), fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(last.message_text, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (unread > 0) CountPill(unread.toString(), dangerColor())
            }
            HorizontalDivider()
        }

        selectedKey?.let {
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
