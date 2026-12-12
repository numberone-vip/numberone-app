package com.numberone.numberone.presentation.screens.cards

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.presentation.components.NOCard
import com.numberone.numberone.presentation.components.NOScaffold
import com.numberone.numberone.presentation.i18n.tr

@Composable
fun VirtualCardsScreen(
    onBack: () -> Unit,
    onRequestSupport: () -> Unit = {}
) {
    NOScaffold(title = tr("البطاقات الافتراضية"), onBack = onBack) {
        NOCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = tr("💳 بطاقات Visa و Mastercard افتراضية"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFD4AF37)
                )
                Text(
                    text = tr("بطاقات عالمية مسبقة الدفع للدفع في المواقع والتطبيقات، إعلانات فيسبوك وتيك توك، واشتراكات ChatGPT و Google Play."),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        val plans = listOf(
            Triple("بطاقة فيزا افتراضية (USA)", "تدعم 3D-Secure وتعمل على جميع المتاجر العالمية", "متوفرة عبر الطلب المباشر"),
            Triple("بطاقة ماستركارد للإعلانات", "مخصصة لحملات Facebook و TikTok و Google Ads", "متوفرة عبر الطلب المباشر")
        )

        plans.forEach { (title, desc, badge) ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, Color(0xFFD4AF37).copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = tr(title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = tr(badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFD4AF37),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = tr(desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Button(
            onClick = onRequestSupport,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(tr("طلب بطاقة افتراضية الآن عبر الدعم"))
        }
    }
}
