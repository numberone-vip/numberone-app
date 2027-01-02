package com.numberone.numberone.presentation.screens.auth

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection

import com.numberone.numberone.core.ui.theme.NewYear2027TopBar
import com.numberone.numberone.core.ui.theme.NewYear2027Sparkles

import com.numberone.numberone.core.localization.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.fragment.app.FragmentActivity
import com.numberone.numberone.R
import com.numberone.numberone.core.security.BiometricAuthManager
import com.numberone.numberone.core.localization.AppLanguage
import com.numberone.numberone.core.legal.LegalDocument
import com.numberone.numberone.core.legal.LegalDocuments
import com.numberone.numberone.core.components.RoyalButton
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.di.AppContainer
import com.numberone.numberone.presentation.viewmodel.AuthMethod
import com.numberone.numberone.presentation.viewmodel.LoginViewModel
import com.numberone.numberone.presentation.viewmodel.LoginUiState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    onLoginSuccess: () -> Unit,
    onCreateAccountClick: () -> Unit,
    onOpenSupportChat: (() -> Unit)? = null,
    onContinueAsGuest: (() -> Unit)? = null
) {
    val state = viewModel.uiState

    androidx.compose.runtime.LaunchedEffect(state.otpCooldownSec) {
        val cooldown = state.otpCooldownSec
        if (cooldown > 0) {
            kotlinx.coroutines.delay(1000L)
            viewModel.tickOtpCooldown()
        }
    }

    val palette = authPalette()
    val scope = rememberCoroutineScope()
    val prefs = AppContainer.appPreferences
    val language by prefs.appLanguage.collectAsState(initial = AppLanguage.ARABIC)
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val activity = remember(context) { context.findActivity() as? FragmentActivity }
    val biometricAvailable = remember(context) { BiometricAuthManager.isAvailable(context) }

    var showForgotPassword by remember { mutableStateOf(false) }
    var showEnableBiometric by remember { mutableStateOf(false) }
    var legalDoc by remember { mutableStateOf<LegalDocument?>(null) }
    var phoneMode by remember { mutableStateOf(false) }

    val proceed: () -> Unit = {
        viewModel.resetLoginSuccess()
        onLoginSuccess()
    }

    // After a password sign-in, offer fingerprint login once (unless already enabled or declined).
    LaunchedEffect(state.isLoginSuccessful) {
        if (state.isLoginSuccessful) {
            val shouldOffer = state.authMethod == AuthMethod.EMAIL && biometricAvailable && activity != null &&
                !BiometricAuthManager.isOfferDeclined(context) &&
                !BiometricAuthManager.isEnabledFor(context, state.email)
            if (shouldOffer) showEnableBiometric = true else proceed()
        }
    }

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val reveal by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = 600),
        label = "loginReveal"
    )

    val obPrefs = remember(context) { context.getSharedPreferences("numberone_onboarding", android.content.Context.MODE_PRIVATE) }
    var showOb by remember { mutableStateOf(false) }
    var obIdx by remember { mutableStateOf(0) }
    if (showOb) {
        val slides = listOf(
            Triple(tr("أرقام مؤقتة لرسائل التحقق"), tr("اختر الدولة والخدمة، واستقبل رسالة التحقق داخل التطبيق خلال لحظات."), ""),
            Triple(tr("مكالمات دولية بالدقيقة"), tr("اتصل بأرقام في دول أخرى، وتُحسب التكلفة بالدقيقة حسب الدولة من رصيدك."), ""),
            Triple(tr("اشحن رصيدك بسهولة"), tr("أرسل طلب إيداع عبر الطرق المتاحة، وتابع حالته من شاشة المحفظة."), "")
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(NumberOneColors.BackgroundGradient)
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { obPrefs.edit().putBoolean("seen", true).apply(); showOb = false }) {
                        Text(tr("تخطي"), fontWeight = FontWeight.Bold, color = NumberOneColors.Champagne)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(slides[obIdx].third, style = MaterialTheme.typography.displayLarge)
                    Text(
                        slides[obIdx].first,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                        textAlign = TextAlign.Center,
                        color = NumberOneColors.GoldLight
                    )
                    Text(
                        slides[obIdx].second,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NumberOneColors.DarkMutedText,
                        textAlign = TextAlign.Center
                    )
                }
                RoyalButton(
                    text = if (obIdx < 2) tr("التالي") else tr("ابدأ الآن"),
                    onClick = {
                        if (obIdx < 2) obIdx++ else {
                            obPrefs.edit().putBoolean("seen", true).apply()
                            showOb = false
                        }
                    }
                )
            }
        }
        return
    }
    val nightBg = Brush.verticalGradient(
        colors = listOf(NumberOneColors.GoldMid.copy(alpha = 0.10f), Color(0xFF0B0F19)),
        startY = 0f,
        endY = 420f
    )
    val goldLoginText = NumberOneColors.GoldMid

    Box(modifier = Modifier.fillMaxSize().background(nightBg)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Language switch sits alone in the corner, away from all text.
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LanguageToggle(
                    isArabic = language.isArabic,
                    onSelect = { chosen -> scope.launch { prefs.setLanguage(chosen) } }
                )
            }

            NewYear2027TopBar(isAuth = true)

            // Compact brand block: round gold-rimmed logo, name, welcome line.
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color(0xFF111827))
                    .border(
                        1.5.dp,
                        Brush.linearGradient(listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep)),
                        androidx.compose.foundation.shape.CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "N1",
                    color = NumberOneColors.GoldMid,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                    fontWeight = FontWeight.Black,
                    style = MaterialTheme.typography.headlineSmall
                )
            }
            Text(
                text = "Number One",
                color = NumberOneColors.GoldMid,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = tr("أهلاً بعودتك"),
                color = NumberOneColors.Ivory,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() }
            )

            Column(
                modifier = Modifier.fillMaxWidth().graphicsLayer {
                    alpha = reveal
                    translationY = (1f - reveal) * 32f
                },
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = tr("أدخل بياناتك للمتابعة إلى عالم Number One"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NumberOneColors.DarkMutedText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                state.notice?.let { AuthNotice(palette, it, isError = false) }

                if (phoneMode) {
                    PhoneOtpSection(
                        palette = palette,
                        state = state,
                        onSend = { dialCode, phone, useWhatsApp ->
                            focusManager.clearFocus()
                            viewModel.sendPhoneOtp(dialCode, phone, useWhatsApp)
                        },
                        onCodeChange = viewModel::onOtpCodeChange,
                        onVerify = {
                            focusManager.clearFocus()
                            viewModel.verifyPhoneOtp()
                        },
                        onEditNumber = viewModel::editPhoneNumber,
                        onBackToEmail = { phoneMode = false }
                    )
                    return@Column
                }

                AuthTextField(
                    palette = palette,
                    label = tr("البريد الإلكتروني"),
                    hint = tr("أدخل بريدك الإلكتروني"),
                    value = state.email,
                    onValueChange = viewModel::onEmailChange,
                    icon = Icons.Filled.Email,
                    enabled = !state.isLoading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) })
                )

                AuthTextField(
                    palette = palette,
                    label = tr("كلمة المرور"),
                    hint = tr("أدخل كلمة المرور"),
                    value = state.password,
                    onValueChange = viewModel::onPasswordChange,
                    icon = Icons.Filled.Lock,
                    enabled = !state.isLoading,
                    visualTransformation = if (state.isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        focusManager.clearFocus()
                        viewModel.login()
                    }),
                    trailing = {
                        IconButton(onClick = viewModel::togglePasswordVisibility) {
                            Icon(
                                imageVector = if (state.isPasswordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (state.isPasswordVisible) tr("إخفاء كلمة المرور") else tr("إظهار كلمة المرور"),
                                tint = palette.muted
                            )
                        }
                    }
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { viewModel.openAiHelp() },
                        enabled = !state.isLoading
                    ) {
                        Text(tr("هل تحتاج مساعدة؟"), color = goldLoginText, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { showForgotPassword = true }, enabled = !state.isLoading) {
                        Text(tr("نسيت كلمة المرور؟"), color = goldLoginText, fontWeight = FontWeight.SemiBold)
                    }
                }

                state.errorMessage?.let { AuthNotice(palette, it, isError = true) }
                if (state.errorMessage != null && !state.isLoading) {
                    LoginFailureHelp(
                        palette = palette,
                        onCreateAccount = onCreateAccountClick,
                        onContactSupport = {
                            if (onOpenSupportChat != null) {
                                onOpenSupportChat()
                            } else {
                                com.numberone.numberone.core.util.SupportContacts.telegramUri()?.let { uri ->
                                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                                }
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GoldLoginButton(
                        text = tr("تسجيل الدخول"),
                        onClick = {
                            focusManager.clearFocus()
                            viewModel.login()
                        },
                        modifier = Modifier.weight(1f),
                        loading = state.isLoading,
                        enabled = state.email.isNotBlank() && state.password.isNotBlank()
                    )
                    if (biometricAvailable && activity != null) {
                        AuthSquareIconButton(
                            palette = palette,
                            icon = Icons.Filled.Fingerprint,
                            description = tr("الدخول بالبصمة"),
                            enabled = !state.isLoading,
                            onClick = {
                                focusManager.clearFocus()
                                if (BiometricAuthManager.isEnabled(context)) {
                                    BiometricAuthManager.unlock(
                                        activity = activity,
                                        onSuccess = { email, password -> viewModel.loginWithSavedCredentials(email, password) },
                                        onError = { message -> viewModel.showError(message) }
                                    )
                                } else {
                                    // Let the offer appear again after the next password sign-in.
                                    BiometricAuthManager.setOfferDeclined(context, false)
                                    viewModel.showNotice(tr("سجّل الدخول بكلمة المرور مرة واحدة، ثم فعّل الدخول بالبصمة عند ظهور الخيار."))
                                }
                            }
                        )
                    }
                }

                if (onContinueAsGuest != null) {
                    OutlinedButton(
                        onClick = onContinueAsGuest,
                        modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 8.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.65f))
                    ) {
                        Text(tr("تصفح الخدمات كضيف"), fontWeight = FontWeight.SemiBold, color = palette.accent)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f), color = palette.fieldBorder)
                    Text(tr("أو"), color = palette.muted, style = MaterialTheme.typography.labelMedium)
                    HorizontalDivider(modifier = Modifier.weight(1f), color = palette.fieldBorder)
                }

                // Google: bright dark surface, gold rim, multicolour "G".
                OutlinedButton(
                    onClick = {
                        focusManager.clearFocus()
                        viewModel.loginWithGoogle()
                    },
                    enabled = !state.isLoading,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, NumberOneColors.GoldMid),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xFF1E2536),
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = Color(0xFF4285F4), fontWeight = FontWeight.Black)) { append("G") }
                            withStyle(SpanStyle(color = Color(0xFFEA4335), fontWeight = FontWeight.Black)) { append("o") }
                            withStyle(SpanStyle(color = Color(0xFFFBBC05), fontWeight = FontWeight.Black)) { append("o") }
                            withStyle(SpanStyle(color = Color(0xFF4285F4), fontWeight = FontWeight.Black)) { append("g") }
                            withStyle(SpanStyle(color = Color(0xFF34A853), fontWeight = FontWeight.Black)) { append("l") }
                            withStyle(SpanStyle(color = Color(0xFFEA4335), fontWeight = FontWeight.Black)) { append("e") }
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = tr("المتابعة باستخدام Google"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }

                OutlinedButton(
                    onClick = { phoneMode = true },
                    enabled = !state.isLoading,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, NumberOneColors.GoldMid)
                ) {
                    Text(tr("الدخول برقم الهاتف (OTP)"), fontWeight = FontWeight.Bold, color = goldLoginText)
                }

                Text(
                    text = tr("ليس لديك حساب؟"),
                    color = NumberOneColors.DarkMutedText,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = onCreateAccountClick,
                    enabled = !state.isLoading,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, NumberOneColors.GoldMid),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = goldLoginText)
                ) {
                    Text(tr("إنشاء حساب جديد"), fontWeight = FontWeight.Bold)
                }

                // Support: gold-rimmed button with a chat icon. Opens the in-app support chat when wired.
                OutlinedButton(
                    onClick = {
                        focusManager.clearFocus()
                        if (onOpenSupportChat != null) {
                            onOpenSupportChat()
                        } else {
                            com.numberone.numberone.core.util.SupportContacts.telegramUri()?.let { uri ->
                                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.5.dp, NumberOneColors.GoldMid),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = NumberOneColors.GoldMid.copy(alpha = 0.10f),
                        contentColor = goldLoginText
                    )
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Message,
                        contentDescription = null,
                        tint = goldLoginText,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(tr("تواصل مع الدعم الفني"), fontWeight = FontWeight.Bold)
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = tr("بمتابعتك فإنك توافق على"),
                        color = NumberOneColors.DarkMutedText,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { legalDoc = LegalDocuments.terms(language) }) {
                            Text(tr("الشروط"), color = goldLoginText, style = MaterialTheme.typography.labelMedium)
                        }
                        Text("•", color = NumberOneColors.DarkMutedText)
                        TextButton(onClick = { legalDoc = LegalDocuments.privacy(language) }) {
                            Text(tr("سياسة الخصوصية"), color = goldLoginText, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
    }

    if (showForgotPassword) {
        ForgotPasswordDialog(
            palette = palette,
            email = state.email.trim(),
            onDismiss = { showForgotPassword = false }
        )
    }

    legalDoc?.let { doc ->
        LegalDialog(doc = doc, palette = palette, onDismiss = { legalDoc = null })
    }

    if (showEnableBiometric) {
        AlertDialog(
            onDismissRequest = {
                showEnableBiometric = false
                BiometricAuthManager.setOfferDeclined(context, true)
                proceed()
            },
            containerColor = NumberOneColors.Onyx,
            titleContentColor = palette.onCard,
            textContentColor = palette.muted,
            shape = RoundedCornerShape(28.dp),
            icon = {
                Icon(
                    Icons.Filled.Fingerprint,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = tr("تفعيل الدخول بالبصمة؟"),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    text = tr("سجّل دخولك بلمسة في المرة القادمة. تُحفظ بياناتك مشفّرة على جهازك ولا تُفتح إلا ببصمتك."),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showEnableBiometric = false
                    val target = activity
                    if (target == null) {
                        proceed()
                    } else {
                        BiometricAuthManager.enable(target, state.email, state.password) { proceed() }
                    }
                }) {
                    Text(tr("تفعيل"), color = palette.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showEnableBiometric = false
                    BiometricAuthManager.setOfferDeclined(context, true)
                    proceed()
                }) {
                    Text(tr("ليس الآن"), color = palette.muted)
                }
            }
        )
    }



    var showGuestSupportDialog by remember { mutableStateOf(false) }
    if (showGuestSupportDialog) {
        com.numberone.numberone.presentation.screens.support.GuestSupportDialog(
            initialEmail = state.email,
            onDismiss = { showGuestSupportDialog = false }
        )
    }

    if (state.isAiHelpOpen) {
        var input by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.closeAiHelp() },
            shape = RoundedCornerShape(24.dp),
            containerColor = palette.card,
            tonalElevation = 4.dp,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = NumberOneColors.GoldMid.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "AI",
                            color = NumberOneColors.GoldMid,
                            fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        tr("هل تحتاج مساعدة؟"),
                        fontWeight = FontWeight.Bold,
                        color = NumberOneColors.Ivory
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            tr("⚠️ تنبيه: لا تكتب كلمة المرور أو رموز التحقق هنا."),
                            style = MaterialTheme.typography.labelMedium,
                            color = NumberOneColors.Ivory,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    if (state.aiMessages.isEmpty()) {
                        val quickPrompts = listOf(
                            "نسيت كلمة المرور / لا أستطيع الدخول" to "نسيت كلمة المرور أو لا أستطيع الدخول",
                            "مشكلة في الدخول عبر Google" to "لا أستطيع الدخول بحساب جوجل",
                            "مشكلة إنشاء أو تفعيل الحساب" to "كيف أنشئ حساباً جديداً أو أفعّله؟"
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            quickPrompts.forEach { (label, prompt) ->
                                OutlinedButton(
                                    onClick = { viewModel.askAiAssistant(prompt) },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.35f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = NumberOneColors.GoldMid.copy(alpha = 0.08f),
                                        contentColor = NumberOneColors.Ivory
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(tr(label), fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.aiMessages.forEach { msg ->
                                val isUser = msg.role == "user"
                                Surface(
                                    color = if (isUser) NumberOneColors.GoldMid.copy(alpha = 0.18f) else palette.fieldBg,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isUser) NumberOneColors.GoldMid.copy(alpha = 0.45f) else palette.fieldBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = msg.content,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = NumberOneColors.Ivory,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { if (it.length <= 500) input = it },
                        placeholder = { Text(tr("اكتب سؤالك هنا..."), color = palette.muted) },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = NumberOneColors.GoldMid,
                            unfocusedBorderColor = palette.fieldBorder,
                            focusedTextColor = NumberOneColors.Ivory,
                            unfocusedTextColor = NumberOneColors.Ivory,
                            cursorColor = NumberOneColors.GoldMid
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3
                    )
                    Button(
                        onClick = {
                            val q = input.trim()
                            if (q.isNotEmpty()) {
                                input = ""
                                viewModel.askAiAssistant(q)
                            }
                        },
                        enabled = !state.isAiLoading && input.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NumberOneColors.GoldMid,
                            contentColor = NumberOneColors.Obsidian,
                            disabledContainerColor = palette.fieldBorder.copy(alpha = 0.4f),
                            disabledContentColor = palette.muted
                        ),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(
                            if (state.isAiLoading) tr("جاري الرد...") else tr("إرسال"),
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (state.isAiLoading) {
                        LinearProgressIndicator(
                            color = NumberOneColors.GoldMid,
                            trackColor = palette.fieldBorder,
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                        )
                    }
                }
            },
            confirmButton = {
                OutlinedButton(
                    onClick = { viewModel.closeAiHelp() },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.fieldBorder)
                ) {
                    Text(tr("إغلاق"), fontWeight = FontWeight.SemiBold, color = NumberOneColors.Ivory)
                }
            }
        )
    }



    }
}

