package com.numberone.numberone.core.diagnostics

import android.content.Context
import android.os.Build
import android.util.Log
import com.numberone.numberone.data.remote.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

object AppBlackBox {
    private const val QUEUE_FILE = "blackbox_pending_logs.json"
    private const val MAX_QUEUE_SIZE = 100
    private const val DEDUP_WINDOW_MS = 15_000L

    private const val SUPABASE_URL = "https://rlxcsnposxvsyhwtmgbz.supabase.co"
    private const val SUPABASE_KEY = "sb_publishable_0JRFmUNoVPY-SJjde4UmRg_MiFs94lD"

    @Volatile
    private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recentErrors = ConcurrentHashMap<String, Long>()
    private val fileLock = Any()

    fun init(context: Context) {
        appContext = context.applicationContext
        flushPendingLogs()
    }

    fun record(category: String, title: String, detail: String? = null) {
        Log.d("BB_$category", "$title | ${detail.orEmpty()}")
        val ctx = appContext ?: return

        val key = "$category:$title"
        val now = System.currentTimeMillis()
        val lastTime = recentErrors[key]
        if (lastTime != null && (now - lastTime) < DEDUP_WINDOW_MS) return
        recentErrors[key] = now

        val entry = JSONObject().apply {
            put("category", category)
            put("error_title", title.take(250))
            put("error_detail", buildString {
                if (!detail.isNullOrBlank()) append(detail).append("\n")
                append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})")
            }.take(2000))
            put("created_at", Instant.now().toString())
        }

        enqueueLocally(ctx, entry)
        flushPendingLogs()
    }

    fun recordFatal(thread: Thread, throwable: Throwable) {
        val ctx = appContext ?: return
        runCatching {
            val stackTrace = Log.getStackTraceString(throwable)
            val entry = JSONObject().apply {
                put("category", "FATAL_CRASH")
                put("error_title", "${throwable.javaClass.simpleName}: ${throwable.message}".take(250))
                put("error_detail", "Thread: ${thread.name}\n$stackTrace".take(3500))
                put("created_at", Instant.now().toString())
            }
            enqueueLocally(ctx, entry)
        }
    }

    private fun enqueueLocally(ctx: Context, entry: JSONObject) {
        synchronized(fileLock) {
            runCatching {
                val file = File(ctx.filesDir, QUEUE_FILE)
                val array = if (file.exists()) JSONArray(file.readText()) else JSONArray()
                array.put(entry)
                val trimmed = JSONArray()
                val start = (array.length() - MAX_QUEUE_SIZE).coerceAtLeast(0)
                for (i in start until array.length()) trimmed.put(array.get(i))
                file.writeText(trimmed.toString())
            }
        }
    }

    fun flushPendingLogs() {
        val ctx = appContext ?: return
        scope.launch {
            val batch: JSONArray = synchronized(fileLock) {
                val file = File(ctx.filesDir, QUEUE_FILE)
                if (!file.exists()) return@launch
                runCatching { JSONArray(file.readText()) }.getOrNull() ?: return@launch
            }
            if (batch.length() == 0) return@launch

            if (sendToSupabase(batch.toString())) {
                synchronized(fileLock) {
                    File(ctx.filesDir, QUEUE_FILE).delete()
                }
            }
        }
    }

    private fun sendToSupabase(jsonPayload: String): Boolean {
        return runCatching {
            val url = URL("$SUPABASE_URL/rest/v1/app_error_logs")
            val token = runCatching {
                SupabaseClientProvider.client.auth.currentAccessTokenOrNull()
            }.getOrNull() ?: SUPABASE_KEY

            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", SUPABASE_KEY)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Prefer", "return=minimal")
            }
            conn.outputStream.use { it.write(jsonPayload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull()
                Log.e("AppBlackBox", "Supabase HTTP $code: $err")
            }
            conn.disconnect()
            code in 200..299
        }.onFailure {
            Log.e("AppBlackBox", "Send failed: ${it.message}")
        }.getOrDefault(false)
    }
}
