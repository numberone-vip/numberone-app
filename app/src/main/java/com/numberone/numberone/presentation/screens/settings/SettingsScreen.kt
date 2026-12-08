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