private data class DialCountry(val flag: String, val name: String, val dial: String)

private val phoneLoginCountries = listOf(
    DialCountry("🇸🇾", "سوريا", "963"),
    DialCountry("🇹🇷", "تركيا", "90"),
    DialCountry("🇸🇦", "السعودية", "966"),
    DialCountry("🇦🇪", "الإمارات", "971"),
    DialCountry("🇪🇬", "مصر", "20"),
    DialCountry("🇯🇴", "الأردن", "962"),
    DialCountry("🇱🇧", "لبنان", "961"),
    DialCountry("🇮🇶", "العراق", "964"),
    DialCountry("🇶🇦", "قطر", "974"),
    DialCountry("🇰🇼", "الكويت", "965"),
    DialCountry("🇧🇭", "البحرين", "973"),
    DialCountry("🇴🇲", "عُمان", "968"),
    DialCountry("🇵🇸", "فلسطين", "970"),
)

@Composable
private fun OtpChannelButton(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val gold = NumberOneColors.GoldMid
    if (selected) {
        Button(
            onClick = onClick,
            modifier = modifier.height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = NumberOneColors.InkOnGold)
        ) { Text(text, fontWeight = FontWeight.Bold) }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.height(48.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, gold.copy(alpha = 0.5f))
        ) { Text(text, fontWeight = FontWeight.Bold, color = gold) }
    }
}

