package com.numberone.numberone.presentation.screens.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.formatAmount
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.wallet.AppFees
import com.numberone.numberone.data.remote.wallet.AppPricingRemote
import com.numberone.numberone.core.util.MoneyFormat
import com.numberone.numberone.data.remote.wallet.WalletTransferRemote
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import java.util.UUID

/** Simple P2P transfer form. Confirms with the server, which applies every rule. */
@Composable
fun TransferDialog(onDismiss: () -> Unit, onDone: () -> Unit) {
    var recipient by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var transferFee by remember { mutableStateOf(AppFees().transferFeeUsdt) }
    LaunchedEffect(Unit) {
        transferFee = AppPricingRemote.fees().transferFeeUsdt
    }
    val requestId = rememberSaveable { UUID.randomUUID().toString() }
    val scope = rememberCoroutineScope()

    val amount = amountText.trim().toDoubleOrNull()
    val valid = recipient.trim().length >= 3 && amount != null && amount >= 1.0

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        title = { Text(tr("تحويل رصيد لصديق"), fontWeight = FontWeight.Black) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("أرسل رصيداً لصديق عبر بريده أو كود الإحالة الخاص به."),
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = recipient,
                    onValueChange = { recipient = it },
                    singleLine = true,
                    label = { Text(tr("بريد الصديق أو كود الإحالة")) },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { c -> c.isDigit() || c == '.' } },
                    singleLine = true,
                    label = { Text(tr("المبلغ (USDT)")) },
                    supportingText = { Text(tr("الحد الأدنى 1.00 USDT")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth()
                )
                if (amount != null && amount >= 1.0) {
                    Text(
                        "${tr("سيُخصم من رصيدك")}: ${MoneyFormat.usdt(amount + transferFee)} USDT  •  ${tr("رسم التحويل")}: ${MoneyFormat.usdt(transferFee)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${tr("يستلم صديقك")}: ${formatAmount(amount)} USDT",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                enabled = valid && !loading,
                onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        val result = WalletTransferRemote.transfer(recipient.trim(), amount ?: 0.0, requestId)
                        loading = false
                        result.onSuccess { onDone() }.onFailure { error = WalletTransferRemote.friendly(it) }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NumberOneColors.GoldMid,
                    contentColor = NumberOneColors.InkOnGold
                )
            ) { Text(tr("تأكيد التحويل"), fontWeight = FontWeight.Black) }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismiss) { Text(tr("إلغاء")) }
        }
    )
}
