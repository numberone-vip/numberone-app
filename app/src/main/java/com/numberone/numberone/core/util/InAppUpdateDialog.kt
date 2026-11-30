package com.numberone.numberone.core.util

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.numberone.numberone.core.localization.tr
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private data class RemoteVersionInfo(val code: Long, val name: String, val force: Boolean, val url: String, val notes: String)

@Composable
fun InAppUpdateDialog() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<RemoteVersionInfo?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val info = withContext(Dispatchers.IO) {
            runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                val currentCode = if (Build.VERSION.SDK_INT >= 28) pInfo.longVersionCode else @Suppress("DEPRECATION") pInfo.versionCode.toLong()
                val conn = (URL("https://numberone-vip.github.io/numberone-app/version.json?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000; readTimeout = 6000
                }
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val remoteCode = json.optLong("latestVersionCode", currentCode)
                if (remoteCode > currentCode) {
                    val rawUrl = json.optString("downloadUrl", "").trim()
                    val safeUrl = if (rawUrl.endsWith(".apk")) rawUrl else "https://numberone-vip.github.io/numberone-app/NumberOne.apk"
                    RemoteVersionInfo(remoteCode, json.optString("latestVersionName", ""), json.optBoolean("forceUpdate", false), safeUrl, json.optString("notesAr", ""))
                } else null
            }.getOrNull()
        }
        if (info != null) update = info
    }
}
