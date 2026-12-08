package com.numberone.numberone.calls.inbound

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.ltr
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors

/** Banner on the active-call screen for a second incoming call. */
@Composable
internal fun CallWaitingBanner(waiting: InboundCallController.Waiting, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = NumberOneColors.Obsidian,
        border = BorderStroke(1.dp, NumberOneColors.GoldLight),
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(tr("مكالمة ثانية واردة"), color = NumberOneColors.GoldLight, style = MaterialTheme.typography.labelLarge)
            Text(
                waiting.fromNumber.takeIf { it.isNotBlank() && it != "unknown" }?.let { ltr(it) } ?: tr("رقم غير معروف"),
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { InboundCallController.declineWaiting() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F), contentColor = Color.White)
                ) { Text(tr("رفض"), fontWeight = FontWeight.Bold) }
                Button(
                    onClick = { InboundCallController.endCurrentAndAnswerWaiting() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32), contentColor = Color.White)
                ) { Text(tr("إنهاء الحالية والرد"), fontWeight = FontWeight.Bold) }
            }
        }
    }
}
