package com.numberone.numberone.presentation.screens.referrals
import android.content.Intent
import com.numberone.numberone.core.components.formatAmount
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.error.AppLocale
import com.numberone.numberone.presentation.viewmodel.EngagementViewModel

fun buildReferralShareMessage(code: String): String =
    if (!java.util.Locale.getDefault().language.equals("en", ignoreCase = true)) buildReferralShareMessageAr(code) else buildReferralShareMessageEn(code)

private fun buildReferralShareMessageAr(code: String): String =
"🖤✨ NUMBER ONE | بوابتك لعالم التواصل\n\nبوابة واحدة… ورصيدك جاهز لتبقى على تواصل! 🌍\n\nمع تطبيق Number One يمكنك:\n\n💳 شحن رصيدك بكل سهولة.\n📞 الاتصال بالخط الأرضي، وشبكتَي MTN وسيرياتيل، وجميع أنحاء العالم مباشرةً عبر خطنا الدولي: \u202A+41111000111\u202C\n🌐 البقاء على تواصل أينما كنت.\n\nكل ما تحتاجه لتعبئة رصيدك وإجراء مكالماتك، بتجربة سهلة وبسيطة من مكان واحد.\n\n🚀 حمّل Number One الآن وابدأ التواصل!\n\n💛 NUMBER ONE\nرصيدك… ومكالماتك… كلها بمكان واحد.\n\n📢 قناتنا الرسمية والتحديثات:\nhttps://vip.numberone-vip.aclclouds.online/?ref=NUMBERONE\n\n💬 خدمة العملاء والدعم الفني:\nhttps://t.me/NumbersStore_Sy\n\n📲 رابط التحميل الرسمي:\nhttps://vip.numberone-vip.aclclouds.online/"

private fun buildReferralShareMessageEn(code: String): String =
    "🎁 A double win for both of us in the Number One app!\n\n" +
    "💰 When you deposit 5 USDT or more, you and your friend each get 0.50 USDT instantly.\n\n" +
    "🔑 Use my invite code when you sign up:\n👉 $code\n\n" +
    "📲 Official app download link:\nhttps://t.me/FastDigital_Sy\n\n" +
    "Open the link, download the app, then enter the code in the Referrals & Rewards section! 🚀"


@Composable
fun ReferralsScreen(vm: EngagementViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val ltrStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
    var inputCode by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.clearFeedback(); vm.loadMyReferralCode(); vm.loadReferralStats() }
    NOScaffold(title = tr("الإحالات والمكافآت"), onBack = onBack) {
        FeedbackBanner(loading = vm.loading, error = vm.error, message = vm.message)
        NOCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(Icons.Filled.Star, size = 54.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("👑 برنامج مكافآت Number One VIP"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                    Text(tr("ادعُ أصدقاءك للحصول على رصيد مكافآت إضافي وخصومات حصرية على الأرقام الفورية والخاصة."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        NOCard {
            SectionTitle(tr("إحصائيات الدعوة"), tr("نتائج دعواتك"))
            val st = vm.referralStats
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ReferralStatItem(tr("المدعوون"), (st?.invited ?: 0).toString())
                ReferralStatItem(tr("المفعّلون"), (st?.activated ?: 0).toString())
                ReferralStatItem(tr("إجمالي الأرباح"), "${formatAmount(st?.totalEarned ?: 0.0)} USDT")
            }
        }
        NOCard {
            SectionTitle(tr("قيمة المكافأة والخصم"), tr("مزايا الدعوة لك ولصديقك"))
            Text(tr("• مكافأة الداعي: 0.50 USDT تُضاف لمحفظتك فور أول إيداع مؤكد لصديقك بقيمة 5 USDT أو أكثر."), style = MaterialTheme.typography.bodySmall)
            Text(tr("• مكافأة الصديق: 0.50 USDT تُضاف لمحفظته في الوقت نفسه، ليربح كلاكما."), style = MaterialTheme.typography.bodySmall)
        }
        NOCard {
            SectionTitle(tr("شروط وأحكام الإحالة"), tr("قواعد احتساب المكافأة"))
            Text(tr("1. يُستخدم كود إحالة واحد فقط لكل حساب جديد."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("2. لا يُسمح باستخدام كود الدعوة الخاص بحسابك الشخصي."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("3. تُحتسب المكافأة مرة واحدة فقط لكل صديق، عند أول إيداع مؤكد بقيمة 5 USDT أو أكثر."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("4. الحسابات الوهمية أو المتكررة تُلغي المكافأة تلقائياً."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        NOCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(Icons.Filled.CardGiftcard, size = 46.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("🎁 شارك كودك واربح مكافآت!"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                    Text(tr("كل صديق يسجّل بكودك يمنحك فرصة الحصول على مكافآت حصرية ورصيد إضافي."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (vm.myReferralCode.isNotBlank()) {
                CopyField(label = tr("كود الدعوة الخاص بك • اضغط للنسخ"), value = vm.myReferralCode)
                Button(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, buildReferralShareMessage(vm.myReferralCode)) }
                        runCatching { context.startActivity(Intent.createChooser(intent, tr("مشاركة كود الدعوة"))) }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr("مشاركة كود الدعوة الآن"), fontWeight = FontWeight.Black)
                }
                OutlinedButton(
                    onClick = {
                        val text = buildReferralShareMessage(vm.myReferralCode)
                        val wa = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; setPackage("com.whatsapp"); putExtra(Intent.EXTRA_TEXT, text) }
                        runCatching { context.startActivity(wa) }.onFailure {
                            val wab = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; setPackage("com.whatsapp.w4b"); putExtra(Intent.EXTRA_TEXT, text) }
                            runCatching { context.startActivity(wab) }.onFailure {
                                val fb = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                                runCatching { context.startActivity(Intent.createChooser(fb, tr("مشاركة كود الدعوة"))) }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr("مشاركة مباشرة عبر واتساب"), fontWeight = FontWeight.Bold)
                }
            }
        }
        NOCard {
            SectionTitle(tr("هل لديك كود إحالة من صديق؟"), tr("أدخل كود الدعوة هنا لتفعيله على حسابك فوراً."))
            OutlinedTextField(value = inputCode, onValueChange = { inputCode = it.uppercase() }, label = { Text(tr("أدخل كود الإحالة")) }, singleLine = true, textStyle = ltrStyle, modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.applyReferralCode(inputCode) }, enabled = inputCode.trim().length >= 3 && !vm.loading, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("تفعيل كود الإحالة"), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ReferralStatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = com.numberone.numberone.core.theme.NumberOneColors.GoldLight)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
