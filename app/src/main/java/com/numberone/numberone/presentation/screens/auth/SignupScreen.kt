package com.numberone.numberone.presentation.screens.auth

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.numberone.numberone.core.localization.AppLanguage
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import com.numberone.numberone.di.AppContainer
import com.numberone.numberone.presentation.viewmodel.LoginViewModel
import kotlinx.coroutines.launch

@Composable
fun SignupScreen(
    viewModel: LoginViewModel,
    onBack: () -> Unit,
    onRegistered: () -> Unit
) {
    val state = viewModel.uiState
    val palette = authPalette()
    val scope = rememberCoroutineScope()
    val prefs = AppContainer.appPreferences
    val language by prefs.appLanguage.collectAsState(initial = AppLanguage.ARABIC)
    val focusManager = LocalFocusManager.current

    LaunchedEffect(Unit) { viewModel.startSignUp() }

    // Straight back to Sign-In as soon as the account is created.
    LaunchedEffect(state.isRegistered) {
        if (state.isRegistered) {
            viewModel.consumeRegistered()
            onRegistered()
        }
    }

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val reveal by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = 600),
        label = "signupReveal"
    )

    val passwordTransformation =
        if (state.isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation()
    val mismatch = state.confirmPassword.isNotEmpty() && state.confirmPassword != state.password
    val matches = state.confirmPassword.isNotEmpty() && state.confirmPassword == state.password
    val emailTaken = state.errorMessage?.let {
        it.contains("مسجل مسبقاً") || it.contains("already registered", ignoreCase = true)
    } == true

    val nightBg = Brush.verticalGradient(
        colors = listOf(NumberOneColors.GoldMid.copy(alpha = 0.10f), Color(0xFF0B0F19)),
        startY = 0f,
        endY = 420f
    )

    Box(modifier = Modifier.fillMaxSize().background(nightBg)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top bar: back button on one side, language toggle on the other.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, enabled = !state.isLoading) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = tr("رجوع"),
                        tint = NumberOneColors.Ivory
                    )
                }
                LanguageToggle(
                    isArabic = language.isArabic,
                    onSelect = { chosen -> scope.launch { prefs.setLanguage(chosen) } }
                )
            }

            // Compact brand block matching LoginScreen.
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF111827))
                    .border(
                        1.5.dp,
                        Brush.linearGradient(
                            listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep)
                        ),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "N1",
                    color = NumberOneColors.GoldMid,
                    fontFamily = FontFamily.Serif,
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
                text = tr("إنشاء حساب جديد"),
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
                    text = tr("ابدأ بإدارة أرقامك واشتراكاتك في دقائق"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NumberOneColors.DarkMutedText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                AuthTextField(
                    palette = palette,
                    label = tr("البريد الإلكتروني"),
                    hint = tr("أدخل بريدك الإلكتروني"),
                    value = state.email,
                    onValueChange = viewModel::onEmailChange,
                    icon = Icons.Filled.Email,
                    enabled = !state.isLoading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)
                )

                val emailFix = suggestEmailFix(state.email)
                if (emailFix != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            tr("هل تقصد؟") + " " + emailFix,
                            style = MaterialTheme.typography.bodySmall,
                            color = NumberOneColors.GoldMid,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.onEmailChange(emailFix) }) {
                            Text(tr("تصحيح"), color = NumberOneColors.GoldMid, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                AuthTextField(
                    palette = palette,
                    label = tr("كلمة المرور"),
                    hint = tr("8 أحرف على الأقل"),
                    value = state.password,
                    onValueChange = viewModel::onPasswordChange,
                    icon = Icons.Filled.Lock,
                    enabled = !state.isLoading,
                    visualTransformation = passwordTransformation,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                    trailing = {
                        IconButton(onClick = viewModel::togglePasswordVisibility, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = if (state.isPasswordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (state.isPasswordVisible) tr("إخفاء كلمة المرور") else tr("إظهار كلمة المرور"),
                                tint = NumberOneColors.DarkMutedText
                            )
                        }
                    }
                )

                if (state.password.isNotEmpty()) {
                    PasswordStrengthBar(palette = palette, password = state.password)
                }

                AuthTextField(
                    palette = palette,
                    label = tr("تأكيد كلمة المرور"),
                    hint = tr("أعد كتابة كلمة المرور"),
                    value = state.confirmPassword,
                    onValueChange = viewModel::onConfirmPasswordChange,
                    icon = Icons.Filled.Lock,
                    enabled = !state.isLoading,
                    visualTransformation = passwordTransformation,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        focusManager.clearFocus()
                        viewModel.signUp()
                    })
                )

                if (mismatch) {
                    Text(
                        tr("كلمتا المرور غير متطابقتين"),
                        color = palette.danger,
                        style = MaterialTheme.typography.labelMedium
                    )
                } else if (matches) {
                    Text(
                        tr("كلمتا المرور متطابقتان"),
                        color = palette.success,
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                state.errorMessage?.let { AuthNotice(palette, it, isError = true) }

                if (emailTaken) {
                    TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            tr("لدي حساب بهذا البريد — تسجيل الدخول"),
                            color = NumberOneColors.GoldMid,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                AuthPrimaryButton(
                    palette = palette,
                    text = tr("إنشاء الحساب"),
                    onClick = {
                        focusManager.clearFocus()
                        viewModel.signUp()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    loading = state.isLoading
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        tr("لديك حساب بالفعل؟"),
                        color = NumberOneColors.DarkMutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = onBack, enabled = !state.isLoading) {
                        Text(
                            tr("تسجيل الدخول"),
                            color = NumberOneColors.GoldMid,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
