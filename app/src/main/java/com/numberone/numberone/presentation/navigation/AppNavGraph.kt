package com.numberone.numberone.presentation.navigation

import com.numberone.numberone.core.diagnostics.ConflictForensicsEngine
import com.numberone.numberone.presentation.screens.referrals.ReferralsScreen
import com.numberone.numberone.calls.inbound.FullScreenIntentNotice
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import androidx.compose.runtime.collectAsState
import android.os.SystemClock
import com.numberone.numberone.core.session.SessionEvents
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import com.numberone.numberone.core.localization.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.numberone.numberone.presentation.components.GuestAuthRequiredDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.numberone.numberone.di.AppContainer
import com.numberone.numberone.domain.model.UserProfile
import com.numberone.numberone.presentation.screens.admin.AdminScreen
import com.numberone.numberone.presentation.screens.auth.AccessCodeScreen
import com.numberone.numberone.presentation.screens.auth.LoginScreen
import com.numberone.numberone.presentation.screens.auth.SignupScreen
import com.numberone.numberone.presentation.screens.home.HomeScreen
import com.numberone.numberone.presentation.smm.SmmScreen
import com.numberone.numberone.presentation.screens.orders.OrdersScreen
import com.numberone.numberone.presentation.screens.settings.SettingsScreen
import com.numberone.numberone.presentation.screens.sms.SmsInboxScreen
import com.numberone.numberone.presentation.screens.store.StoreScreen
import com.numberone.numberone.presentation.screens.subscription.SubscriptionsScreen
import com.numberone.numberone.presentation.screens.support.SupportScreen
import com.numberone.numberone.presentation.screens.support.SupportChatScreen
import com.numberone.numberone.presentation.screens.support.AiAssistantScreen
import com.numberone.numberone.presentation.screens.wallet.WalletScreen
import com.numberone.numberone.presentation.screens.business.TravelEsimScreen
import com.numberone.numberone.presentation.screens.business.HlrLookupScreen
import com.numberone.numberone.presentation.screens.business.StaticProxyScreen
import com.numberone.numberone.presentation.screens.business.AddressGeneratorScreen
import com.numberone.numberone.presentation.screens.virtualnumbers.VirtualNumbersScreen
import com.numberone.numberone.core.components.NOScaffold
import com.numberone.numberone.presentation.screens.notifications.NotificationsScreen
import com.numberone.numberone.presentation.screens.earn.DailyTasksScreen
import com.numberone.numberone.presentation.viewmodel.AppViewModel
import com.numberone.numberone.presentation.viewmodel.EngagementViewModel
import com.numberone.numberone.presentation.viewmodel.LoginViewModel
import kotlinx.coroutines.launch
import com.numberone.numberone.calls.inbound.InboundCallController
import com.numberone.numberone.calls.inbound.InboundCallHost
import com.numberone.numberone.notifications.PushTokenRegistrar
import com.numberone.numberone.data.remote.supabase.SupabaseAuthDataSource
import com.numberone.numberone.presentation.screens.auth.MfaChallengeDialog

private fun androidx.navigation.NavController.safeNavigate(
    route: String,
    builder: (androidx.navigation.NavOptionsBuilder.() -> Unit)? = null
) {
    if (route.isBlank()) return
    val currentRoute = currentBackStackEntry?.destination?.route
    if (currentRoute == route) return
    runCatching {
        if (builder != null) {
            navigate(route, builder)
        } else {
            navigate(route) { launchSingleTop = true }
        }
    }.onFailure {
        android.util.Log.w("AppNavGraph", "safeNavigate blocked for route=$route: ${it.message}")
    }
}

