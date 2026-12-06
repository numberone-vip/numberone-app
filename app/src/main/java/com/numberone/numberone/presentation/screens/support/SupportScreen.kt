package com.numberone.numberone.presentation.screens.support

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.localization.tr

@Composable
fun SupportScreen(onBack: () -> Unit) {
    val context = LocalContext.current

    NOScaffold(title = tr("الدعم والمساعدة"), onBack = onBack) {
        NOCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Filled.SupportAgent,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                Text(
                    tr("نحن هنا لمساعدتك"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                tr("يسعدنا مساعدتك في أي استفسار يتعلق بحسابك أو طلباتك أو رصيدك. تواصل معنا عبر قنوات الدعم الرسمية وسنعمل على مساعدتك بأسرع وقت ممكن."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(14.dp))

            Button(
                onClick = {
                    val intent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://t.me/NumbersStore_Sy")
                    )
                    runCatching { context.startActivity(intent) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Telegram: @NumbersStore_Sy",
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(10.dp))

            OutlinedButton(
                onClick = {
                    val intent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse(
                            "https://wa.me/13343908826?text=${Uri.encode(tr("مرحباً دعم Number One"))}"
                        )
                    )
                    runCatching { context.startActivity(intent) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Chat,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Telegram: @NumberOneSupport",
                    fontWeight = FontWeight.Bold
                )
            }
        }

        NOCard {
            SectionTitle(tr("تسجيل الدخول"))
            Text(
                tr("سجّل الدخول باستخدام بريدك الإلكتروني وكلمة المرور. في حال تعذّر الوصول إلى حسابك، تواصل مع فريق الدعم لمساعدتك."),
                style = MaterialTheme.typography.bodySmall
            )
        }

        NOCard {
            SectionTitle(tr("الطلبات والاشتراكات"))
            Text(
                tr("تابع طلباتك واشتراكاتك وحالة كل عملية من داخل التطبيق. ستظهر التحديثات عند توفرها مباشرة في حسابك."),
                style = MaterialTheme.typography.bodySmall
            )
        }

        NOCard {
            SectionTitle(tr("الإيداعات والرصيد"))
            Text(
                tr("أضف رصيدك عبر طرق الدفع المتاحة. تتم معالجة الإيداعات تلقائياً، ويُضاف الرصيد إلى محفظتك بعد تأكيد الدفع."),
                style = MaterialTheme.typography.bodySmall
            )
        }

        NOCard {
            SectionTitle(tr("الأمان وحماية الحساب"))
            Text(
                tr("حافظ على بيانات تسجيل الدخول الخاصة بك ولا تشارك كلمة المرور أو رموز التحقق مع أي شخص. فريق الدعم لن يطلب منك كلمة المرور."),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
