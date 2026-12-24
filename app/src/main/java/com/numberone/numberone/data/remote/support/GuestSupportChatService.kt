package com.numberone.numberone.data.remote.support

import android.content.Context
import android.util.Base64
import com.numberone.numberone.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

data class GuestChatBubble(val id: String, val sender: String, val text: String, val createdAt: String)

object GuestSupportChatService {
    private const val PREFS = "guest_support_secure_prefs"
    private const val KEY_TOKEN = "guest_chat_token_v1"
    private const val KEY_EMAIL = "guest_chat_email_v1"

    fun getOrCreateToken(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_TOKEN, null)?.trim().orEmpty()
        if (existing.length in 43..128) return existing
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val generated = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        prefs.edit().putString(KEY_TOKEN, generated).apply()
        return generated
    }

    fun savedEmail(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_EMAIL, "").orEmpty()

    suspend fun send(context: Context, email: String, message: String): Result<String> = withContext(Dispatchers.IO) {
        val key = BuildConfig.SUPABASE_LEGACY_ANON_KEY.trim()
        if (key.isEmpty()) return@withContext Result.failure(Exception("الدعم غير متاح حالياً"))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_EMAIL, email.trim()).apply()
        val payload = JSONObject().put("action", "send").put("token", getOrCreateToken(context)).put("email", email.trim()).put("message", message.trim()).toString()
        post(key, payload).mapCatching { it.optString("id") }
    }

    suspend fun fetch(context: Context): Result<List<GuestChatBubble>> = withContext(Dispatchers.IO) {
        val key = BuildConfig.SUPABASE_LEGACY_ANON_KEY.trim()
        if (key.isEmpty()) return@withContext Result.success(emptyList())
        val payload = JSONObject().put("action", "fetch").put("token", getOrCreateToken(context)).toString()
        post(key, payload).mapCatching { json ->
            val arr = json.optJSONArray("messages") ?: return@mapCatching emptyList()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { GuestChatBubble(it.optString("id"), it.optString("sender", "user"), it.optString("text"), it.optString("created_at")) }
            }
        }
    }

    private fun post(key: String, payload: String): Result<JSONObject> = runCatching {
        val conn = (URL("https://enkrifylnkyjniceoqms.supabase.co/functions/v1/guest-support-chat").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("apikey", key)
            setRequestProperty("Authorization", "Bearer $key")
            connectTimeout = 20000
            readTimeout = 20000
            doOutput = true
        }
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw Exception(if (code == 429) "تواصل مع الدعم لاحقاً" else "تعذّر الاتصال بالدعم")
        JSONObject(body)
    }
}