/** Phone-number sign-in: country, number, WhatsApp or SMS delivery, then send the code. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun PhoneOtpSection(
    palette: AuthPalette,
    state: LoginUiState,
    onSend: (dialCode: String, phone: String, useWhatsApp: Boolean) -> Unit,
    onCodeChange: (String) -> Unit,
    onVerify: () -> Unit,
    onEditNumber: () -> Unit,
    onBackToEmail: () -> Unit
) {
    val loading = state.isLoading
    var country by remember { mutableStateOf(phoneLoginCountries.first()) }
    var countryMenuOpen by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf("") }
    var useWhatsApp by remember { mutableStateOf(true) }
    val phoneBringIntoView = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
    ) {
        if (state.otpSent) {
            OtpCodeStep(
                palette = palette,
                state = state,
                onCodeChange = onCodeChange,
                onVerify = onVerify,
                onResend = { onSend(country.dial, phone, useWhatsApp) },
                onEditNumber = onEditNumber
            )
            return@Column
        }

        Text(
            tr("أدخل رقم هاتفك بالصيغة الدولية (مثال: +9639xxxxxxxx) وسنرسل لك رمز التحقق."),
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { countryMenuOpen = true },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, palette.fieldBorder)
            ) {
                Text(tr("الدولة"), color = palette.muted)
                Spacer(Modifier.weight(1f))
                Text("${country.flag} ${country.name} (+${country.dial})", color = palette.onCard)
            }
            DropdownMenu(expanded = countryMenuOpen, onDismissRequest = { countryMenuOpen = false }) {
                phoneLoginCountries.forEach { c ->
                    DropdownMenuItem(
                        text = { Text("${c.flag} ${c.name} (+${c.dial})") },
                        onClick = {
                            country = c
                            countryMenuOpen = false
                        }
                    )
                }
            }
        }

        OutlinedTextField(
            value = phone,
            onValueChange = { phone = it.filter(Char::isDigit) },
            enabled = !loading,
            textStyle = TextStyle(textDirection = TextDirection.Ltr, color = palette.onCard),
            placeholder = { Text(tr("رقم الهاتف"), color = palette.muted) },
            prefix = {
                Text(
                    text = "+${country.dial}",
                    color = palette.accent,
                    style = TextStyle(textDirection = TextDirection.Ltr)
                )
            },
            leadingIcon = { Icon(Icons.Filled.Phone, contentDescription = null, tint = palette.accent) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(phoneBringIntoView)
                .onFocusChanged { focusState ->
                    if (focusState.isFocused) {
                        coroutineScope.launch { phoneBringIntoView.bringIntoView() }
                    }
                }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OtpChannelButton(tr("رسالة عادية (SMS)"), selected = !useWhatsApp, modifier = Modifier.weight(1f)) {
                useWhatsApp = false
            }
            OtpChannelButton(tr("واتساب (WhatsApp)"), selected = useWhatsApp, modifier = Modifier.weight(1f)) {
                useWhatsApp = true
            }
        }

        GoldLoginButton(
            text = tr("إرسال رمز التحقق"),
            onClick = { onSend(country.dial, phone, useWhatsApp) },
            modifier = Modifier.fillMaxWidth(),
            loading = loading,
            enabled = phone.length >= 6
        )

        TextButton(onClick = onBackToEmail, modifier = Modifier.fillMaxWidth()) {
            Text(tr("العودة لتسجيل الدخول بالإيميل"), color = NumberOneColors.GoldMid, fontWeight = FontWeight.Bold)
        }
    }
}

/** Code-entry step shown after the SMS or WhatsApp code has been sent. */
@Composable
private fun OtpCodeStep(
    palette: AuthPalette,
    state: LoginUiState,
    onCodeChange: (String) -> Unit,
    onVerify: () -> Unit,
    onResend: () -> Unit,
    onEditNumber: () -> Unit
) {
    Text(
        tr("أدخل الرمز المكوّن من 6 أرقام"),
        style = MaterialTheme.typography.bodyMedium,
        color = NumberOneColors.DarkMutedText,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )

    OutlinedTextField(
        value = state.otpCode,
        onValueChange = onCodeChange,
        enabled = !state.isLoading,
        placeholder = { Text("000000", color = palette.muted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        textStyle = MaterialTheme.typography.headlineSmall.copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        shape = RoundedCornerShape(50),
        modifier = Modifier.fillMaxWidth()
    )

    GoldLoginButton(
        text = tr("تأكيد الدخول"),
        onClick = onVerify,
        modifier = Modifier.fillMaxWidth(),
        loading = state.isLoading,
        enabled = state.otpCode.length == 6
    )

    TextButton(
        onClick = onResend,
        enabled = !state.isLoading && state.otpCooldownSec == 0,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            if (state.otpCooldownSec > 0) tr("إعادة الإرسال بعد ${state.otpCooldownSec} ثانية") else tr("إعادة إرسال الرمز"),
            color = NumberOneColors.GoldMid,
            fontWeight = FontWeight.Bold
        )
    }

    TextButton(onClick = onEditNumber, modifier = Modifier.fillMaxWidth()) {
        Text(tr("تعديل رقم الهاتف"), color = palette.muted)
    }
}

/** Primary sign-in button in the shared warm gold. Keeps the same enabled and loading behaviour. */

@Composable
private fun GoldLoginButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    loading: Boolean,
    enabled: Boolean
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = NumberOneColors.GoldMid,
            contentColor = NumberOneColors.InkOnGold,
            disabledContainerColor = NumberOneColors.GoldMid.copy(alpha = 0.35f),
            disabledContentColor = NumberOneColors.InkOnGold.copy(alpha = 0.5f)
        )
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = NumberOneColors.InkOnGold
            )
        } else {
            Text(text, fontWeight = FontWeight.Black)
        }
    }
}

