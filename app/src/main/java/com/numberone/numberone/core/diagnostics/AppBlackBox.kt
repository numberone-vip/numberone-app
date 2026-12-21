package com.numberone.numberone.core.diagnostics

import android.content.Context
import android.os.Build
import android.util.Log
import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object AppBlackBox {
    private const val QUEUE_FILE = "blackbox_pending_logs.json"
    private const val TMP_QUEUE_FILE = "blackbox_pending_logs.tmp"
    private const val MAX_QUEUE_SIZE = 100
    private const val DEDUP_WINDOW_MS = 15_000L
    private const val SUPABASE_URL = "https://rlxcsnposxvsyhwtmgbz.supabase.co"
    private const val SUPABASE_KEY = "sb_publishable_0JRFmUNoVPY-SJjde4UmRg_MiFs94lD"

    private val BLOCKED_CATEGORIES = setOf(
        "PUSH_REG_OK",
        "INBOUND_SIP",
        "INBOUND_BOOT",
        "INBOUND_NET"
    )

    private val COOLDOWN_MS = mapOf(
        "SELF_HEAL:audio_mode_reset" to 30 * 60_000L,
        "SELF_HEAL:sip_auto_reconnected" to 30 * 60_000L,
        "PUSH_REG_ERR:firebase_not_initialized" to 15 * 60_000L
    )

    @Volatile
    private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recentErrors = ConcurrentHashMap<String, Long>()
    private val suppressedCounts = ConcurrentHashMap<String, Int>()
    private val fileLock = Any()

    // Only one flush runs at a time, and at most one flush waits behind it.
    private val flushMutex = Mutex()
    private val flushScheduled = AtomicBoolean(false)

    fun init(context: Context) {
        appContext = context.applicationContext
        flushPendingLogs()
    }

    fun record(category: String, rawTitle: String, rawDetail: String? = null) {
        val cat = category.trim().uppercase()
        if (cat in BLOCKED_CATEGORIES) return

        val title = AppLog.redact(rawTitle).orEmpty().trim()
        val detail = AppLog.redact(rawDetail)
        Log.d("BB_$cat", "$title | ${detail.orEmpty()}")
        val ctx = appContext ?: return

        val dedupKey = "$cat:$title"
        val now = System.currentTimeMillis()

        val cooldown = COOLDOWN_MS[dedupKey] ?: DEDUP_WINDOW_MS
        val lastTime = recentErrors[dedupKey]
        if (lastTime != null && (now - lastTime) < cooldown) {
            suppressedCounts.merge(dedupKey, 1, Int::plus)
            return
        }

        val suppressed = suppressedCounts.remove(dedupKey) ?: 0
        recentErrors[dedupKey] = now

        val deviceSummary = "${Build.MANUFACTURER} ${Build.MODEL}|API=${Build.VERSION.SDK_INT}".take(120)
        val suffix = if (suppressed > 0) "\n[suppressed_repeats=$suppressed]" else ""

        val entry = JSONObject().apply {
            put("id", UUID.randomUUID().toString())
            put("category", cat.take(40))
            put("error_title", title.take(250))
            put("device_info", deviceSummary)
            put("error_detail", buildString {
                if (!detail.isNullOrBlank()) append(detail).append("\n")
                append("Device: $deviceSummary")
                append(suffix)
            }.take(2000))
            put("created_at", Instant.now().toString())
        }

        enqueueLocally(ctx, entry)
        flushPendingLogs()
    }

    fun recordFatal(thread: Thread, throwable: Throwable) {
        val ctx = appContext ?: return
        runCatching {
            val stackTrace = AppLog.redact(Log.getStackTraceString(throwable)).orEmpty()
            val deviceSummary = "${Build.MANUFACTURER} ${Build.MODEL}|API=${Build.VERSION.SDK_INT}".take(120)
            val entry = JSONObject().apply {
                put("id", UUID.randomUUID().toString())
                put("category", "FATAL_CRASH")
                put("error_title", "${throwable.javaClass.simpleName}: ${throwable.message}".take(250))
                put("device_info", deviceSummary)
                put("error_detail", "Thread: ${thread.name}\n$stackTrace".take(3500))
                put("created_at", Instant.now().toString())
            }
            enqueueLocally(ctx, entry)
        }
    }

    private fun writeQueueAtomic(ctx: Context, content: String) {
        val target = File(ctx.filesDir, QUEUE_FILE)
        val tmp = File(ctx.filesDir, TMP_QUEUE_FILE)
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun enqueueLocally(ctx: Context, entry: JSONObject) {
        synchronized(fileLock) {
            runCatching {
                val file = File(ctx.filesDir, QUEUE_FILE)
                val array = if (file.exists()) JSONArray(file.readText(Charsets.UTF_8)) else JSONArray()
                array.put(entry)
                val trimmed = JSONArray()
                val start = (array.length() - MAX_QUEUE_SIZE).coerceAtLeast(0)
                for (i in start until array.length()) trimmed.put(array.get(i))
                writeQueueAtomic(ctx, trimmed.toString())
            }
        }
    }

    /**
     * Sends queued entries. Calls made while one is already scheduled are merged into it, so
     * a burst of records triggers at most one pending flush instead of one network call each.
     */
    fun flushPendingLogs() {
        val ctx = appContext ?: return
        if (!flushScheduled.compareAndSet(false, true)) return
        scope.launch {
            flushMutex.withLock {
                flushScheduled.set(false)
                flushOnce(ctx)
            }
        }
    }

    private fun flushOnce(ctx: Context) {
        val file = File(ctx.filesDir, QUEUE_FILE)
        val snapshot: JSONArray = synchronized(fileLock) {
            if (!file.exists()) return
            runCatching { JSONArray(file.readText(Charsets.UTF_8)) }.getOrNull() ?: return
        }
        if (snapshot.length() == 0) return

        // Give every entry a stable id and persist it, so the entries sent can be removed
        // by id later even if the file was rewritten in between.
        val ids = HashSet<String>()
        var changed = false
        for (i in 0 until snapshot.length()) {
            val e = snapshot.optJSONObject(i) ?: continue
            if (!e.has("id")) {
                e.put("id", UUID.randomUUID().toString())
                changed = true
            }
            ids.add(e.optString("id"))
        }
        if (changed) {
            synchronized(fileLock) { writeQueueAtomic(ctx, snapshot.toString()) }
        }

        if (!sendToSupabase(snapshot.toString())) return
        // Remove only the entries that were sent. Entries queued while the request was in
        // flight stay in the file and go out in the next flush.
        synchronized(fileLock) {
            val current = runCatching { JSONArray(file.readText(Charsets.UTF_8)) }.getOrNull() ?: return
            val remaining = JSONArray()
            for (i in 0 until current.length()) {
                val e = current.optJSONObject(i) ?: continue
                if (!ids.contains(e.optString("id"))) remaining.put(e)
            }
            if (remaining.length() == 0) file.delete() else writeQueueAtomic(ctx, remaining.toString())
        }
    }

    private fun sendToSupabase(jsonPayload: String): Boolean {
        // The insert policy on app_error_logs only admits signed-in users. Without a session the
        // request would be rejected, so the entries stay queued until a session exists.
        val token = runCatching {
            SupabaseClientProvider.client.auth.currentAccessTokenOrNull()
        }.getOrNull()
        if (token.isNullOrBlank()) return false

        return runCatching {
            // on_conflict=id with ignore-duplicates makes a retry after a lost response harmless.
            val url = URL("$SUPABASE_URL/rest/v1/app_error_logs?on_conflict=id")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", SUPABASE_KEY)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Prefer", "resolution=ignore-duplicates,return=minimal")
            }
            try {
                conn.outputStream.use { it.write(jsonPayload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull()
                    Log.e("AppBlackBox", "Supabase HTTP $code: ${AppLog.redact(err)}")
                }
                code in 200..299
            } finally {
                conn.disconnect()
            }
        }.onFailure {
            Log.e("AppBlackBox", "Send failed: ${it.message}")
        }.getOrDefault(false)
    }
}
