package com.numberone.numberone.presentation.screens.intro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOButton
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.localization.tr

/** Shown once, the first time a user opens the app. */
@Composable
fun ServicesIntroScreen(onContinue: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionTitle(
            title = tr("مرحباً بك في Number One"),
            subtitle = tr("خدماتنا في نظرة سريعة")
        )
        IntroServiceCard(
            title = tr("مكالمات دولية"),
            body = tr("اتصل بعائلتك وأصدقائك في سوريا والعالم بصوت واضح، من لوحة الأرقام أو من سجل المكالمات. قد تكون أول مكالمة مجانية للتجربة.")
        )
        IntroServiceCard(
            title = tr("أرقام افتراضية فورية"),
            body = tr("احصل على رقم مؤقت واستلم رمز التحقق خلال ثوانٍ لتفعيل واتساب وتيليجرام وغيرها. وتتوفر أرقام دائمة أمريكية وكندية.")
        )
        IntroServiceCard(
            title = tr("شحن المحفظة"),
            body = tr("اشحن بالليرة السورية عبر شام كاش، أو بعملة USDT (BEP20). يظهر لك الرسم وصافي المبلغ قبل التأكيد.")
        )
        NOButton(
            text = tr("ابدأ الآن"),
            onClick = onContinue,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun IntroServiceCard(title: String, body: String) {
    NOCard {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
