package com.numberone.numberone.presentation.screens.home

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.BitcallBilling
import com.numberone.numberone.data.repository.EngagementRepository
import com.numberone.numberone.presentation.screens.referrals.buildReferralShareMessage
import kotlinx.coroutines.launch

/**
 * Share-to-unlock for the free trial. Android does not report whether the share was completed,
 * so the unlock is recorded when the user comes back to the app after the share sheet.
 */
@Composable
fun TrialShareCard(deviceId: String, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var pendingShare by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingShare) {
                pendingShare = false
                scope.launch {
                    val ok = runCatching { BitcallBilling.unlockTrialShare(deviceId) }.getOrDefault(false)
                    if (ok) onUnlocked() else error = tr("تعذّر فتح المكالمة التجريبية، حاول مرة أخرى")
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = NumberOneColors.GoldMid.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, NumberOneColors.GoldMid),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                tr("شارك التطبيق مع صديقك لفتح مكالمتك التجريبية المجانية (10 ثوانٍ) فوراً!"),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
            Button(
                onClick = {
                    scope.launch {
                        val code = EngagementRepository().getOrCreateMyReferralCode().getOrNull()
                        if (code.isNullOrBlank()) {
                            error = tr("تعذّر تجهيز رسالة المشاركة، حاول لاحقاً")
                            return@launch
                        }
                        pendingShare = true
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, buildReferralShareMessage(code))
                        }
                        val started = runCatching {
                            context.startActivity(Intent.createChooser(send, tr("مشاركة كود الدعوة")))
                        }.isSuccess
                        if (!started) {
                            pendingShare = false
                            error = tr("تعذّر فتح المشاركة، حاول لاحقاً")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.GoldMid, contentColor = NumberOneColors.InkOnGold)
            ) { Text(tr("مشاركة الآن"), fontWeight = FontWeight.Black) }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}
