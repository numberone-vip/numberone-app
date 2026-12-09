package com.numberone.numberone.core.components

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.numberone.numberone.core.error.AppLocale
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.core.util.ReceiptFile
import java.time.LocalDate

// ---------------------------------------------------------------------------
// Status model
// ---------------------------------------------------------------------------

enum class StatusTone { SUCCESS, PENDING, ERROR, NEUTRAL }

private val SUCCESS_STATUSES = setOf("approved", "credited", "completed", "active", "verified", "paid", "delivered")
private val ERROR_STATUSES = setOf("rejected", "declined", "failed", "cancelled", "canceled", "expired")

/** Shared gold-edge brush used on royal surfaces that are not already covered by RoyalCard. */
private val RoyalEdge: Brush
    get() = Brush.linearGradient(
        listOf(NumberOneColors.GoldDeep.copy(alpha = 0.45f), NumberOneColors.DarkBorder)
    )

fun statusTone(status: String?): StatusTone {
    val s = status.orEmpty().trim().lowercase()
    return when {
        s.isEmpty() -> StatusTone.NEUTRAL
        s in SUCCESS_STATUSES -> StatusTone.SUCCESS
        s in ERROR_STATUSES -> StatusTone.ERROR
        else -> StatusTone.PENDING
    }
}

fun statusLabel(status: String?): String = when (status.orEmpty().trim().lowercase()) {
    "approved" -> tr("معتمد")
    "credited" -> tr("مُضاف للرصيد")
    "completed" -> tr("مكتمل")
    "active" -> tr("نشط")
    "verified" -> tr("متحقق")
    "paid" -> tr("مدفوع")
    "delivered" -> tr("تم التسليم")
    "rejected", "declined" -> tr("مرفوض")
    "cancelled", "canceled" -> tr("ملغى")
    "expired" -> tr("منتهي")
    "failed" -> tr("فشل")
    "awaiting_payment" -> tr("بانتظار الدفع")
    "", "pending", "submitted", "payment_review" -> tr("قيد المراجعة")
    else -> status.orEmpty().replace('_', ' ')
}

@Composable
private fun isDarkTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable fun successColor(): Color = if (isDarkTheme()) NumberOneColors.SuccessOnDark else NumberOneColors.SuccessOnLight
@Composable fun warningColor(): Color = if (isDarkTheme()) NumberOneColors.WarningOnDark else NumberOneColors.WarningOnLight
@Composable fun dangerColor(): Color = if (isDarkTheme()) NumberOneColors.DangerOnDark else NumberOneColors.DangerOnLight

@Composable
private fun toneColor(tone: StatusTone): Color = when (tone) {
    StatusTone.SUCCESS -> successColor()
    StatusTone.PENDING -> warningColor()
    StatusTone.ERROR -> dangerColor()
    StatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Color-coded status pill: Approved = green, Pending = amber, Rejected = red. */
@Composable
fun StatusChip(status: String?, modifier: Modifier = Modifier) {
    val color = toneColor(statusTone(status))
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        contentColor = color
    ) {
        Text(
            text = statusLabel(status),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ---------------------------------------------------------------------------
// Layout
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NOTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("رجوع"))
                }
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
            navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
            actionIconContentColor = MaterialTheme.colorScheme.onBackground
        )
    )
}

/** Standard scrollable screen: top bar, 16dp screen padding, 12dp spacing, safe-area insets from Scaffold. */
@Composable
fun NOScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { NOTopBar(title = title, onBack = onBack, actions = actions) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

/**
 * Standard content card. Now a royal card painted with the card gradient and a gold edge.
 * Pass [onClick] to make the whole card tappable.
 */
@Composable
fun NOCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    // Soft tonal surface with no border: content groups stay calm instead of boxed.
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

@Composable
fun SectionTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Buttons
// ---------------------------------------------------------------------------

/**
 * Primary full-width CTA painted with the gold gradient.
 * Shows a spinner inside the button while loading.
 */
@Composable
fun NOButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    RoyalButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        loading = loading
    )
}

