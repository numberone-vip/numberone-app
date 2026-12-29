package com.numberone.numberone.presentation.screens.auth

import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.numberone.numberone.R
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.core.components.warningColor
import com.numberone.numberone.core.util.SupportContacts
import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.launch
import com.numberone.numberone.presentation.screens.support.GuestSupportDialog

// ---------------------------------------------------------------------------
// Palette: obsidian, warm black and champagne gold. Every surface is painted
// from the same royal gradients used by RoyalSurfaces and NumberOneComponents.
// ---------------------------------------------------------------------------

internal data class AuthPalette(
    val background: Color,
    val card: Color,
    val onCard: Color,
    val muted: Color,
    val fieldBg: Color,
    val fieldBorder: Color,
    val accent: Color,
    val accentSoft: Color,
    val danger: Color,
    val success: Color,
    val backgroundBrush: Brush = SolidColor(Color.Unspecified),
    val cardBrush: Brush = SolidColor(Color.Unspecified),
    val fieldBrush: Brush = SolidColor(Color.Unspecified)
)

internal val AuthAccent = NumberOneColors.Champagne

/** Deep obsidian header that melts into warm gold at its base, the same tone as the hero cards. */
internal val AuthHeaderBrush: Brush = Brush.verticalGradient(
    listOf(NumberOneColors.Obsidian, NumberOneColors.WarmBlack, NumberOneColors.GoldDeep)
)

/** Gold hairline used on emblems, outlined buttons and card edges. */
internal val AuthAccentBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.Champagne, NumberOneColors.GoldMid, NumberOneColors.GoldDeep)
)

/** Subtle gold edge that fades into the dark border tone, shared with RoyalCard. */
internal val AuthHairlineBrush: Brush = Brush.linearGradient(
    listOf(NumberOneColors.GoldDeep.copy(alpha = 0.45f), NumberOneColors.DarkBorder)
)

/** Primary action: the signature gold gradient. Text on it is always InkOnGold. */
internal val AuthButtonBrush: Brush = NumberOneColors.GoldGradient

@Composable
internal fun authPalette(): AuthPalette {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (dark) {
        AuthPalette(
            background = NumberOneColors.Obsidian,
            card = NumberOneColors.Onyx,
            onCard = NumberOneColors.DarkText,
            muted = NumberOneColors.DarkMutedText,
            fieldBg = NumberOneColors.DarkSurfaceHighest,
            fieldBorder = NumberOneColors.DarkBorder,
            accent = NumberOneColors.Champagne,
            accentSoft = NumberOneColors.Champagne.copy(alpha = 0.12f),
            danger = NumberOneColors.DangerOnDark,
            success = NumberOneColors.Emerald,
            backgroundBrush = NumberOneColors.BackgroundGradient,
            cardBrush = NumberOneColors.CardGradient,
            fieldBrush = NumberOneColors.CardGradient
        )
    } else {
        AuthPalette(
            background = NumberOneColors.LightBackground,
            card = Color.White,
            onCard = NumberOneColors.LightInk,
            muted = NumberOneColors.LightMutedText,
            fieldBg = NumberOneColors.LightSurfaceLow,
            fieldBorder = NumberOneColors.LightBorder,
            accent = NumberOneColors.GoldMid,
            accentSoft = NumberOneColors.GoldMid.copy(alpha = 0.09f),
            danger = NumberOneColors.LightError,
            success = NumberOneColors.EmeraldDeep,
            backgroundBrush = SolidColor(NumberOneColors.LightBackground),
            cardBrush = SolidColor(Color.White),
            fieldBrush = SolidColor(NumberOneColors.LightSurfaceLow)
        )
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// ---------------------------------------------------------------------------
// Page scaffold: obsidian header with gold ornaments, emblem straddling the edge,
// and a floating royal card with a hairline gold edge.
// ---------------------------------------------------------------------------

@Composable
internal fun AuthScaffold(
    palette: AuthPalette,
    headerHeight: Dp,
    onBack: (() -> Unit)? = null,
    headerBrush: Brush = AuthHeaderBrush,
    accentBrush: Brush = AuthAccentBrush,
    accentGlow: Color = NumberOneColors.GoldMid,
    ornamentColor: Color = NumberOneColors.Champagne,
    emblemRes: Int = R.drawable.ic_login_logo,
    emblemCard: Boolean = false,
    topEnd: (@Composable () -> Unit)? = null,
    header: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    WhiteStatusBarIcons()
    val emblemSize = 92.dp
    val overlap = emblemSize / 2
    val cardShape = RoundedCornerShape(32.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.backgroundBrush)
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        Box(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(headerHeight)
                    .clip(RoundedCornerShape(bottomStart = 40.dp, bottomEnd = 40.dp))
                    .background(headerBrush)
                    .drawBehind { drawHeaderOrnaments(ornamentColor) }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(horizontal = 28.dp)
                        .padding(bottom = overlap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    content = header
                )
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = tr("رجوع"),
                            tint = NumberOneColors.Champagne
                        )
                    }
                }
            }

            if (topEnd != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(12.dp)
                ) { topEnd() }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = headerHeight - overlap)
                    .padding(horizontal = 20.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = overlap)
                        .shadow(16.dp, cardShape, ambientColor = Color.Black, spotColor = NumberOneColors.GoldDeep)
                        .clip(cardShape)
                        .background(palette.cardBrush)
                        .border(1.dp, AuthHairlineBrush, cardShape)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 22.dp, end = 22.dp, top = overlap + 14.dp, bottom = 26.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        content = content
                    )
                }
                AuthEmblem(
                    palette = palette,
                    size = emblemSize,
                    modifier = Modifier.align(Alignment.TopCenter),
                    brush = accentBrush,
                    headerBrush = headerBrush,
                    glow = accentGlow,
                    drawableRes = emblemRes,
                    card = emblemCard
                )
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(28.dp))
    }
}

