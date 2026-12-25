package com.numberone.numberone.data.remote.support

import com.numberone.numberone.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AiChatMessage(val role: String, val content: String)

object LoginAiHelperService {
    suspend fun sendHistory(messages: List<AiChatMessage>): String = withContext(Dispatchers.IO) {
        val anonKey = BuildConfig.SUPABASE_LEGACY_ANON_KEY.trim()
        if (anonKey.isEmpty()) return@withContext "المساعد غير متاح حالياً"
        try {
            val trimmed = messages.takeLast(5).dropWhile { it.role != "user" }
            val arr = JSONArray()
            for (m in trimmed) {
                arr.put(JSONObject().apply {
                    put("role", m.role)
                    put("content", m.content.take(500))
                })
            }
            val payload = JSONObject().put("messages", arr).toString()
            val conn = (URL("https://rlxcsnposxvsyhwtmgbz.supabase.co/functions/v1/login-ai-helper").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("apikey", anonKey)
                setRequestProperty("Authorization", "Bearer $anonKey")
                connectTimeout = 25000
                readTimeout = 25000
                doOutput = true
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (code in 200..299) {
                json?.optString("reply")?.takeIf { it.isNotBlank() } ?: "تعذّر الرد، أعد المحاولة"
            } else {
                when (code) {
                    400 -> "اختصر رسالتك"
                    429 -> "حاول لاحقاً"
                    502 -> "تعذّر الرد، أعد المحاولة"
                    503 -> "المساعد غير متاح"
                    else -> "تعذّر الرد، أعد المحاولة"
                }
            }
        } catch (_: Exception) {
            "تعذّر الاتصال، أعد المحاولة"
        }
    }
}
