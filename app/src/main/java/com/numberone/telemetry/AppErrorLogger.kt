package com.numberone.telemetry

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object AppErrorLogger {
    private val ioExecutor = Executors.newSingleThreadExecutor()

    fun currentAppVersion(context: Context): String {
        return try {
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val versionName = pkgInfo.versionName ?: "unknown"
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            "$versionName ($versionCode)"
        } catch (_: Throwable) {
            "unknown"
        }
    }

    fun currentDeviceInfo(): String =
        "${Build.MANUFACTURER} ${Build.MODEL}|API=${Build.VERSION.SDK_INT}"

    fun logAsync(
        supabaseUrl: String,
        anonOrAccessToken: String,
        userId: String?,
        userEmail: String?,
        category: String,
        errorTitle: String,
        errorDetail: String,
        appVersion: String,
        deviceInfo: String = currentDeviceInfo()
    ) {
        val actorKey = userId?.let { "u:$it" } ?: "anon"
        val payload = JSONObject().apply {
            if (!userId.isNullOrBlank()) put("user_id", userId)
            if (!userEmail.isNullOrBlank()) put("user_email", userEmail)
            put("category", category)
            put("error_title", errorTitle)
            put("error_detail", errorDetail)
            put("device_info", deviceInfo)
            put("app_version", appVersion)
            put("actor_key", actorKey)
        }

        ioExecutor.execute {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("${supabaseUrl.trimEnd('/')}/rest/v1/app_error_logs")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", anonOrAccessToken)
                    setRequestProperty("Authorization", "Bearer $anonOrAccessToken")
                    setRequestProperty("Prefer", "return=minimal")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }
                conn.responseCode
            } catch (_: Throwable) {
            } finally {
                conn?.disconnect()
            }
        }
    }
}
