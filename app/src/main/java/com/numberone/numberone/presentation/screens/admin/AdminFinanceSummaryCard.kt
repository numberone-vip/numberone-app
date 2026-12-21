package com.numberone.numberone.presentation.screens.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.formatAmount
import com.numberone.numberone.core.components.ltr
import com.numberone.numberone.core.components.successColor
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.wallet.AdminFinanceOverview
import com.numberone.numberone.data.remote.wallet.AdminFinanceRemote
import androidx.compose.runtime.LaunchedEffect

/** Top of the admin overview: the whole financial picture from one server call. */
@Composable
fun FinanceSummaryCard() {
    var data by remember { mutableStateOf<AdminFinanceOverview?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { AdminFinanceRemote.fetch() }
            .onSuccess { data = it; failed = false }
            .onFailure { failed = true }
    }
    NOCard {
        Text(tr("الملخص المالي"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = NumberOneColors.GoldLight)
        val d = data
        when {
            failed -> Text(tr("تعذّر تحميل الملخص المالي"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            d == null -> Text(tr("جارٍ تحميل الملخص المالي…"), style = MaterialTheme.typography.bodySmall)
            else -> FinanceSummaryBody(d)
        }
    }
}

@Composable
private fun FinanceSummaryBody(d: AdminFinanceOverview) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
        MoneyLine(tr("إجمالي أرصدة المستخدمين"), d.usersBalances, "")
        MoneyLine(tr("إجمالي الإيداعات المعتمدة"), d.depositsTotal, trf("{0} عملية", d.depositsCount))
        MoneyLine(tr("أرباح رسوم الإيداع (تقديرية 0.10 لكل إيداع)"), d.depositFeeEstimate, "")

        Text(tr("المكالمات الدولية"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        MoneyLine(tr("إيرادات المكالمات"), d.callsRevenue, trf("{0} مكالمة", d.callsCount))
        MoneyLine(tr("رسوم عدم الرد"), d.noAnswerFees, "")
        Text(tr("تكلفة المزوّد للمكالمات: غير مُسجّلة بعد"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Text(tr("الأرقام الافتراضية"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        MoneyLine(tr("إيرادات الأرقام"), d.numbersRevenue, trf("{0} عملية", d.numbersCount))
        MoneyLine(tr("تكلفة المزوّد"), d.numbersProviderCost, "")
        MoneyLine(tr("صافي ربح الأرقام"), d.numbersProfit, "", highlight = true)

        if (d.recent.isNotEmpty()) {
            Text(tr("آخر عمليات الأرقام"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            d.recent.forEach { sale ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(sale.email, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${tr("تكلفة المزوّد")}: ${ltr(formatAmount(sale.providerCost))} • ${tr("المدفوع")}: ${ltr(formatAmount(sale.charged))} • ${tr("الربح")}: ${ltr(formatAmount(sale.profit))} ${ltr("USDT")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MoneyLine(label: String, amount: Double, note: String, highlight: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            ltr("${formatAmount(amount)} USDT"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Black,
            color = if (highlight) successColor() else MaterialTheme.colorScheme.onSurface
        )
    }
}