/** Champagne glow in the corner and two hairline arcs at the base of the header. */
private fun DrawScope.drawHeaderOrnaments(ornament: Color) {
    val glowCenter = Offset(size.width * 0.92f, size.height * 0.04f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(ornament.copy(alpha = 0.22f), Color.Transparent),
            center = glowCenter,
            radius = size.width * 0.6f
        ),
        radius = size.width * 0.6f,
        center = glowCenter
    )
    val arcCenter = Offset(size.width * 0.5f, size.height * 1.08f)
    drawCircle(
        color = ornament.copy(alpha = 0.20f),
        radius = size.width * 0.42f,
        center = arcCenter,
        style = Stroke(width = 1.dp.toPx())
    )
    drawCircle(
        color = ornament.copy(alpha = 0.10f),
        radius = size.width * 0.56f,
        center = arcCenter,
        style = Stroke(width = 1.dp.toPx())
    )
}

/** Status bar icons stay light over the dark header, then revert when leaving the screen. */
@Composable
private fun WhiteStatusBarIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        if (window == null) {
            onDispose { }
        } else {
            val controller = WindowCompat.getInsetsController(window, view)
            val previous = controller.isAppearanceLightStatusBars
            controller.isAppearanceLightStatusBars = false
            onDispose { controller.isAppearanceLightStatusBars = previous }
        }
    }
}

@Composable
internal fun AuthEmblem(
    palette: AuthPalette,
    size: Dp,
    modifier: Modifier = Modifier,
    brush: Brush = AuthAccentBrush,
    headerBrush: Brush = AuthHeaderBrush,
    glow: Color = NumberOneColors.GoldMid,
    drawableRes: Int = R.drawable.ic_login_logo,
    card: Boolean = true
) {
    val shape = RoundedCornerShape(if (card) 24.dp else 30.dp)
    val width = if (card) size * 1.3f else size
    Box(
        modifier = modifier
            .size(width = width, height = size)
            .shadow(20.dp, shape, ambientColor = glow, spotColor = glow)
            .clip(shape)
            .background(headerBrush)
            .border(BorderStroke(1.5.dp, brush), shape),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(drawableRes),
            contentDescription = tr("شعار التطبيق"),
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        )
    }
}