/** Filled button in a given tone, used for approve (green) and reject-style actions. */
@Composable
fun ToneButton(
    text: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val shape = RoundedCornerShape(14.dp)
    val fill: Brush = if (enabled) SolidColor(color) else SolidColor(NumberOneColors.Graphite)
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (enabled) Color.White else NumberOneColors.DarkMutedText,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ---------------------------------------------------------------------------
// Hero, brand and tiles
// ---------------------------------------------------------------------------

/** Obsidian to champagne gold gradient used by the logo mark and the hero card. */
private val BrandGradient = listOf(
    NumberOneColors.Obsidian,
    NumberOneColors.WarmBlack,
    NumberOneColors.InkOnGold,
    NumberOneColors.GoldDeep
)

/** Obsidian and gold gradient logo mark. */
@Composable
fun BrandMark(size: Dp = 64.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(BrandGradient)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "N1",
            color = Color.White,
            fontWeight = FontWeight.Black,
            fontSize = (size.value * 0.36f).sp
        )
    }
}

/** Featured gradient balance card. The footer slot holds quick actions or badges. */
@Composable
fun BalanceHeroCard(
    label: String,
    amount: String,
    modifier: Modifier = Modifier,
    footer: (@Composable ColumnScope.() -> Unit)? = null
) {
    val shape = RoundedCornerShape(24.dp)
    val glow = NumberOneColors.GoldMid
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(18.dp, shape, ambientColor = glow, spotColor = glow)
            .clip(shape)
            .background(Brush.linearGradient(BrandGradient))
            .drawBehind {
                // Soft light bloom in the top corner for a glassy finish.
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.26f), Color.Transparent),
                        center = Offset(size.width * 0.9f, size.height * 0.05f),
                        radius = size.width * 0.7f
                    )
                )
            }
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.04f))),
                shape
            )
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = 0.78f)
            )
            Text(
                amount,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black,
                color = Color.White
            )
            if (footer != null) {
                footer()
            }
        }
    }
}

/**
 * Square-ish navigation tile with an icon, title and subtitle.
 * Uses the card gradient by default and the gold gradient when [highlighted].
 */
@Composable
fun ActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    val shape = RoundedCornerShape(20.dp)
    val background: Brush = if (highlighted) NumberOneColors.GoldGradient else NumberOneColors.CardGradient
    val edge: Brush = if (highlighted) SolidColor(Color.White.copy(alpha = 0.22f)) else RoyalEdge
    val titleColor = if (highlighted) NumberOneColors.InkOnGold else MaterialTheme.colorScheme.onSurface
    val subtitleColor = if (highlighted) NumberOneColors.InkOnGold.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
    val accent = if (highlighted) NumberOneColors.InkOnGold else MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 128.dp)
            .shadow(
                elevation = if (highlighted) 10.dp else 6.dp,
                shape = shape,
                ambientColor = if (highlighted) NumberOneColors.GoldMid else Color.Black,
                spotColor = NumberOneColors.GoldDeep
            )
            .clip(shape)
            .background(background)
            .border(1.dp, edge, shape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall, color = titleColor)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subtitleColor
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Top notifications
// ---------------------------------------------------------------------------

/**
 * Host for in-app notifications. Place it inside a Box and align it to TopCenter with
 * status-bar padding: each message is a floating pill that slides in from the top edge.
 */
@Composable
fun TopSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
        snackbar = { data -> FloatingPillSnackbar(data) }
    )
}

