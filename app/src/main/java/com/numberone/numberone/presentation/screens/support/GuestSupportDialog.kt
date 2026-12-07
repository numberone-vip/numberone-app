package com.numberone.numberone.presentation.screens.support

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.SupportDataSource
import kotlinx.coroutines.launch

/** Guest support request for account recovery. Shows a receipt confirmation after submission. */
@Composable
fun GuestSupportDialog(initialEmail: String, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(initialEmail) }
    var message by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var received by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text(tr("نسيت كلمة المرور؟"), fontWeight = FontWeight.Bold) },
        text = {
            if (received) {
                Text(tr("تم استلام طلبك. سيصلك الرد على بريدك الإلكتروني المدخل."))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr("اكتب بريدك الإلكتروني المسجّل ورسالتك، وسيتواصل معك فريق الدعم."),
                        style = typography.bodySmall
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text(tr("البريد الإلكتروني")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { if (it.length <= 2000) message = it },
                        label = { Text(tr("رسالتك")) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (received) {
                TextButton(onClick = onDismiss) { Text(tr("إغلاق")) }
            } else {
                TextButton(
                    enabled = !sending && email.isNotBlank() && message.isNotBlank(),
                    onClick = {
                        sending = true
                        error = null
                        scope.launch {
                            try {
                                SupportDataSource.submitGuestMessage(email.trim(), message.trim())
                                received = true
                            } catch (e: Exception) {
                                error = tr("تعذّر إرسال الطلب. تحقق من البريد وحاول مجدداً.")
                            } finally {
                                sending = false
                            }
                        }
                    }
                ) { Text(tr("إرسال")) }
            }
        },
        dismissButton = {
            if (!received) TextButton(onClick = onDismiss, enabled = !sending) { Text(tr("إلغاء")) }
        }
    )
}
