package com.numberone.numberone.presentation.screens.intro

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOButton
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors

/** Shown once, the first time a user opens the app. */
@Composable
fun ServicesIntroScreen(onContinue: () -> Unit) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                GoldIcon(Icons.Filled.Star, size = 72.dp, iconSize = 36.dp, modifier = Modifier.align(Alignment.CenterHorizontally))
                SectionTitle(
                    title = tr("مرحباً بك في Number One"),
                    subtitle = tr("خدماتنا في نظرة سريعة")
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                IntroServiceCard(
                    icon = Icons.Filled.Call,
                    title = tr("مكالمات دولية"),
                    body = tr("اتصل بعائلتك وأصدقائك في سوريا والعالم بصوت واضح، من لوحة الأرقام أو من سجل المكالمات. قد تكون أول مكالمة مجانية للتجربة.")
                )
                IntroServiceCard(
                    icon = Icons.Filled.PhoneAndroid,
                    title = tr("أرقام افتراضية فورية"),
                    body = tr("احصل على رقم مؤقت واستلم رمز التحقق خلال ثوانٍ لتفعيل واتساب وتيليجرام وغيرها. وتتوفر أرقام دائمة أمريكية وكندية.")
                )
                IntroServiceCard(
                    icon = Icons.Filled.AccountBalanceWallet,
                    title = tr("شحن المحفظة"),
                    body = tr("اشحن بالليرة السورية عبر شام كاش، أو بعملة USDT (BEP20). يظهر لك الرسم وصافي المبلغ قبل التأكيد.")
                )
            }
            NOButton(
                text = tr("ابدأ الآن"),
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun IntroServiceCard(icon: ImageVector, title: String, body: String) {
    NOCard {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            GoldIcon(icon, size = 44.dp, iconSize = 22.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Gold circular badge with a centered icon. */
@Composable
private fun GoldIcon(icon: ImageVector, size: androidx.compose.ui.unit.Dp, iconSize: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(NumberOneColors.GoldMid.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = NumberOneColors.GoldMid, modifier = Modifier.size(iconSize))
    }
}
