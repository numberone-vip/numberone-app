package com.numberone.numberone.core.components

import com.numberone.numberone.core.ui.layeredGlass

import androidx.compose.foundation.layout.ColumnScope

import androidx.compose.material3.HorizontalDivider

import androidx.compose.ui.semantics.Role

import androidx.compose.foundation.clickable

import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.util.parseInstantOrNull
import kotlinx.coroutines.delay

/** Live "expires in ..."pill. Ticks every second in the last hour, every 30 s otherwise. */
@Composable
fun ExpiryCountdown(expiresAt: String?, modifier: Modifier = Modifier) {
    val target = remember(expiresAt) { parseInstantOrNull(expiresAt)?.toEpochMilli() } ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(target) {
        while (true) {
            now = System.currentTimeMillis()
            val left = target - now
            if (left <= 0) break
            delay(if (left < 3_600_000L) 1_000L else 30_000L)
        }
    }
    val left = target - now
    val color = when {
        left <= 0 -> dangerColor()
        left < 10 * 60_000L -> dangerColor()
        left < 24 * 3_600_000L -> warningColor()
        else -> successColor()
    }
    val text = when {
        left <= 0 -> tr("انتهت الصلاحية")
        left >= 24 * 3_600_000L -> {
            val days = left / (24 * 3_600_000L)
            val hours = (left % (24 * 3_600_000L)) / 3_600_000L
            trf("ينتهي خلال {0} يوم {1} س", ltr("$days"), ltr("$hours"))
        }
        left >= 3_600_000L -> {
            val hours = left / 3_600_000L
            val minutes = (left % 3_600_000L) / 60_000L
            trf("ينتهي خلال {0} س {1} د", ltr("$hours"), ltr("$minutes"))
        }
        else -> {
            val minutes = left / 60_000L
            val seconds = (left % 60_000L) / 1_000L
            tr("ينتهي خلال ") + ltr("%02d:%02d".format(minutes, seconds))
        }
    }
    Surface(modifier = modifier, shape = RoundedCornerShape(50), color = color.copy(alpha = 0.14f), contentColor = color) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Navigation row inside a [GroupedSurface]: icon, title, subtitle and a chevron that mirrors in RTL.
 * No box of its own; a hairline under it separates it from the next row when [showDivider] is true.
 */
@Composable
fun ActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    showDivider: Boolean = true
) {
    val accent = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            IconBadge(icon, tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary, size = 42.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = accent)
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 56.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
        }
    }
}

/** One continuous glass surface that holds a list of rows. Rows add their own hairlines. */
@Composable
fun GroupedSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .layeredGlass(radius = 20.dp, elevation = 8.dp)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        content = content
    )
}