@Composable
fun AppNavGraph(navController: NavHostController = rememberNavController()) {
    val navCtx = androidx.compose.ui.platform.LocalContext.current
    val sessionPrefs = remember(navCtx) { navCtx.getSharedPreferences("auth_session_hint", android.content.Context.MODE_PRIVATE) }
    val hasSavedSession = remember(sessionPrefs) { sessionPrefs.getBoolean("has_session", false) }
    var currentUser by remember { mutableStateOf<UserProfile?>(null) }
    var mfaPending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    var isGuestMode by remember { mutableStateOf(false) }
    var showGuestAuthDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        SupabaseClientProvider.client.auth.sessionStatus.collect { status ->
            when (status) {
                is SessionStatus.Authenticated -> {
                    // Fail closed: if the 2FA check cannot be completed, keep the user on the code screen.
                    val needsCode = runCatching { SupabaseAuthDataSource().needsMfaChallenge() }.getOrDefault(true)
                    if (needsCode) {
                        mfaPending = true
                    } else {
                        mfaPending = false
                        val user = AppContainer.userRepository.getCurrentUser().getOrNull()
                        if (user != null) {
                            currentUser = user
                            sessionPrefs.edit().putBoolean("has_session", true).apply()
                    isGuestMode = false
                            if (navController.currentDestination?.route == AppRoutes.LOGIN) {
                                navController.navigate(AppRoutes.HOME) { popUpTo(AppRoutes.LOGIN) { inclusive = true } }
                            }
                        }
                    }
                }
                is SessionStatus.Initializing -> Unit
                is SessionStatus.RefreshFailure -> Unit
                is SessionStatus.NotAuthenticated -> {
                // Give deep-link OAuth session import a brief moment to settle before forcing LOGIN
                kotlinx.coroutines.delay(400L)
                val currentStatus = SupabaseClientProvider.client.auth.sessionStatus.value
                if (currentStatus is SessionStatus.Authenticated) return@collect

                val hadSaved = sessionPrefs.getBoolean("has_session", false)
                if (hadSaved) {
                    runCatching { SupabaseClientProvider.client.auth.refreshCurrentSession() }
                }
                val user = AppContainer.userRepository.getCurrentUser().getOrNull()
                if (user != null) {
                    currentUser = user
                    sessionPrefs.edit().putBoolean("has_session", true).apply()
                    isGuestMode = false
                } else {
                    sessionPrefs.edit().putBoolean("has_session", false).apply()
                    isGuestMode = true
                    if (navController.currentDestination?.route != AppRoutes.LOGIN) {
                        navController.navigate(AppRoutes.LOGIN) { popUpTo(0) { inclusive = true } }
                    }
                }
            }
        }
    }
    }

    var isAdmin by remember { mutableStateOf(false) }

    if (mfaPending) {
        MfaChallengeDialog(
            onVerified = {
                mfaPending = false
                scope.launch {
                    val user = AppContainer.userRepository.getCurrentUser().getOrNull()
                    if (user != null) {
                        currentUser = user
                        sessionPrefs.edit().putBoolean("has_session", true).apply()
                        if (navController.currentDestination?.route == AppRoutes.LOGIN) {
                            navController.navigate(AppRoutes.HOME) { popUpTo(AppRoutes.LOGIN) { inclusive = true } }
                        }
                    }
                }
            },
            onCancel = {
                mfaPending = false
                ConflictForensicsEngine.markSignOutTriggered("MfaChallengeDialog.onCancel")
                sessionPrefs.edit().putBoolean("has_session", false).apply()
                currentUser = null
                isAdmin = false
                scope.launch { runCatching { AppContainer.userRepository.signOut() } }
            }
        )
    }

    val appViewModel = remember { AppViewModel() }
    val engagementViewModel = remember { EngagementViewModel() }
    val loginViewModel = remember { LoginViewModel() }

    LaunchedEffect(currentUser) {
        isAdmin = currentUser != null && AppContainer.userRepository.isAdmin().getOrDefault(false)
    }

    // Inbound calls: register only while signed in. No-op unless InboundCallFeature is enabled.
    LaunchedEffect(currentUser) {
        if (currentUser != null) InboundCallController.start(navCtx) else InboundCallController.stop()
    }

    // Push token: upload the FCM token as soon as a signed-in session exists (sign-in or restored session).
    // Without this, a device that signs in and never reaches Home keeps its old token on the server.
    LaunchedEffect(currentUser) {
        if (currentUser != null) PushTokenRegistrar.registerCurrent(navCtx)
    }

    val lastSignOutElapsedMs = remember { AtomicLong(0L) }
    val isSigningOut = remember { AtomicBoolean(false) }

    fun signOutToLogin() {
        val now = SystemClock.elapsedRealtime()
        val currentRoute = navController.currentBackStackEntry?.destination?.route
        if (currentRoute == AppRoutes.LOGIN) {
            SessionEvents.acknowledge()
            return
        }
        if (now - lastSignOutElapsedMs.get() < 2_000L || !isSigningOut.compareAndSet(false, true)) {
            return
        }
        lastSignOutElapsedMs.set(now)

        SessionEvents.acknowledge()
        ConflictForensicsEngine.markSignOutTriggered("AppNavGraph.signOutToLogin")
        sessionPrefs.edit().putBoolean("has_session", false).apply()
        val resetGuard = { isSigningOut.set(false) }
        try {
            appViewModel.signOut {
                try {
                    currentUser = null
                    isAdmin = false
                    navController.navigate(AppRoutes.LOGIN) { popUpTo(0) { inclusive = true } }
                } finally {
                    resetGuard()
                }
            }
        } catch (_: Throwable) {
            resetGuard()
        }
    }

    val sessionExpired by SessionEvents.expired.collectAsState()
    LaunchedEffect(sessionExpired) {
        if (sessionExpired) {
            SessionEvents.acknowledge()
            signOutToLogin()
        }
    }

    if (showGuestAuthDialog) {
        GuestAuthRequiredDialog(
            onDismiss = { showGuestAuthDialog = false },
            onLoginClick = {
                showGuestAuthDialog = false
                isGuestMode = false
                navController.navigate(AppRoutes.LOGIN) {
                    popUpTo(AppRoutes.HOME) { inclusive = false }
                }
            }
        )
    }

    NavHost(navController = navController, startDestination = if (hasSavedSession) AppRoutes.HOME else AppRoutes.LOGIN) {
        composable(AppRoutes.LOGIN) {
            LoginScreen(
                viewModel = loginViewModel,
                onLoginSuccess = {
                    sessionPrefs.edit().putBoolean("has_session", true).apply()
                    scope.launch {
                        currentUser = AppContainer.userRepository.getCurrentUser().getOrNull()
                        isAdmin = AppContainer.userRepository.isAdmin().getOrDefault(false)
                        navController.navigate(AppRoutes.HOME) { popUpTo(AppRoutes.LOGIN) { inclusive = true } }
                    }
                },
                onCreateAccountClick = { navController.navigate(AppRoutes.CREATE_ACCOUNT) },
                onContinueAsGuest = { loginViewModel.continueAsGuest("") }
            )
        }
        composable(AppRoutes.CREATE_ACCOUNT) {
            SignupScreen(
                viewModel = loginViewModel,
                onBack = { navController.popBackStack() },
                // Account created: go straight back to Sign-In.
                onRegistered = { navController.popBackStack() }
            )
        }
        composable(AppRoutes.ACCESS_CODE) {
            AccessCodeScreen(
                vm = appViewModel,
                onBack = { navController.popBackStack() },
                onDone = { navController.navigate(AppRoutes.SUBSCRIPTION) { popUpTo(AppRoutes.ACCESS_CODE) { inclusive = true } } }
            )
        }
        composable(AppRoutes.HOME) {
            Box(modifier = Modifier.fillMaxSize()) {
                HomeScreen(
                    vm = appViewModel,
                    engagementVm = engagementViewModel,
                    userEmail = currentUser?.email,
                    isAdmin = isAdmin,
                    onNavigate = { route -> navController.safeNavigate(route) { launchSingleTop = true } },
                    onLogout = { signOutToLogin() }
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(16.dp)
                ) {
                    // FullScreenIntentNotice() handled in unified setup
                }
            }
        }
        composable(AppRoutes.DAILY_TASKS) {
            DailyTasksScreen(
                onBack = { navController.popBackStack() },
                // Balance is shown from appViewModel.wallet, so reload it after each reward.
                onRewardClaimed = { appViewModel.refresh() }
            )
        }
        composable(AppRoutes.WALLET) {
            WalletScreen(
                vm = appViewModel,
                onBack = { navController.popBackStack() },
                isGuestMode = isGuestMode,
                onRequireAuth = { showGuestAuthDialog = true },
                userEmail = currentUser?.email.orEmpty(),
                userId = currentUser?.id.orEmpty()
            )
        }
        composable(AppRoutes.PURCHASE) {
            StoreScreen(
                vm = appViewModel,
                onBack = { navController.popBackStack() },
                onTopUp = { navController.navigate(AppRoutes.WALLET) }
            )
        }
        composable(AppRoutes.PURCHASE_HISTORY) {
            OrdersScreen(vm = appViewModel, engagementVm = engagementViewModel, onBack = { navController.popBackStack() })
        }
        composable(AppRoutes.VIRTUAL_NUMBERS) {
            VirtualNumbersScreen(
                vm = appViewModel,
                onBack = { navController.popBackStack() },
                onTopUp = { navController.navigate(AppRoutes.WALLET) }
            ,
                isGuestMode = isGuestMode,
                onRequireAuth = { showGuestAuthDialog = true }
            )
        }
        composable(AppRoutes.SUBSCRIPTION) {
            SubscriptionsScreen(
                vm = appViewModel,
                onBack = { navController.popBackStack() },
                onSms = { navController.navigate(AppRoutes.SMS_INBOX) },
                onAccessCode = { navController.navigate(AppRoutes.ACCESS_CODE) }
            )
        }
        composable(AppRoutes.SMS_INBOX) {
            SmsInboxScreen(vm = appViewModel, onBack = { navController.popBackStack() })
        }
        composable(AppRoutes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onLogout = { signOutToLogin() },
                userEmail = currentUser?.email
            )
        }
        composable(AppRoutes.NOTIFICATIONS) { NotificationsScreen(vm = engagementViewModel, onBack = { navController.popBackStack() }) }
        composable(AppRoutes.REFERRALS) { ReferralsScreen(vm = engagementViewModel, onBack = { navController.popBackStack() }) }
        composable(AppRoutes.SUPPORT) {
            SupportScreen(
                onBack = { navController.popBackStack() },
                onOpenChat = { navController.navigate(AppRoutes.SUPPORT_CHAT) },
                onOpenAiAssistant = { navController.safeNavigate(AppRoutes.AI_ASSISTANT) },
            )
        }
        composable(AppRoutes.AI_ASSISTANT) {
            AiAssistantScreen(onBack = { navController.popBackStack() })
        }
        composable(AppRoutes.SUPPORT_CHAT) {
            SupportChatScreen(onBack = { navController.popBackStack() })
        }
        composable(BusinessRoutes.TRAVEL_ESIM) {
            TravelEsimScreen(
                onBack = { navController.popBackStack() },
                onTopUp = { navController.navigate(AppRoutes.WALLET) },
                balanceUsdt = appViewModel.wallet.balance
            )
        }
        composable(BusinessRoutes.HLR_LOOKUP) {
            HlrLookupScreen(
                onBack = { navController.popBackStack() },
                onTopUp = { navController.navigate(AppRoutes.WALLET) }
            )
        }
        composable(BusinessRoutes.STATIC_PROXY) {
            StaticProxyScreen(
                onBack = { navController.popBackStack() },
                onTopUp = { navController.navigate(AppRoutes.WALLET) },
                balanceUsdt = appViewModel.wallet.balance
            ,
                isGuestMode = isGuestMode,
                onRequireAuth = { showGuestAuthDialog = true }
            )
        }
        composable(BusinessRoutes.ADDRESS_GENERATOR) {
            AddressGeneratorScreen(onBack = { navController.popBackStack() })
        }
        composable(AppRoutes.SMM) {
            SmmScreen(
                onBack = { navController.popBackStack() },
                onSessionExpired = {
                    signOutToLogin()
                }
            )
        }
        composable(AppRoutes.ADMIN) {
            if (isAdmin) {
                AdminScreen(onBack = { navController.popBackStack() })
            } else {
                NOScaffold(title = tr("لوحة الإدارة"), onBack = { navController.popBackStack() }) {
                    Text(tr("ليس لديك صلاحية الوصول إلى هذه الصفحة."), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    InboundCallHost()
}
