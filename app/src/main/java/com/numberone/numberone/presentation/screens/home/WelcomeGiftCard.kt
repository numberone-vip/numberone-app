package com.numberone.numberone.presentation.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.WelcomeGift

/**
 * Display only. Groups digits for readability: +1 212 555 0100 (NANP), +44 20 7946 0958 style otherwise.
 * The copied value stays the raw number.
 */
internal fun formatGiftNumber(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    if (digits.isEmpty()) return raw
    if (digits.length == 11 && digits.startsWith("1")) {
        return "+1 ${digits.substring(1, 4)} ${digits.substring(4, 7)} ${digits.substring(7)}"
    }
    return "+" + digits.chunked(3).joinToString(" ")
}

/** Shown in place of the greeting when the user has a welcome gift number. */
@Composable
fun WelcomeGiftCard(gift: WelcomeGift) {
    val clip = LocalClipboardManager.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, NumberOneColors.GoldMid),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = NumberOneColors.GoldMid)
                Text(tr("هدية الترحيب لك"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.weight(1f))
                Text(tr("مجاني"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = NumberOneColors.InkOnGold,
                    modifier = Modifier.background(NumberOneColors.GoldMid, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp))
            }
            Text(
                tr("🌍 خط اتصال دولي فوري للمكالمات. وللحصول على رقم خاص بك، فعّل اشتراكك الشهري أدناه."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    formatGiftNumber(gift.phoneNumber),
                    style = MaterialTheme.typography.headlineSmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                    fontWeight = FontWeight.Black,
                    color = NumberOneColors.GoldLight,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { clip.setText(AnnotatedString(gift.phoneNumber)) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ الرقم"), tint = NumberOneColors.GoldMid)
                }
            }
        }
    }
}
