package com.numberone.numberone.presentation.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.numberone.numberone.ThemeMode
import com.numberone.numberone.ThemeModeState
import com.numberone.numberone.core.components.InitialAvatar
import com.numberone.numberone.core.components.NOCard
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.core.components.SectionTitle
import com.numberone.numberone.core.localization.AppLanguage
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.di.AppContainer
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.ui.platform.LocalContext
import com.numberone.numberone.core.system.SetupPermissions
import com.numberone.numberone.core.system.SystemOptimizationHelper
import com.numberone.numberone.core.system.rememberSetupStatus
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import com.numberone.numberone.core.util.QrCode
import com.numberone.numberone.data.remote.supabase.SupabaseAuthDataSource
import com.numberone.numberone.data.remote.supabase.TotpEnrollment
import com.numberone.numberone.data.remote.supabase.TotpFactor
import com.numberone.numberone.core.error.UserFacingException
import kotlin.coroutines.cancellation.CancellationException


@Composable
fun SettingsScreen(onBack: () -> Unit, onLogout: () -> Unit, userEmail: String? = null) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { }

    val prefs = AppContainer.appPreferences
    val language by prefs.appLanguage.collectAsState(initial = AppLanguage.ARABIC)
    val storedTheme by prefs.appTheme.collectAsState(initial = null)
    // Same source MainActivity uses, so the highlighted chip always matches the real theme.
    val themeMode = ThemeModeState.current ?: ThemeMode.fromKey(storedTheme)

    // Live status of the three system permissions: each button shows a check mark once it is active.
    val setup by rememberSetupStatus()

    val myUserId = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        myUserId.value = AppContainer.userRepository.getCurrentUser().getOrNull()?.id.orEmpty()
    }
    NOScaffold(title = tr("حسابي"), onBack = onBack) {
        // Profile
        NOCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                InitialAvatar(text = userEmail, size = 56.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tr("حسابك على Number One"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        userEmail ?: "—",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (myUserId.value.isNotBlank()) {
                com.numberone.numberone.core.components.CopyField(
                    label = tr("معرّف حسابك (ID)"),
                    value = myUserId.value
                )
            }
        }

        NOCard {
            SectionTitle(tr("اللغة"), tr("تنطبق على القوائم والرسائل"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = language.isArabic,
                    onClick = { scope.launch { prefs.setLanguage(AppLanguage.ARABIC) } },
                    label = { Text(tr("العربية")) }
                )
                FilterChip(
                    selected = !language.isArabic,
                    onClick = { scope.launch { prefs.setLanguage(AppLanguage.ENGLISH) } },
                    label = { Text("English") }
                )
            }
        }

        NOCard {
            SectionTitle(tr("المظهر"), tr("اختر الوضع الأنسب لعينيك"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ThemeMode.SYSTEM to tr("حسب الجهاز"),
                    ThemeMode.LIGHT to tr("فاتح"),
                    ThemeMode.DARK to tr("داكن")
                ).forEach { (mode, label) ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = {
                            // Apply instantly app-wide, then persist for the next launch.
                            ThemeModeState.current = mode
                            scope.launch { prefs.setTheme(mode.key) }
                        },
                        label = { Text(label) }
                    )
                }
            }
        }

        // Smart Call Redirection & Battery Optimization Card
        NOCard {
            SectionTitle(tr("إعدادات الاتصال الذكي والخصوصية"))
            Text(
                tr("فعّل اقتراح الاتصال الخاص ليظهر لك خيار الاتصال برقم دولي خاص عند طلب أي رقم، واستثنِ التطبيق من توفير البطارية لضمان استقبال المكالمات الواردة في الخلفية."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = {
                    val intent = SystemOptimizationHelper.buildCallRedirectionRoleIntent(context)
                    if (intent != null) {
                        roleLauncher.launch(intent)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                enabled = !setup.callRedirectionHeld
            ) {
                Text(
                    if (setup.callRedirectionHeld) tr("✓ اقتراح الاتصال الخاص مفعّل")
                    else tr("🔒 تفعيل اقتراح الاتصال الخاص التلقائي")
                )
            }
            OutlinedButton(
                onClick = {
                    SystemOptimizationHelper.requestIgnoreBatteryOptimizations(context)
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                enabled = !setup.batteryUnrestricted
            ) {
                Text(
                    if (setup.batteryUnrestricted) tr("✓ استقبال المكالمات في الخلفية مفعّل")
                    else tr("🔋 تفعيل استقبال المكالمات في الخلفية (البطارية)")
                )
            }
            // Android 14+ only: lets the incoming-call screen open full-screen over the lock screen.
            if (Build.VERSION.SDK_INT >= 34) {
                OutlinedButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 34) {
                            val intent = SetupPermissions.fullScreenSettingsIntent(context)
                            runCatching { context.startActivity(intent) }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    enabled = !setup.fullScreenAllowed
                ) {
                    Text(
                        if (setup.fullScreenAllowed) tr("✓ فتح المكالمات الواردة بملء الشاشة مفعّل")
                        else tr("📞 تفعيل فتح المكالمات الواردة بملء الشاشة")
                    )
                }
            }
            Text(
                tr("تنبيه: يتحمل المستخدم المسؤولية القانونية الكاملة عن استخدام الخدمة، ويُمنع استخدامها للإزعاج أو مخالفة القوانين."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Two-factor authentication (TOTP app authenticator)
        TwoFactorCard()

        NOCard {
            SectionTitle(tr("حول التطبيق"), "Number One")
            Text(
                tr("منصة متكاملة لإدارة الأرقام الافتراضية وخدمات التفعيل والاشتراكات الرقمية."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                tr("• التفعيل الفوري: أرقام مخصصة لاستقبال رمز التحقق لمرة واحدة، مع استرداد تلقائي للمبلغ في حال عدم وصول الرمز وفق شروط الخدمة."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                tr("• الأرقام الشهرية والسنوية: احتفظ برقمك واستخدمه باستمرار من خلال اشتراك شهري يتجدد تلقائياً أو باقة سنوية طويلة الأمد."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "Number One | Your Number. Your Control.",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }

        OutlinedButton(
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
        ) {
            Text(tr("تسجيل الخروج"), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun TwoFactorCard() {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val auth = remember { SupabaseAuthDataSource() }

    var factors by remember { mutableStateOf<List<TotpFactor>?>(null) }
    var enrollment by remember { mutableStateOf<TotpEnrollment?>(null) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var unenrollCode by remember { mutableStateOf("") }

    val currentFactors = factors.orEmpty()
    val verified = currentFactors.any { it.verified }

    /** Runs a server action, tracks busy state and shows a safe message on failure. */
    fun launchAction(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: UserFacingException) {
                message = e.message ?: tr("حدث خطأ غير متوقع")
            } catch (e: Exception) {
                message = tr("تعذّر تنفيذ العملية، تحقق من اتصالك وحاول مرة أخرى")
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        launchAction { factors = auth.listTotpFactors() }
    }

    NOCard {
        SectionTitle(
            tr("التحقق بخطوتين (2FA)"),
            if (verified) tr("الحماية مفعّلة ✓") else tr("الحماية غير مفعّلة")
        )
        Text(
            tr("عند التفعيل سيُطلب منك رمز من تطبيق المصادقة (Google Authenticator) لتأكيد هويتك."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val pending = enrollment
        when {
            factors == null -> Text(
                tr("جارٍ تحميل حالة الحماية..."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            pending != null -> {
                val qr = remember(pending.uri) { QrCode.generate(pending.uri, 600) }
                if (qr != null) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Image(
                            bitmap = qr,
                            contentDescription = tr("رمز QR للتفعيل"),
                            modifier = Modifier.size(200.dp)
                        )
                    }
                }
                Text(
                    tr("امسح الرمز بتطبيق Google Authenticator، أو أدخل المفتاح التالي يدوياً:"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(pending.secret, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(pending.secret))
                        message = tr("تم نسخ المفتاح السري")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(tr("نسخ المفتاح السري"))
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> if (v.length <= 6 && v.all { it.isDigit() }) code = v },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("الرمز المكون من 6 أرقام")) }
                )
                Button(
                    onClick = {
                        launchAction {
                            auth.verifyTotp(pending.factorId, code)
                            enrollment = null
                            code = ""
                            factors = auth.listTotpFactors()
                            message = tr("تم تفعيل التحقق بخطوتين بنجاح")
                        }
                    },
                    enabled = !busy && code.length == 6,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(tr("تأكيد التفعيل"))
                }
                OutlinedButton(
                    onClick = { enrollment = null; code = ""; message = null },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(tr("إلغاء"))
                }
            }
            verified -> {
                OutlinedTextField(
                    value = unenrollCode,
                    onValueChange = { v -> if (v.length <= 6 && v.all { it.isDigit() }) unenrollCode = v },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("أدخل رمز التطبيق لإلغاء الحماية")) }
                )
                OutlinedButton(
                    onClick = {
                        val target = currentFactors.firstOrNull { it.verified }
                        if (target != null) {
                            launchAction {
                                auth.unenrollTotp(target.id, unenrollCode)
                                unenrollCode = ""
                                factors = auth.listTotpFactors()
                                message = tr("تم إلغاء التحقق بخطوتين")
                            }
                        }
                    },
                    enabled = !busy && unenrollCode.length == 6,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(tr("تأكيد إلغاء التحقق بخطوتين"))
                }
            }
            else -> Button(
                onClick = {
                    launchAction { enrollment = auth.enrollTotp() }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(tr("🔐 تفعيل التحقق بخطوتين"))
            }
        }

        message?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
