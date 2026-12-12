package com.numberone.numberone.presentation.screens.support

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.components.RoyalButton
import com.numberone.numberone.core.localization.tr

private data class HelpItem(val question: String, val answer: String)

private fun helpItems() = listOf(
    HelpItem(
        tr("كيف أشحن رصيد محفظتي؟"),
        tr("افتح تبويب المحفظة واختر طريقة الإيداع المتاحة، ثم أرسل طلب الإيداع وتابع حالته من نفس الشاشة.")
    ),
    HelpItem(
        tr("كيف أحصل على رقم دولي؟"),
        tr("من الصفحة الرئيسية اختر إضافة رقم، ثم اختر الدولة والرقم المناسب وأكمل الشراء من رصيد محفظتك.")
    ),
    HelpItem(
        tr("لم تصلني رسالة التحقق"),
        tr("انتظر دقيقة أو دقيقتين ثم حدّث صندوق الرسائل. إذا لم تصل، تأكد أن الخدمة المطلوبة تدعم هذا الرقم، أو تواصل مع الدعم.")
    ),
    HelpItem(
        tr("كيف تُحسب تكلفة المكالمات؟"),
        tr("تُحسب التكلفة بالدقيقة حسب الدولة المتصل بها، وتُخصم من رصيد محفظتك. يلزم رصيد يكفي دقيقة واحدة على الأقل.")
    ),
    HelpItem(
        tr("كيف يتجدد رقمي الشهري؟"),
        tr("يُخصم سعر الاشتراك الشهري من محفظتك عند موعد التجديد. احرص على أن يكون رصيدك كافياً قبل الموعد.")
    )
)

/** Help screen: quick answers to common questions, with a direct path to the support chat. */
@Composable
fun AIAssistantScreen(onBack: () -> Unit, onOpenChat: () -> Unit = {}) {
    NOScaffold(title = tr("المساعدة"), onBack = onBack) {
        Text(
            tr("أسئلة شائعة"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Black
        )
        helpItems().forEach { item -> HelpCard(item) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                tr("لم تجد إجابتك؟ فريق الدعم جاهز لمساعدتك."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            RoyalButton(
                text = tr("تحدث مع الدعم"),
                onClick = onOpenChat,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun HelpCard(item: HelpItem) {
    var expanded by rememberSaveable(item.question) { mutableStateOf(false) }
    NOCard(modifier = Modifier.fillMaxWidth(), onClick = { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.question,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null
            )
        }
        if (expanded) {
            Text(
                item.answer,
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
