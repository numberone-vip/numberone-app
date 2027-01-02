package com.numberone.numberone.presentation.viewmodel

import com.numberone.numberone.core.diagnostics.ConflictForensicsEngine

import com.numberone.numberone.core.localization.tr
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.numberone.numberone.core.error.AppError
import com.numberone.numberone.core.error.ErrorMapper
import com.numberone.numberone.core.security.BiometricAuthManager
import com.numberone.numberone.di.AppContainer
import com.numberone.numberone.data.remote.support.AiChatMessage
import com.numberone.numberone.data.remote.support.LoginAiHelperService
import com.numberone.numberone.domain.repository.UserRepository
import com.numberone.numberone.notifications.PushTokenRegistrar
import kotlinx.coroutines.launch

private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

enum class AuthMethod { EMAIL, PHONE }

data class LoginUiState(
    val authMethod: AuthMethod = AuthMethod.EMAIL,
    val phoneCountryCode: String = "+49",
    val phoneNumber: String = "",
    val otpCode: String = "",
    val otpSent: Boolean = false,
    val otpCooldownSec: Int = 0,
    val email: String = "", val password: String = "", val confirmPassword: String = "",
    val isPasswordVisible: Boolean = false,
    val isLoading: Boolean = false, val isLoginSuccessful: Boolean = false,
    /** Set once after a successful sign-up so the screen can send the user back to Sign-In. */
    val isRegistered: Boolean = false,
    val errorMessage: String? = null, val notice: String? = null,
    val isAiHelpOpen: Boolean = false,
    val isAiLoading: Boolean = false,
    val aiMessages: List<AiChatMessage> = emptyList()
)

