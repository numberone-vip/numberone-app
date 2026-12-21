package com.numberone.numberone.presentation.screens.earn

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.data.remote.wallet.EarnTask

/** Platform metadata used for filter chips and task badges. */
object EarnPlatforms {
    const val ALL = "all"

    data class Info(val key: String, val label: String, val color: Color, val glyph: String)

    val all: List<Info> = listOf(
        Info("facebook", "فيسبوك", Color(0xFF1877F2), "f"),
        Info("telegram", "تيليجرام", Color(0xFF229ED9), "✈"),
        Info("youtube", "يوتيوب", Color(0xFFFF0033), "▶"),
        Info("instagram", "إنستغرام", Color(0xFFE1306C), "◎"),
        Info("tiktok", "تيك توك", Color(0xFF25F4EE), "♪"),
        Info("x", "منصة إكس", Color(0xFFE7E9EA), "X"),
        Info("whatsapp", "واتساب", Color(0xFF25D366), "✆"),
        Info("website", "زيارة موقع", Color(0xFFD4B06A), "⌂")
    )

    fun of(key: String): Info = all.firstOrNull { it.key == key } ?: Info(key, key, Color.Gray, "•")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyTasksScreen(
    onBack: () -> Unit,
    onRewardClaimed: (Double) -> Unit = {},
    viewModel: DailyTasksViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { viewModel.notices.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { viewModel.rewards.collect { onRewardClaimed(it) } }

    val openUrl: (String) -> Unit = { url ->
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("المهام اليومية"), fontWeight = FontWeight.Black) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("رجوع"))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                tr("نفّذ المهمة، انتظر 10 ثوانٍ، ثم استلم المكافأة مباشرة في رصيدك.") +
                    " " + tr("الحد: 10 مهام خلال 24 ساعة."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "${tr("أنجزت")} ${state.claimedLast24h} ${tr("من 10 خلال 24 ساعة")}",
                style = MaterialTheme.typography.labelMedium,
                color = NumberOneColors.GoldMid,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.filter == EarnPlatforms.ALL,
                    onClick = { viewModel.setFilter(EarnPlatforms.ALL) },
                    label = { Text(tr("الكل")) }
                )
                EarnPlatforms.all.forEach { p ->
                    FilterChip(
                        selected = state.filter == p.key,
                        onClick = { viewModel.setFilter(p.key) },
                        label = { Text(tr(p.label)) },
                        leadingIcon = {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(p.color))
                        }
                    )
                }
            }

            when {
                state.loading && state.tasks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NumberOneColors.GoldMid)
                }
                state.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(state.error!!, color = MaterialTheme.colorScheme.error)
                    TextButtonRetry(onClick = { viewModel.refresh() })
                }
                state.visible.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(tr("لا توجد مهام متاحة الآن، عُد لاحقاً."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(state.visible, key = { it.id }) { task ->
                        TaskCard(
                            task = task,
                            phase = state.phases[task.id],
                            onOpen = { viewModel.onOpenTask(task, openUrl) },
                            onClaim = { viewModel.onClaim(task) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextButtonRetry(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.padding(top = 8.dp)) {
        Text(tr("إعادة المحاولة"))
    }
}

@Composable
private fun TaskCard(
    task: EarnTask,
    phase: DailyTasksViewModel.Phase?,
    onOpen: () -> Unit,
    onClaim: () -> Unit
) {
    val platform = EarnPlatforms.of(task.platform)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = NumberOneColors.Onyx),
        border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.35f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PlatformBadge(platform)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(NumberOneColors.GoldMid)
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        "+${"%.2f".format(task.rewardUsdt)} USDT",
                        color = NumberOneColors.Obsidian,
                        fontWeight = FontWeight.Black,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
            Text(task.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "${tr(platform.label)} · ${tr("المتبقي")} ${task.remaining}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            when (phase) {
                null -> Button(
                    onClick = onOpen,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.GoldMid, contentColor = NumberOneColors.Obsidian)
                ) { Text(tr("تنفيذ المهمة"), fontWeight = FontWeight.Bold) }

                DailyTasksViewModel.Phase.Starting -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                    Text(tr("جارٍ التجهيز…"))
                }

                is DailyTasksViewModel.Phase.Waiting -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    Text("${tr("انتظر")} ${phase.secondsLeft} ${tr("ث")}", color = NumberOneColors.GoldMid)
                }

                DailyTasksViewModel.Phase.Claiming -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("جارٍ الاستلام…"))
                }

                DailyTasksViewModel.Phase.Ready -> Button(
                    onClick = onClaim,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = NumberOneColors.GoldMid, contentColor = NumberOneColors.Obsidian)
                ) { Text(tr("استلام المكافأة"), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun PlatformBadge(platform: EarnPlatforms.Info) {
    val textColor = if (platform.color.luminance() > 0.5f) Color.Black else Color.White
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(platform.color),
            contentAlignment = Alignment.Center
        ) {
            Text(platform.glyph, color = textColor, fontWeight = FontWeight.Black)
        }
        Text(tr(platform.label), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}
