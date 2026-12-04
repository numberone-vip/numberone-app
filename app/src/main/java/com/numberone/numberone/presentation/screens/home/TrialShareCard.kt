package com.numberone.numberone.presentation.screens.home

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.BitcallBilling
import com.numberone.numberone.data.repository.EngagementRepository
import com.numberone.numberone.presentation.screens.referrals.buildReferralShareMessage
import kotlinx.coroutines.launch

/**
 * Share-to-unlock for the free trial. Android does not report whether the share completed,
 * so the unlock is recorded when the user comes back to the app after the share sheet.
 */
@Composable
fun TrialShareCard(deviceId: String, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var pendingShare by rememberSaveable { mutableStateOf(false) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingShare) {
                pendingShare = false
                busy = true
                scope.launch {
                    val result = runCatching { BitcallBilling.unlockTrialShare(deviceId) }
                    busy = false
                    result
                        .onSuccess { unlocked ->
                            if (unlocked) onUnlocked()
                            else error = tr("لم تكتمل المشاركة بعد. شارك الرابط مع صديق ثم ارجع إلى التطبيق.")
                        }
                        .onFailure {
                            error = tr("تعذّر الاتصال بالخادم. تحقق من الإنترنت وحاول مرة أخرى.")
                        }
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
                tr("شارك التطبيق مع صديق واحصل على تجربة مجانية"),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                tr("تُفتح التجربة عند عودتك من نافذة المشاركة."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        val code = runCatching { EngagementRepository().getOrCreateMyReferralCode().getOrNull() }
                            .getOrNull()
                        if (code.isNullOrBlank()) {
                            busy = false
                            error = tr("تعذّر إنشاء رابط المشاركة. حاول مرة أخرى بعد قليل.")
                            return@launch
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, buildReferralShareMessage(code))
                        }
                        runCatching { context.startActivity(Intent.createChooser(send, tr("مشاركة عبر"))) }
                            .onSuccess { pendingShare = true }
                            .onFailure { error = tr("لا يوجد تطبيق مشاركة متاح على هذا الجهاز.") }
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NumberOneColors.GoldMid,
                    contentColor = NumberOneColors.InkOnGold
                )
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NumberOneColors.InkOnGold)
                } else {
                    Text(tr("شارك الآن"), fontWeight = FontWeight.Bold)
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
