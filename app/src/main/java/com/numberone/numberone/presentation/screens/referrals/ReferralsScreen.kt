package com.numberone.numberone.presentation.screens.referrals

import android.content.Intent
import com.numberone.numberone.core.components.formatAmount
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.numberone.numberone.core.components.*
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.error.AppLocale
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.presentation.viewmodel.EngagementViewModel

import com.numberone.numberone.data.remote.wallet.ReferralStats
fun buildReferralShareMessage(code: String): String =
    if (!java.util.Locale.getDefault().language.equals("en", ignoreCase = true)) buildReferralShareMessageAr(code) else buildReferralShareMessageEn(code)

private fun buildReferralShareMessageAr(code: String): String =
"NUMBER ONE | بوابتك لعالم التواصل\n\nبوابة واحدة… ورصيدك جاهز لتبقى على تواصل! \n\nمع تطبيق Number One يمكنك:\n\n شحن رصيدك بكل سهولة.\n الاتصال بالخط الأرضي، وشبكتَي MTN وسيرياتيل، وجميع أنحاء العالم مباشرةً عبر خطنا الدولي: \u202A+41111000111\u202C\n البقاء على تواصل أينما كنت.\n\nكل ما تحتاجه لتعبئة رصيدك وإجراء مكالماتك، بتجربة سهلة وبسيطة من مكان واحد.\n\n حمّل Number One الآن وابدأ التواصل!\n\n NUMBER ONE\nرصيدك… ومكالماتك… كلها بمكان واحد.\n\n قناتنا الرسمية والتحديثات:\nhttps://vip.numberone-vip.aclclouds.online/?ref=NUMBERONE\n\n خدمة العملاء والدعم الفني:\nhttps://t.me/NumbersStore_Sy\n\n رابط التحميل الرسمي:\nhttps://vip.numberone-vip.aclclouds.online/"

private fun buildReferralShareMessageEn(code: String): String =
    "A double win for both of us in the Number One app!\n\n"+
    "Invite friends and earn instant commissions on their activity.\n\n"+
    "Use my invite code when you sign up:\n $code\n\n"+
    "Official app download link:\nhttps://vip.numberone-vip.aclclouds.online/\n\n"+
    "Open the link, download the app, then enter the code in the Referrals & Rewards section! "

// ---------------------------------------------------------------------------
// Royal surfaces for the referral screen
// ---------------------------------------------------------------------------

/** Obsidian to warm gold, the same family as the balance hero card. */
private val InviteHeroBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.Obsidian, NumberOneColors.WarmBlack, NumberOneColors.GoldDeep)
)

/** Gold hairline around the hero card and the code plate. */
private val InviteEdgeBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldLight.copy(alpha = 0.55f), NumberOneColors.GoldDeep.copy(alpha = 0.35f))
)

/**
 * Highlighted invite card: "ادعُ صديقاً واربح رصيداً". Shows the invite code as a gold-edged plate
 * (tap to copy) and offers two share actions: a general share sheet and a WhatsApp-first share.
 */
@Composable
private fun InviteHeroCard(
    code: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onShareWhatsApp: () -> Unit
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(16.dp, shape, ambientColor = NumberOneColors.GoldMid, spotColor = NumberOneColors.GoldMid)
            .clip(shape)
            .background(InviteHeroBrush)
            .border(1.dp, InviteEdgeBrush, shape)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(NumberOneColors.GoldGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = NumberOneColors.InkOnGold, modifier = Modifier.size(28.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    tr("ادعُ صديقاً واربح رصيداً"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    color = NumberOneColors.GoldLight
                )
                Text(
                    tr("ادعُ أصدقاءك واربح عمولة فورية على عملياتهم."),
                    style = MaterialTheme.typography.bodySmall,
                    color = NumberOneColors.Ivory.copy(alpha = 0.82f)
                )
            }
        }

        // Code plate: the code is the star of the card, tap anywhere on it to copy.
        val plateShape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(plateShape)
                .background(NumberOneColors.CardGradient)
                .border(1.dp, InviteEdgeBrush, plateShape)
                .clickable(role = Role.Button, onClick = onCopy)
                .padding(vertical = 14.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                tr("كود الدعوة الخاص بك • اضغط للنسخ"),
                style = MaterialTheme.typography.labelMedium,
                color = NumberOneColors.DarkMutedText
            )
            Text(
                text = code,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    textDirection = TextDirection.Ltr,
                    letterSpacing = 3.sp
                ),
                fontWeight = FontWeight.Black,
                color = NumberOneColors.Champagne,
                textAlign = TextAlign.Center
            )
        }

        RoyalButton(text = tr("مشاركة كود الدعوة الآن"), onClick = onShare)

        OutlinedButton(
            onClick = onShareWhatsApp,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, NumberOneColors.GoldLight.copy(alpha = 0.55f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = NumberOneColors.GoldLight)
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(tr("مشاركة رابط الدعوة"), fontWeight = FontWeight.Bold)
        }
    }
}

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

