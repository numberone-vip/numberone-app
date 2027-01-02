package com.numberone.numberone.data.remote.supabase

import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.error.UserFacingException
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.domain.model.UserProfile
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

private const val AUTH_BASE_URL = "https://rlxcsnposxvsyhwtmgbz.supabase.co/auth/v1"
// Publishable key (safe for clients; RLS is the security boundary), same as SupabaseClientProvider.
private const val AUTH_PUBLISHABLE_KEY = "sb_publishable_0JRFmUNoVPY-SJjde4UmRg_MiFs94lD"

/** A TOTP factor registered on the current user. [verified] is true once the app code was confirmed. */
data class TotpFactor(val id: String, val verified: Boolean)

/** Result of starting TOTP enrollment: [uri] feeds the QR code, [secret] is the manual key. */
data class TotpEnrollment(val factorId: String, val uri: String, val secret: String)

class SupabaseAuthDataSource {
    private val supabase = SupabaseClientProvider.client

    suspend fun signIn(email: String, password: String, captchaToken: String? = null): UserProfile {
        supabase.auth.signInWith(Email) {
            this.email = email.trim().lowercase(java.util.Locale.ROOT)
            this.password = password
            if (captchaToken != null) this.captchaToken = captchaToken
        }
        return currentProfile() ?: throw IllegalStateException(tr("تعذر إنشاء جلسة المستخدم"))
    }

    suspend fun signUp(email: String, password: String, captchaToken: String? = null) {
        require(password.length >= 6) { tr("كلمة المرور يجب ألا تقل عن 6 أحرف") }
        if (isEmailAvailable(email) == false) {
            throw UserFacingException(tr("هذا البريد الإلكتروني مسجل مسبقاً. سجّل الدخول أو استخدم بريداً آخر."))
        }
        // When the server hides duplicates, Supabase's own "already registered"error is mapped by ErrorMapper.
        supabase.auth.signUpWith(Email) {
            this.email = email.trim().lowercase(java.util.Locale.ROOT)
            this.password = password
            if (captchaToken != null) this.captchaToken = captchaToken
        }
    }

    /**
     * Optional duplicate check backed by the `check_email_available` RPC
     * (see supabase/optional/check_email_available.sql).
     * Returns null when the RPC is not deployed or unreachable, so sign-up still works without it.
     */
    private suspend fun isEmailAvailable(email: String): Boolean? = try {
        supabase.postgrest.rpcDecode<Boolean>(
            "check_email_available",
            buildJsonObject { put("p_email", email.trim().lowercase()) }
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Optional check: sign-up continues without it. Logged so a broken RPC is visible.
        AppLog.warn("Auth", "email availability check unavailable", e)
        null
    }

    /** UI hint only; the server re-checks is_admin() inside every admin RPC. */
    suspend fun isAdmin(): Boolean = supabase.postgrest.rpcDecode<Boolean>("is_admin")
    suspend fun signInAnonymously(captchaToken: String? = null) {
        supabase.auth.signInAnonymously(captchaToken = captchaToken)
    }

    suspend fun signInWithGoogle() {
        supabase.auth.signInWith(Google, redirectUrl = "numberone://login-callback")
    }

    suspend fun signOut() = supabase.auth.signOut()
    fun getCurrentUser(): UserProfile? = currentProfile()

    private fun currentProfile(): UserProfile? {
        val user = supabase.auth.currentUserOrNull() ?: return null
        return UserProfile(id = user.id, email = user.email, phone = user.phone)
    }

    // ---------------------------------------------------------------- Phone OTP

    /** Sends a one-time code by SMS or WhatsApp (POST /otp). Needs no session. [phone] must be E.164. */
    suspend fun sendPhoneOtp(phone: String, useWhatsApp: Boolean) {
        val channel = if (useWhatsApp) "whatsapp" else "sms"
        setOtpChannelPref(phone, channel)
        val payload = buildJsonObject {
            put("phone", phone)
            put("channel", channel)
            put("create_user", true)
        }.toString()
        anonRequest("POST", "/otp", payload)
    }

    private suspend fun setOtpChannelPref(phone: String, channel: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val url = java.net.URL("https://numberone-app.duckdns.org/api/set-otp-channel")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val body = buildJsonObject {
                    put("phone", phone)
                    put("channel", channel)
                }.toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            }
        }