/** Gold-tinted "secure connection" pill shown in the header. */
@Composable
internal fun SecurePill(text: String, tint: Color = NumberOneColors.Champagne) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.10f))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(
            text = text,
            color = NumberOneColors.Ivory,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ---------------------------------------------------------------------------
// Inputs and buttons
// ---------------------------------------------------------------------------

@Composable
internal fun AuthTextField(
    palette: AuthPalette,
    label: String,
    hint: String,
    value: String,
    onValueChange: (String) -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    val borderColor by animateColorAsState(
        targetValue = if (focused) palette.accent else palette.fieldBorder,
        label = "authFieldBorder"
    )
    val iconTint by animateColorAsState(
        targetValue = if (focused) palette.accent else palette.muted,
        label = "authFieldIcon"
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.6f),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (focused) palette.accent else palette.muted
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .clip(shape)
                .background(palette.fieldBrush)
                .border(if (focused) 1.5.dp else 1.dp, borderColor, shape)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = hint,
                        color = palette.muted.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = { raw -> onValueChange(raw.replace("\n", "").replace("\r", "").replace("\u200E", "").replace("\u200F", "").replace("\u202A", "").replace("\u202C", "")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .semantics {
                            contentDescription = label
                            if (visualTransformation != VisualTransformation.None) password()
                        },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.onCard, textDirection = androidx.compose.ui.text.style.TextDirection.ContentOrLtr),
                    cursorBrush = SolidColor(palette.accent),
                    visualTransformation = visualTransformation,
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions
                )
            }
            trailing?.invoke()
        }
    }
}

