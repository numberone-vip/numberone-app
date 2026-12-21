package com.numberone.numberone.presentation.screens.business

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.GroupedSurface
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.calls.BitcallServicesRemote
import com.numberone.numberone.data.remote.calls.HlrResult
import com.numberone.numberone.data.remote.calls.BitcallServiceException
import com.numberone.numberone.data.remote.calls.bitcallErrorDebug
import com.numberone.numberone.data.remote.calls.bitcallErrorMessage
import kotlinx.coroutines.launch
import java.util.Locale

// Shown only until the live price arrives (or if the price request fails). The server price is authoritative.
private const val FALLBACK_HLR_PRICE_USDT = 1.35

@Composable
fun HlrLookupScreen(onBack: () -> Unit, onTopUp: () -> Unit) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<HlrResult?>(null) }
    var pendingMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    // One key per lookup press; a new key only after the attempt is settled, so a retry of an
    // unanswered press can never be charged twice.
    var requestKey by remember { mutableStateOf(BitcallServicesRemote.newRequestKey()) }

    var priceUsdt by remember { mutableStateOf(FALLBACK_HLR_PRICE_USDT) }
    LaunchedEffect(Unit) {
        runCatching { BitcallServicesRemote.hlrPrice() }.onSuccess { priceUsdt = it }
    }

    val digits = input.filter { it.isDigit() || it == '+' }
    val canSubmit = !busy && digits.count { it.isDigit() } >= 7

    NOScaffold(title = tr("فحص الأرقام للشركات"), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                tr("تحقّق من حالة أي رقم دولي خلال ثوانٍ: هل هو نشط، ما الشبكة المشغّلة، وهل هو منقول أو في وضع التجوال."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    errorMessage = null
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(tr("الرقم بالصيغة الدولية")) },
                placeholder = { Text("+966 5X XXX XXXX") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Phone),
                shape = RoundedCornerShape(14.dp),
            )

            Button(
                onClick = {
                    busy = true
                    errorMessage = null
                    pendingMessage = null
                    result = null
                    val key = requestKey
                    scope.launch {
                        val outcome = runCatching { BitcallServicesRemote.hlrLookup(digits, key) }
                        busy = false
                        outcome.onSuccess { r ->
                            when {
                                r.ok && r.result != null -> {
                                    result = r.result
                                    requestKey = BitcallServicesRemote.newRequestKey()
                                }
                                r.status == "pending_verification" -> {
                                    // Outcome unknown: keep the key so a retry reconciles instead of re-charging.
                                    pendingMessage = bitcallErrorMessage(r.status)
                                }
                                else -> {
                                    errorMessage = bitcallErrorMessage(r.code) + "\n" + bitcallErrorDebug(r.code, r.detail)
                                    requestKey = BitcallServicesRemote.newRequestKey()
                                }
                            }
                        }.onFailure {
                            errorMessage = tr("تعذّر الاتصال بالخدمة.") + "\n" + bitcallErrorDebug((it as? BitcallServiceException)?.code, (it as? BitcallServiceException)?.detail ?: it.message)
                        }
                    }
                },
                enabled = canSubmit,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("  " + tr("جارٍ الفحص…"), fontWeight = FontWeight.Bold)
                } else {
                    Text(tr("فحص حالة الرقم الآن"), fontWeight = FontWeight.Black)
                }
            }
            Text(
                "${tr("السعر")}: ${String.format(Locale.US, "%.2f", priceUsdt)} USDT ${tr("لكل فحص")}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )

            errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            pendingMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

            result?.let { ResultCard(it) }
        }
    }
}

@Composable
private fun ResultCard(r: HlrResult) {
    GroupedSurface {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.ManageSearch, null, tint = MaterialTheme.colorScheme.primary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(r.number.let { "+$it" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                Text(statusLabel(r.status), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = statusColor(r.status))
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        InfoRow(tr("الشبكة المشغّلة"), r.network ?: tr("غير متاح"))
        InfoRow(tr("الدولة"), r.country ?: tr("غير متاح"))
        InfoRow(tr("منقول (Ported)"), yesNo(r.ported))
        InfoRow(tr("وضع التجوال (Roaming)"), yesNo(r.roaming))
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
}

private fun statusLabel(status: String): String = when (status) {
    "active" -> tr("نشط")
    "inactive" -> tr("مغلق أو غير متصل")
    else -> tr("الحالة غير معروفة")
}

@Composable
private fun statusColor(status: String) = when (status) {
    "active" -> MaterialTheme.colorScheme.primary
    "inactive" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun yesNo(v: Boolean?): String = when (v) {
    true -> tr("نعم")
    false -> tr("لا")
    null -> tr("غير متاح")
}