class LoginViewModel(
    private val userRepo: UserRepository = AppContainer.userRepository,
    /** Forgets the saved fingerprint credentials. Defaults to the Android-backed implementation. */
    private val clearSavedCredentials: () -> Unit = { BiometricAuthManager.clear(AppContainer.applicationContext()) },
    /** Runs after a successful sign-in (binds the device push token). */
    private val onSignedIn: suspend () -> Unit = { PushTokenRegistrar.registerCurrent() }
) : ViewModel() {
    var uiState by mutableStateOf(LoginUiState()); private set
    fun onEmailChange(v: String) { uiState = uiState.copy(email = v, errorMessage = null, notice = null) }
    fun onPasswordChange(v: String) { uiState = uiState.copy(password = v, errorMessage = null, notice = null) }
    fun onConfirmPasswordChange(v: String) { uiState = uiState.copy(confirmPassword = v, errorMessage = null, notice = null) }
    fun togglePasswordVisibility() { uiState = uiState.copy(isPasswordVisible = !uiState.isPasswordVisible) }
    /** Clears the one-shot success flag and drops the typed password from memory. */
    fun resetLoginSuccess() { uiState = uiState.copy(isLoginSuccessful = false, password = "") }

    fun onAuthMethodChange(method: AuthMethod) {
        uiState = uiState.copy(authMethod = method, errorMessage = null, notice = null)
    }

    fun onPhoneCountryCodeChange(code: String) {
        uiState = uiState.copy(phoneCountryCode = code, errorMessage = null, notice = null)
    }

    fun onPhoneNumberChange(raw: String) {
        val cleaned = raw.filter(Char::isDigit).take(15)
        uiState = uiState.copy(phoneNumber = cleaned, errorMessage = null, notice = null)
    }

    fun onOtpCodeChange(raw: String) {
        val cleaned = raw.filter(Char::isDigit).take(6)
        uiState = uiState.copy(otpCode = cleaned, errorMessage = null, notice = null)
    }

    fun editPhoneNumber() {
        uiState = uiState.copy(otpSent = false, otpCode = "", errorMessage = null)
    }

    /** Converts to E.164: drops leading zeros (09... -> 9...) and prepends the dial code. */
    private fun toE164(dialCode: String, phone: String): String =
        "+${dialCode.removePrefix("+")}${phone.trimStart('0')}"

    fun sendPhoneOtp(dialCode: String, phone: String, useWhatsApp: Boolean) {
        if (uiState.isLoading || uiState.otpCooldownSec > 0) return
        val e164 = toE164(dialCode, phone)
        viewModelScope.launch {
            uiState = uiState.copy(
                isLoading = true, errorMessage = null, notice = null,
                phoneCountryCode = "+${dialCode.removePrefix("+")}", phoneNumber = phone
            )
            val result = userRepo.sendPhoneOtp(e164, useWhatsApp)
            if (result.isSuccess) {
                markOtpSent()
            } else {
                val msg = ErrorMapper.toUserMessage(result.exceptionOrNull())
                uiState = uiState.copy(isLoading = false, errorMessage = msg, notice = msg)
            }
        }
    }

    fun verifyPhoneOtp() {
        if (uiState.isLoading) return
        if (uiState.otpCode.length != 6) {
            uiState = uiState.copy(errorMessage = tr("أدخل الرمز المكوّن من 6 أرقام"), notice = null)
            return
        }
        val e164 = toE164(uiState.phoneCountryCode, uiState.phoneNumber)
        val code = uiState.otpCode
        viewModelScope.launch {
            uiState = uiState.copy(isLoading = true, errorMessage = null, notice = null)
            val result = userRepo.verifyPhoneOtp(e164, code)
            if (result.isSuccess) {
                completePhoneLoginSuccess()
            } else {
                uiState = uiState.copy(
                    isLoading = false,
                    otpCode = "",
                    errorMessage = ErrorMapper.toUserMessage(result.exceptionOrNull())
                )
            }
        }
    }

    fun tickOtpCooldown() {
        if (uiState.otpCooldownSec > 0) {
            uiState = uiState.copy(otpCooldownSec = uiState.otpCooldownSec - 1)
        }
    }

    fun markOtpSent(cooldownSec: Int = 60) {
        uiState = uiState.copy(
            isLoading = false,
            otpSent = true,
            otpCooldownSec = cooldownSec,
            errorMessage = null,
            notice = tr("تم إرسال رمز التحقق")
        )
    }

    fun completePhoneLoginSuccess() {
        viewModelScope.launch {
            runCatching { onSignedIn() }
        }
        uiState = uiState.copy(
            isLoading = false, isLoginSuccessful = true, errorMessage = null,
            authMethod = AuthMethod.PHONE
        )
    }
    fun consumeRegistered() { uiState = uiState.copy(isRegistered = false) }
    fun showError(message: String) { uiState = uiState.copy(errorMessage = message, notice = null) }
    fun showNotice(message: String) { uiState = uiState.copy(notice = message, errorMessage = null) }

    /** Called when the sign-up screen opens: start from a clean form but keep the typed email. */
    fun startSignUp() {
        uiState = uiState.copy(
            password = "", confirmPassword = "", isPasswordVisible = false,
            errorMessage = null, notice = null, isRegistered = false
        )
    }

    fun login() {
        if (uiState.isLoading) return
        val email = uiState.email.trim().lowercase(java.util.Locale.ROOT)
        val password = uiState.password
        if (email.isBlank() || password.isBlank()) {
            uiState = uiState.copy(errorMessage = tr("يرجى إدخال البريد الإلكتروني وكلمة المرور"), notice = null)
            return
        }
        performLogin(email, password, viaBiometric = false)
    }

    /** Sign-in with the email/password that the fingerprint just unlocked. */
    fun loginWithSavedCredentials(email: String, password: String) {
        if (uiState.isLoading) return
        uiState = uiState.copy(email = email, password = password)
        performLogin(email, password, viaBiometric = true)
    }

    private fun performLogin(email: String, password: String, viaBiometric: Boolean) {
        viewModelScope.launch {
            uiState = uiState.copy(isLoading = true, errorMessage = null, notice = null)
            val result = userRepo.signIn(email, password)
            val error = result.exceptionOrNull()
            // The saved password no longer works (changed elsewhere): forget it instead of retrying forever.
            if (viaBiometric && error != null) {
                if (ErrorMapper.classify(error) == AppError.InvalidCredentials) {
                    clearSavedCredentials()
                }
            }
            uiState = uiState.copy(
                isLoading = false,
                isLoginSuccessful = result.isSuccess,
                password = if (viaBiometric && result.isFailure) "" else uiState.password,
                errorMessage = if (result.isFailure) ErrorMapper.toUserMessage(error) else null
            )
            // Bind this device's FCM token to the new session right away (Home also retries).
            if (result.isSuccess) runCatching { onSignedIn() }
        }
    }

    fun loginWithGoogle() {
        if (uiState.isLoading) return
        viewModelScope.launch {
            uiState = uiState.copy(isLoading = true, errorMessage = null, notice = null)
            val result = userRepo.signInWithGoogle()
            uiState = uiState.copy(
                isLoading = false,
                errorMessage = if (result.isFailure) ErrorMapper.toUserMessage(result.exceptionOrNull()) else null
            )
        }
    }

    fun continueAsGuest(captchaToken: String? = null) {
        if (uiState.isLoading) return
        viewModelScope.launch {
            uiState = uiState.copy(isLoading = true, errorMessage = null, notice = null)
            val result = userRepo.signInAnonymously(captchaToken)
            uiState = uiState.copy(
                isLoading = false,
                isLoginSuccessful = result.isSuccess,
                errorMessage = if (result.isFailure) ErrorMapper.toUserMessage(result.exceptionOrNull()) else null
            )
        }
    }

    fun signUp() {
        if (uiState.isLoading) return
        val email = uiState.email.trim().lowercase(java.util.Locale.ROOT)
        val password = uiState.password
        val problem = when {
            !EMAIL_REGEX.matches(email) -> tr("أدخل بريداً إلكترونياً صحيحاً")
            password.length < 6 -> tr("كلمة المرور يجب ألا تقل عن 6 أحرف")
            password != uiState.confirmPassword -> tr("كلمتا المرور غير متطابقتين")
            else -> null
        }
        if (problem != null) {
            uiState = uiState.copy(errorMessage = problem, notice = null)
            return
        }
        viewModelScope.launch {
            uiState = uiState.copy(isLoading = true, errorMessage = null, notice = null)
            val result = userRepo.signUp(email, password)
            if (result.isSuccess) {
                // Sign-up may open a session automatically; end it so the user lands on Sign-In.
                ConflictForensicsEngine.markSignOutTriggered("LoginViewModel.signUp")
                runCatching { userRepo.signOut() }
                uiState = LoginUiState(
                    email = email,
                    isRegistered = true,
                    notice = tr("تم إنشاء حسابك بنجاح. سجّل الدخول للمتابعة (وإن وصلتك رسالة تأكيد على بريدك فأكّده أولاً).")
                )
            } else {
                uiState = uiState.copy(
                    isLoading = false,
                    errorMessage = ErrorMapper.toUserMessage(result.exceptionOrNull())
                )
            }
        }
    }

    fun openAiHelp(initialQuestion: String? = null) {
        uiState = uiState.copy(isAiHelpOpen = true)
        if (!initialQuestion.isNullOrBlank() && uiState.aiMessages.isEmpty()) {
            askAiAssistant(initialQuestion)
        }
    }

    fun closeAiHelp() {
        uiState = uiState.copy(isAiHelpOpen = false)
    }

    fun askAiAssistant(question: String) {
        val q = question.trim().take(500)
        if (q.isEmpty() || uiState.isAiLoading) return
        val contextNote = uiState.errorMessage?.takeIf { it.isNotBlank() }?.let { " (الخطأ الظاهر: $it)" }.orEmpty()
        val userMsg = AiChatMessage("user", (q + contextNote).take(500))
        val updated = (uiState.aiMessages + userMsg).takeLast(5)
        viewModelScope.launch {
            uiState = uiState.copy(isAiLoading = true, aiMessages = updated)
            val reply = LoginAiHelperService.sendHistory(updated)
            uiState = uiState.copy(
                isAiLoading = false,
                aiMessages = (updated + AiChatMessage("assistant", reply)).takeLast(5)
            )
        }
    }

}