    /** Verifies the code (POST /verify) and imports the returned session into the client. */
    suspend fun verifyPhoneOtp(phone: String, code: String) {
        val payload = buildJsonObject {
            put("type", "sms")
            put("phone", phone)
            put("token", code)
        }.toString()
        val root = Json.parseToJsonElement(anonRequest("POST", "/verify", payload)).jsonObject
        val accessToken = root["access_token"]?.jsonPrimitive?.contentOrNull
            ?: throw UserFacingException(tr("رمز التحقق غير صحيح أو منتهي"))
        val refreshToken = root["refresh_token"]?.jsonPrimitive?.contentOrNull
            ?: throw UserFacingException(tr("رمز التحقق غير صحيح أو منتهي"))
        supabase.auth.importAuthToken(accessToken = accessToken, refreshToken = refreshToken)
    }

    /** Sends a JSON request without a session (only the publishable key). Throws [UserFacingException] on failure. */
    private suspend fun anonRequest(method: String, path: String, body: String): String = withContext(Dispatchers.IO) {
        val connection = (URL(AUTH_BASE_URL + path).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("apikey", AUTH_PUBLISHABLE_KEY)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                // The phone number is deliberately not logged.
                AppLog.warn("Auth", "Phone OTP request failed: $method $path -> HTTP $code", null)
                throw UserFacingException(
                    when {
                        code == 429 -> tr("طلبات كثيرة، انتظر قليلاً ثم حاول مرة أخرى")
                        path == "/verify" -> tr("رمز التحقق غير صحيح أو منتهي")
                        else -> tr("تعذّر إرسال رمز التحقق، حاول مرة أخرى")
                    }
                )
            }
            text
        } finally {
            connection.disconnect()
        }
    }

    // ---------------------------------------------------------------- TOTP (2FA)

    /** Lists the current user's TOTP factors (from GET /user). */
    suspend fun listTotpFactors(): List<TotpFactor> {
        val body = authRequest("GET", "/user", null)
        val factors = Json.parseToJsonElement(body).jsonObject["factors"]?.jsonArray ?: return emptyList()
        return factors.mapNotNull { element ->
            val o = element.jsonObject
            val type = o["factor_type"]?.jsonPrimitive?.contentOrNull
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (type != "totp") return@mapNotNull null
            TotpFactor(id = id, verified = o["status"]?.jsonPrimitive?.contentOrNull == "verified")
        }
    }

    /** Starts TOTP enrollment (POST /factors). The factor stays unverified until [verifyTotp] succeeds. */
    suspend fun enrollTotp(): TotpEnrollment {
        val payload = buildJsonObject {
            put("factor_type", "totp")
            put("friendly_name", "NumberOne-" + System.currentTimeMillis())
            put("issuer", "Number One")
        }.toString()
        val body = authRequest("POST", "/factors", payload)
        val root = Json.parseToJsonElement(body).jsonObject
        val id = root["id"]?.jsonPrimitive?.contentOrNull ?: throw UserFacingException(tr("تعذّر بدء التفعيل، حاول مرة أخرى"))
        val totp = root["totp"]?.jsonObject ?: throw UserFacingException(tr("تعذّر بدء التفعيل، حاول مرة أخرى"))
        val uri = totp["uri"]?.jsonPrimitive?.contentOrNull ?: ""
        val secret = totp["secret"]?.jsonPrimitive?.contentOrNull ?: ""
        if (uri.isEmpty() || secret.isEmpty()) throw UserFacingException(tr("تعذّر بدء التفعيل، حاول مرة أخرى"))
        return TotpEnrollment(factorId = id, uri = uri, secret = secret)
    }

    /**
     * Creates a challenge (POST /factors/{id}/challenge), verifies the 6-digit code
     * (POST /factors/{id}/verify), then upgrades the client session to AAL2 with the returned tokens.
     */
    suspend fun verifyTotp(factorId: String, code: String) {
        val (accessToken, refreshToken) = requestUpgradedTokens(factorId, code)
        supabase.auth.importAuthToken(accessToken = accessToken, refreshToken = refreshToken)
    }

    /** Performs challenge + verify and returns the AAL2 access and refresh tokens from the verify response. */
    private suspend fun requestUpgradedTokens(factorId: String, code: String): Pair<String, String> {
        val challengeBody = authRequest("POST", "/factors/$factorId/challenge", "{}")
        val challengeId = Json.parseToJsonElement(challengeBody).jsonObject["id"]?.jsonPrimitive?.contentOrNull
            ?: throw UserFacingException(tr("تعذّر التحقق، حاول مرة أخرى"))
        val verifyPayload = buildJsonObject {
            put("challenge_id", challengeId)
            put("code", code.trim())
        }.toString()
        val verifyBody = try {
            authRequest("POST", "/factors/$factorId/verify", verifyPayload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw UserFacingException(tr("رمز التحقق غير صحيح أو منتهي، جرّب الرمز الحالي من التطبيق"))
        }
        val root = Json.parseToJsonElement(verifyBody).jsonObject
        val accessToken = root["access_token"]?.jsonPrimitive?.contentOrNull
            ?: throw UserFacingException(tr("تعذّر التحقق، حاول مرة أخرى"))
        val refreshToken = root["refresh_token"]?.jsonPrimitive?.contentOrNull
            ?: throw UserFacingException(tr("تعذّر التحقق، حاول مرة أخرى"))
        return accessToken to refreshToken
    }

    /** True when the account has at least one verified TOTP factor. */
    suspend fun hasVerifiedTotpFactor(): Boolean = listTotpFactors().any { it.verified }

    /**
     * True when the current session is AAL1 and the account requires a TOTP code.
     * AAL2 sessions (already verified) never need the challenge again.
     */
    suspend fun needsMfaChallenge(): Boolean {
        if (currentAal() == "aal2") return false
        return hasVerifiedTotpFactor()
    }

    /** Reads the `aal` claim from the current access token's JWT payload. */
    private fun currentAal(): String? {
        val token = supabase.auth.currentAccessTokenOrNull() ?: return null
        val parts = token.split(".")
        if (parts.size < 2) return null
        val payloadBytes = android.util.Base64.decode(
            parts[1],
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
        )
        val payload = String(payloadBytes, Charsets.UTF_8)
        return Json.parseToJsonElement(payload).jsonObject["aal"]?.jsonPrimitive?.contentOrNull
    }

    /** Removes a TOTP factor. Requires a current TOTP code because deletion needs AAL2. */
    suspend fun unenrollTotp(factorId: String, code: String) {
        verifyTotp(factorId, code)
        authRequest("DELETE", "/factors/$factorId", null)
    }

    /**
     * Calls the GoTrue REST endpoint with the current access token.
     * Returns the response body on 2xx; throws [UserFacingException] with a safe Arabic message otherwise.
     */
    private suspend fun authRequest(method: String, path: String, body: String?): String = withContext(Dispatchers.IO) {
        val token = supabase.auth.currentAccessTokenOrNull()
            ?: throw UserFacingException(tr("يجب تسجيل الدخول أولاً"))
        val connection = (URL(AUTH_BASE_URL + path).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("apikey", AUTH_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                AppLog.warn("Auth", "TOTP request failed: $method $path -> HTTP $code", null)
                throw UserFacingException(
                    if (code == 401 || code == 403) tr("انتهت الجلسة أو لا تملك صلاحية لهذه العملية")
                    else tr("تعذّر تنفيذ العملية، حاول مرة أخرى")
                )
            }
            text
        } finally {
            connection.disconnect()
        }
    }
}
