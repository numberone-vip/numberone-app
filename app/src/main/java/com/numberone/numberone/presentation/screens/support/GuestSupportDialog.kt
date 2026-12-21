package com.numberone.numberone.presentation.screens.support

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.support.GuestChatBubble
import com.numberone.numberone.data.remote.support.GuestSupportChatService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun GuestSupportDialog(initialEmail: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var email by remember { mutableStateOf(initialEmail.ifBlank { GuestSupportChatService.savedEmail(context) }) }
    var message by remember { mutableStateOf("") }
    var bubbles by remember { mutableStateOf<List<GuestChatBubble>>(emptyList()) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            GuestSupportChatService.fetch(context).onSuccess { bubbles = it }
            delay(6000)
        }
    }
    LaunchedEffect(bubbles.size) { if (bubbles.isNotEmpty()) scroll.animateScrollTo(scroll.maxValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("الدعم الفني المباشر"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text(tr("بريدك الإلكتروني")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(200.dp)) {
                    if (bubbles.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                            Text(tr("اكتب رسالتك لفريق الدعم وسيصلك الرد هنا مباشرة."), style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(
                                items = bubbles,
                                key = { b -> b.hashCode() }
                            ) { b ->
                            val isAdmin = b.sender == "admin"
                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (isAdmin) Alignment.CenterStart else Alignment.CenterEnd) {
                            Surface(color = if (isAdmin) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                            Column(modifier = Modifier.padding(8.dp)) {
                            Text(if (isAdmin) tr("فريق الدعم") else tr("أنت"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text(b.text, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                            }
                        }
                    }
                }
                OutlinedTextField(value = message, onValueChange = { if (it.length <= 1000) message = it }, placeholder = { Text(tr("اكتب رسالتك هنا...")) }, maxLines = 3, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !sending && email.isNotBlank() && message.isNotBlank(), onClick = {
                val txt = message.trim(); val mail = email.trim(); message = ""; sending = true; error = null
                scope.launch {
                    GuestSupportChatService.send(context, mail, txt).onSuccess { GuestSupportChatService.fetch(context).onSuccess { bubbles = it } }.onFailure { message = txt; error = it.message }
                    sending = false
                }
            }) { Text(if (sending) tr("جاري الإرسال...") else tr("إرسال"), fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } }
    )
}
