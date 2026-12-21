package com.numberone.numberone.presentation.screens.auth

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier



import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.error.UserFacingException
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.supabase.SupabaseAuthDataSource
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * Blocks the app after password/Google sign-in until the user enters the 6-digit code
 * from their authenticator app. [onVerified] runs after the session is upgraded to AAL2;
 * [onCancel] must sign the user out.
 */
@Composable
fun MfaChallengeDialog(onVerified: () -> Unit, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val auth = remember { SupabaseAuthDataSource() }

    var factorId by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            factorId = auth.listTotpFactors().firstOrNull { it.verified }?.id
            if (factorId == null) error = tr("تعذّر العثور على عامل التحقق لحسابك")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = tr("تعذّر التحقق من حسابك، تأكد من اتصالك")
        }
    }

    AlertDialog(
        // Not dismissable by tapping outside: the user must verify or cancel (sign out).
        onDismissRequest = { },
        title = { Text(tr("التحقق بخطوتين"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("أدخل الرمز المكون من 6 أرقام من تطبيق المصادقة لإكمال تسجيل الدخول."),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> if (v.length <= 6 && v.all { it.isDigit() }) code = v },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("الرمز المكون من 6 أرقام")) }
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val id = factorId ?: return@Button
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            auth.verifyTotp(id, code)
                            onVerified()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: UserFacingException) {
                            error = e.message ?: tr("تعذّر التحقق، حاول مرة أخرى")
                            code = ""
                        } catch (e: Exception) {
                            error = tr("تعذّر التحقق، تأكد من اتصالك وحاول مرة أخرى")
                            code = ""
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && code.length == 6 && factorId != null
            ) {
                Text(tr("تأكيد"))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onCancel, enabled = !busy) {
                Text(tr("إلغاء وتسجيل الخروج"))
            }
        }
    )
}
