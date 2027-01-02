package com.numberone.numberone.domain.repository

import com.numberone.numberone.domain.model.UserProfile

interface UserRepository {
    suspend fun signIn(email: String, password: String, captchaToken: String? = null): Result<UserProfile>
    suspend fun signUp(email: String, password: String, captchaToken: String? = null): Result<Unit>
    suspend fun signInAnonymously(captchaToken: String? = null): Result<Unit>
    suspend fun signInWithGoogle(): Result<Unit>
    suspend fun signOut(): Result<Unit>
    suspend fun getCurrentUser(): Result<UserProfile?>
    suspend fun isAdmin(): Result<Boolean>
    suspend fun sendPhoneOtp(phone: String, useWhatsApp: Boolean): Result<Unit>
    suspend fun verifyPhoneOtp(phone: String, code: String): Result<Unit>
}