/** Gold gradient primary button with ink text, the signature action of the app. */
@Composable
internal fun AuthPrimaryButton(
    palette: AuthPalette,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    enabled: Boolean = true,
    brush: Brush = AuthButtonBrush,
    glow: Color = NumberOneColors.GoldMid,
    contentColor: Color = NumberOneColors.InkOnGold
) {
    val shape = RoundedCornerShape(18.dp)
    val active = enabled && !loading
    Box(
        modifier = modifier
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .shadow(if (active) 14.dp else 0.dp, shape, ambientColor = glow, spotColor = glow)
            .clip(shape)
            .background(brush)
            .border(1.dp, Color.White.copy(alpha = 0.22f), shape)
            .clickable(enabled = active, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(22.dp)
                    .semantics { contentDescription = tr("جارٍ التحميل") },
                color = contentColor,
                strokeWidth = 2.5.dp
            )
        } else {
            Text(
                text = text,
                color = contentColor,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
internal fun AuthSquareIconButton(
    palette: AuthPalette,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    brush: Brush = AuthAccentBrush
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = Modifier
            .size(56.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .shadow(8.dp, shape, ambientColor = NumberOneColors.GoldMid, spotColor = NumberOneColors.GoldDeep)
            .clip(shape)
            .background(palette.cardBrush)
            .border(1.dp, brush, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = palette.accent, modifier = Modifier.size(28.dp))
    }
}

@Composable
internal fun AuthNotice(palette: AuthPalette, text: String, isError: Boolean) {
    val tone = if (isError) palette.danger else palette.success
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .clip(shape)
            .background(tone.copy(alpha = 0.10f))
            .border(1.dp, tone.copy(alpha = 0.35f), shape)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (isError) Icons.Filled.Warning else Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = tone,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = text,
            color = palette.onCard,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
    }
}

// ---------------------------------------------------------------------------
// Password strength bar
// ---------------------------------------------------------------------------

@Composable
internal fun PasswordStrengthBar(palette: AuthPalette, password: String) {
    val strength = remember(password) { evaluatePasswordStrength(password) }
    val warning = warningColor()
    val activeColor by animateColorAsState(
        targetValue = when (strength) {
            PasswordStrength.NONE -> palette.fieldBorder
            PasswordStrength.WEAK -> palette.danger
            PasswordStrength.FAIR -> warning
            PasswordStrength.GOOD -> NumberOneColors.Champagne
            PasswordStrength.STRONG -> palette.success
        },
        label = "passwordStrengthColor"
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(4) { index ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (index < strength.level) activeColor else palette.fieldBorder)
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("قوة كلمة المرور"), color = palette.muted, style = MaterialTheme.typography.labelSmall)
            Text(
                text = strength.label,
                color = activeColor,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
        }
        if (strength == PasswordStrength.WEAK || strength == PasswordStrength.FAIR) {
            Text(
                text = tr("استخدم 8 أحرف أو أكثر مع مزيج من الأحرف الكبيرة والأرقام والرموز"),
                color = palette.muted,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Forgot password: account recovery goes through support (WhatsApp / Telegram)
// ---------------------------------------------------------------------------

/** Where the reset link sends the user. Must be listed under Supabase > Auth > URL Configuration. */
private const val PASSWORD_RESET_REDIRECT_URL = "https://vip.numberone-vip.aclclouds.online/reset.html"

@Composable
internal fun ForgotPasswordDialog(palette: AuthPalette, email: String, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(email) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        containerColor = NumberOneColors.Onyx,
        titleContentColor = palette.onCard,
        textContentColor = palette.muted,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = tr("نسيت كلمة المرور؟"),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (sent) {
                    Text(
                        tr("أرسلنا رابط إعادة تعيين كلمة المرور إلى بريدك الإلكتروني. افتح الرسالة واتبع التعليمات، وتفقّد مجلد الرسائل غير المرغوب فيها إن لم تجدها."),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        tr("أدخل بريدك الإلكتروني المسجّل وسنرسل إليك رابط إعادة التعيين."),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    AuthTextField(
                        palette = palette,
                        label = tr("البريد الإلكتروني"),
                        hint = tr("أدخل بريدك الإلكتروني"),
                        value = address,
                        onValueChange = { address = it },
                        icon = Icons.Filled.Email,
                        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email)
                    )
                    error?.let {
                        Text(it, color = palette.danger, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        confirmButton = {
            if (sent) {
                TextButton(onClick = onDismiss) {
                    Text(tr("إغلاق"), color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            } else {
                TextButton(
                    enabled = !sending && address.isNotBlank(),
                    onClick = {
                        sending = true
                        error = null
                        scope.launch {
                            try {
                                SupabaseClientProvider.client.auth.resetPasswordForEmail(
                                    email = address.trim(),
                                    redirectUrl = PASSWORD_RESET_REDIRECT_URL
                                )
                                sent = true
                            } catch (e: Exception) {
                                error = tr("تعذّر إرسال الرابط. تحقق من البريد وحاول مجدداً.")
                            } finally {
                                sending = false
                            }
                        }
                    }
                ) {
                    Text(tr("إرسال"), color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            if (!sent) {
                TextButton(onClick = onDismiss, enabled = !sending) {
                    Text(tr("إلغاء"), color = palette.muted)
                }
            }
        }
    )
}

@Composable
private fun SupportChannelButton(
    palette: AuthPalette,
    text: String,
    icon: ImageVector,
    brand: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(palette.cardBrush)
            .border(1.dp, brand.copy(alpha = 0.55f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = brand, modifier = Modifier.size(22.dp))
        Text(
            text = text,
            color = palette.onCard,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun openLink(context: Context, uri: Uri) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (e: Exception) {
        Toast.makeText(context, tr("تعذر فتح الرابط. تأكد من تثبيت التطبيق."), Toast.LENGTH_SHORT).show()
    }
}

@androidx.compose.runtime.Composable
fun PhoneAuthCard(
    countryCode: String,
    phoneNumber: String,
    otpCode: String,
    otpSent: Boolean,
    cooldownSec: Int,
    loading: Boolean,
    errorMessage: String?,
    onCountryCodeClick: () -> Unit,
    onPhoneChange: (String) -> Unit,
    onOtpChange: (String) -> Unit,
    onSendOtp: () -> Unit,
    onVerifyOtp: () -> Unit,
    onEditPhone: () -> Unit,
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    androidx.compose.runtime.LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrBlank()) {
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        }
    }

    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
        color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            androidx.compose.material3.MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
        ),
        modifier = androidx.compose.ui.Modifier.fillMaxWidth()
    ) {
        androidx.compose.animation.AnimatedContent(
            targetState = otpSent,
            transitionSpec = {
                (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240)) +
                    androidx.compose.animation.slideInHorizontally { it / 3 }) togetherWith
                    (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) +
                        androidx.compose.animation.slideOutHorizontally { -it / 3 })
            },
            label = "phone_auth_card_step",
            modifier = androidx.compose.ui.Modifier.padding(18.dp)
        ) { isOtp ->
            if (!isOtp) {
                androidx.compose.foundation.layout.Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
                ) {
                    androidx.compose.foundation.layout.Row(
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.Surface(
                            onClick = onCountryCodeClick,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                            color = androidx.compose.material3.MaterialTheme.colorScheme.surface,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                androidx.compose.material3.MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
                            ),
                            modifier = androidx.compose.ui.Modifier.height(56.dp)
                        ) {
                            androidx.compose.foundation.layout.Row(
                                modifier = androidx.compose.ui.Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)
                            ) {
                                androidx.compose.material3.Text(countryCode, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                androidx.compose.material3.Icon(
                                    androidx.compose.material.icons.Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null
                                )
                            }
                        }
                        androidx.compose.material3.OutlinedTextField(
                            value = phoneNumber,
                            onValueChange = onPhoneChange,
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                            label = { androidx.compose.material3.Text(tr("رقم الهاتف", "Phone number")) },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone
                            ),
                            modifier = androidx.compose.ui.Modifier.weight(1f)
                        )
                    }
                    if (!errorMessage.isNullOrBlank()) {
                        androidx.compose.material3.Text(
                            text = errorMessage,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                        )
                    }
                    com.numberone.numberone.core.components.RoyalButton(
                        text = if (loading) tr("جاري الإرسال...", "Sending...") else tr("إرسال رمز التحقق", "Send OTP"),
                        onClick = onSendOtp,
                        enabled = !loading && phoneNumber.length >= 7,
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth()
                    )
                }
            } else {
                androidx.compose.foundation.layout.Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)
                ) {
                    androidx.compose.foundation.layout.Row(
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.Text(
                            text = "$countryCode $phoneNumber",
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                        )
                        androidx.compose.material3.TextButton(onClick = onEditPhone) {
                            androidx.compose.material3.Text(tr("تغيير", "Change"))
                        }
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = otpCode,
                        onValueChange = { v ->
                            val clean = v.filter(Char::isDigit).take(6)
                            onOtpChange(clean)
                            if (clean.length == 6) onVerifyOtp()
                        },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword
                        ),
                        decorationBox = {
                            androidx.compose.foundation.layout.Row(
                                modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.CenterHorizontally)
                            ) {
                                repeat(6) { idx ->
                                    val ch = otpCode.getOrNull(idx)?.toString().orEmpty()
                                    val active = otpCode.length == idx
                                    val border by androidx.compose.animation.animateColorAsState(
                                        targetValue = if (active) {
                                            androidx.compose.material3.MaterialTheme.colorScheme.primary
                                        } else {
                                            androidx.compose.material3.MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                        },
                                        label = "otp_cell_border"
                                    )
                                    androidx.compose.foundation.layout.Box(
                                        contentAlignment = androidx.compose.ui.Alignment.Center,
                                        modifier = androidx.compose.ui.Modifier
                                            .size(width = 44.dp, height = 52.dp)
                                            .background(
                                                androidx.compose.material3.MaterialTheme.colorScheme.surface,
                                                androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                                            )
                                            .border(
                                                if (active) 2.dp else 1.dp,
                                                border,
                                                androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                                            )
                                    ) {
                                        androidx.compose.material3.Text(
                                            text = ch,
                                            style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    )
                    com.numberone.numberone.core.components.RoyalButton(
                        text = if (loading) tr("جاري التحقق...", "Verifying...") else tr("تأكيد الدخول", "Verify & Sign In"),
                        onClick = onVerifyOtp,
                        enabled = !loading && otpCode.length == 6,
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth()
                    )
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        if (cooldownSec > 0) {
                            androidx.compose.material3.Text(
                                text = tr("إعادة الإرسال خلال ${cooldownSec}ث", "Resend in ${cooldownSec}s"),
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                            )
                        } else {
                            androidx.compose.material3.TextButton(onClick = onSendOtp) {
                                androidx.compose.material3.Text(tr("إعادة إرسال الرمز", "Resend code"))
                            }
                        }
                    }
                }
            }
        }
    }
}