/** Compact Arabic / English switch shown in the header, so the login screen is usable before signing in. */
@Composable
internal fun LanguageToggle(isArabic: Boolean, onSelect: (AppLanguage) -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, NumberOneColors.GoldDeep.copy(alpha = 0.45f), shape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        LanguageOption(label = "العربية", selected = isArabic) { onSelect(AppLanguage.ARABIC) }
        LanguageOption(label = "English", selected = !isArabic) { onSelect(AppLanguage.ENGLISH) }
    }
}

@Composable
private fun LanguageOption(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) NumberOneColors.GoldGradient else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
            .clickable(role = Role.Tab, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) NumberOneColors.InkOnGold else NumberOneColors.DarkMutedText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun LegalDialog(doc: LegalDocument, palette: AuthPalette, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NumberOneColors.Onyx,
        titleContentColor = palette.onCard,
        textContentColor = palette.muted,
        shape = RoundedCornerShape(28.dp),
        title = { Text(text = doc.title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = doc.updated,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted
                )
                doc.sections.forEach { section ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = section.heading,
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.onCard
                        )
                        Text(
                            text = section.body,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("إغلاق"), color = palette.accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

/** Shown under a failed sign-in: next steps for the user, without sending anything to anyone. */
@Composable
private fun LoginFailureHelp(
    palette: AuthPalette,
    onCreateAccount: () -> Unit,
    onContactSupport: () -> Unit,
    onOpenAiHelp: () -> Unit = {}
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            tr("تأكد من البريد وكلمة المرور، ثم حاول مرة أخرى."),
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted
        )
        TextButton(onClick = onCreateAccount, modifier = Modifier.fillMaxWidth()) {
            Text(tr("ليس لديك حساب؟ أنشئ حساباً جديداً"), color = palette.accent, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = onContactSupport, modifier = Modifier.fillMaxWidth()) {
            Text(tr("تواجهك مشكلة؟ تواصل مع الدعم"), color = palette.accent, fontWeight = FontWeight.SemiBold)
        }
    }

}