@Composable
private fun FloatingPillSnackbar(data: SnackbarData) {
    val visibleState = remember { MutableTransitionState(false) }
    LaunchedEffect(Unit) { visibleState.targetState = true }
    val shape = RoundedCornerShape(50)
    AnimatedVisibility(
        visibleState = visibleState,
        enter = slideInVertically(initialOffsetY = { -it * 2 }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { -it * 2 }) + fadeOut()
    ) {
        Row(
            modifier = Modifier
                .shadow(14.dp, shape, ambientColor = NumberOneColors.GoldMid, spotColor = NumberOneColors.GoldMid)
                .clip(shape)
                .background(NumberOneColors.GoldGradient)
                .border(1.dp, Color.White.copy(alpha = 0.22f), shape)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = data.visuals.message,
                color = NumberOneColors.InkOnGold,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f, fill = false)
            )
            val actionLabel = data.visuals.actionLabel
            if (actionLabel != null) {
                TextButton(onClick = { data.performAction() }) {
                    Text(actionLabel, color = NumberOneColors.InkOnGold, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Copy, dates and feedback
// ---------------------------------------------------------------------------

/** Shows a labelled value with a copy-to-clipboard button. */
@Composable
fun CopyField(label: String, value: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, RoyalEdge, shape)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = {
                clipboard.setText(AnnotatedString(value))
                copiedToast(context)
            }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ"), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

fun copiedToast(context: Context) {
    Toast.makeText(context, if (AppLocale.isArabic) tr("تم النسخ") else "Copied", Toast.LENGTH_SHORT).show()
}

/** Pill showing an expiry date. Turns red once the date has passed. */
@Composable
fun ExpiryBadge(expiry: String?, modifier: Modifier = Modifier) {
    if (expiry.isNullOrBlank()) return
    val instant = runCatching { java.time.Instant.parse(expiry.trim()) }.getOrNull()
        ?: runCatching { java.time.OffsetDateTime.parse(expiry.trim()).toInstant() }.getOrNull()
    val date = instant?.atZone(java.time.ZoneId.systemDefault())?.toLocalDate()
        ?: runCatching { LocalDate.parse(expiry.trim().take(10)) }.getOrNull()
    val expired = if (instant != null) instant.isBefore(java.time.Instant.now())
        else (date != null && date.isBefore(LocalDate.now()))
    val color = if (expired) dangerColor() else MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        contentColor = color
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(
                text = (if (expired) tr("انتهى في ") else tr("ينتهي في ")) + formatDateTime(expiry),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/** Compact, readable timestamp from an ISO string, e.g. "2026-11-20 10:30". */
fun formatDateTime(raw: String?): String {
    if (raw.isNullOrBlank()) return "—"
    val s = raw.trim()
    val instant = runCatching { java.time.Instant.parse(s) }.getOrNull()
        ?: runCatching { java.time.OffsetDateTime.parse(s).toInstant() }.getOrNull()
    if (instant != null) {
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", java.util.Locale.US)
        return instant.atZone(java.time.ZoneId.systemDefault()).format(fmt)
    }
    return s.replace('T', ' ').take(16)
}

/** Inline notice box. */
@Composable
fun NoticeBanner(text: String, isError: Boolean, modifier: Modifier = Modifier) {
    val color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = color.copy(alpha = 0.12f)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Filled.Warning else Icons.Filled.Schedule,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp)
            )
            Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Standard loading bar plus error and success notices for a screen. */
@Composable
fun FeedbackBanner(loading: Boolean, error: String?, message: String?) {
    if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    if (error != null) NoticeBanner(text = error, isError = true)
    if (message != null) NoticeBanner(text = message, isError = false)
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(vertical = 12.dp)
    )
}

/**
 * Backwards-compatible wrapper: shows a locally picked receipt with explicit confirm and cancel
 * buttons before anything is uploaded. Delegates to the shared [ReceiptPreviewCard].
 */
@Composable
fun ReceiptConfirmCard(
    file: ReceiptFile,
    loading: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    ReceiptPreviewCard(
        file = file,
        loading = loading,
        onConfirm = onConfirm,
        onReplace = onCancel,
        onRemove = onCancel
    )
}