@Composable
fun ReferralsScreen(vm: EngagementViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val ltrStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
    var inputCode by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.clearFeedback(); vm.loadMyReferralCode(); vm.loadReferralStats() }
    NOScaffold(title = tr("الإحالات والمكافآت"), onBack = onBack) {
        FeedbackBanner(loading = vm.loading, error = vm.error, message = vm.message)

        // Feature: highlighted invite card, shown first so sharing is one tap away.
        if (vm.myReferralCode.isNotBlank()) {
            InviteHeroCard(
                code = vm.myReferralCode,
                onCopy = {
                    clipboard.setText(AnnotatedString(vm.myReferralCode))
                    copiedToast(context)
                },
                onShare = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, buildReferralShareMessage(vm.myReferralCode))
                    }
                    runCatching { context.startActivity(Intent.createChooser(intent, tr("مشاركة كود الدعوة"))) }
                },
                onShareWhatsApp = {
                    val text = buildReferralShareMessage(vm.myReferralCode)
                    val wa = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; setPackage("com.whatsapp"); putExtra(Intent.EXTRA_TEXT, text) }
                    runCatching { context.startActivity(wa) }.onFailure {
                        val wab = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; setPackage("com.whatsapp.w4b"); putExtra(Intent.EXTRA_TEXT, text) }
                        runCatching { context.startActivity(wab) }.onFailure {
                            val fb = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                            runCatching { context.startActivity(Intent.createChooser(fb, tr("مشاركة كود الدعوة"))) }
                        }
                    }
                }
            )
        }

        NOCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(Icons.Filled.Star, size = 54.dp, tint = NumberOneColors.GoldLight)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("برنامج مكافآت Number One VIP"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = NumberOneColors.GoldLight)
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
            Text(tr("• مكافأة الداعي: عمولة فورية تُضاف لمحفظتك وفق شروط البرنامج المعلنة."), style = MaterialTheme.typography.bodySmall)
            Text(tr("• مكافأة الصديق: مزايا إضافية على الأرقام والخدمات وفق شروط البرنامج المعلنة."), style = MaterialTheme.typography.bodySmall)
        }
        NOCard {
            SectionTitle(tr("شروط وأحكام الإحالة"), tr("قواعد احتساب المكافأة"))
            Text(tr("1. يُستخدم كود إحالة واحد فقط لكل حساب جديد."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("2. لا يُسمح باستخدام كود الدعوة الخاص بحسابك الشخصي."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("3. تُحتسب المكافأة وفق الشروط المعلنة في التطبيق، ويحق للإدارة تعديلها أو إيقافها."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("4. الحسابات الوهمية أو المتكررة تُلغي المكافأة تلقائياً."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        NOCard {
            SectionTitle(tr("هل لديك كود إحالة من صديق؟"), tr("أدخل كود الدعوة هنا لتفعيله على حسابك فوراً."))
            RoyalTextField(
                value = inputCode,
                onValueChange = { inputCode = it.uppercase() },
                label = tr("أدخل كود الإحالة"),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            RoyalButton(
                text = tr("تفعيل كود الإحالة"),
                onClick = { vm.applyReferralCode(inputCode) },
                enabled = inputCode.trim().length >= 3 && !vm.loading
            )
        }
    }
}

@Composable
private fun ReferralStatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = NumberOneColors.GoldLight)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

