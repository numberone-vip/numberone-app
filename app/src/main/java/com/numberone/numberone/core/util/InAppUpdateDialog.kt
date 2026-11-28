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

private data class RemoteVersionInfo(
    val code: Long,
    val name: String,
    val force: Boolean,
    val url: String,
    val notes: String
)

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
                val conn = (URL("https://github.io" + System.currentTimeMillis()).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val remoteCode = json.optLong("latestVersionCode", currentCode)
                if (remoteCode > currentCode) {
                    val rawUrl = json.optString("downloadUrl", "").trim()
                    val safeUrl = if (rawUrl.endsWith(".apk")) rawUrl else "https://github.io"
                    RemoteVersionInfo(
                        code = remoteCode,
                        name = json.optString("latestVersionName", ""),
                        force = json.optBoolean("forceUpdate", false),
                        url = safeUrl,
                        notes = json.optString("notesAr", "")
                    )
                } else null
            }.getOrNull()
        }
        if (info != null) update = info
    }

    fun startInAppDownload(apkUrl: String) {
        if (downloading) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            errorMsg = tr("اسمح بتثبيت التحديثات من التطبيق أولاً ثم اضغط تحديث الآن.")
            return
        }
        downloading = true
        progress = 0
        errorMsg = null
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(dir, "NumberOne-update.apk")
                val conn = (URL("$apkUrl?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 12000
                    readTimeout = 30000
                }
                val total = conn.contentLengthLong
                conn.inputStream.use { inp ->
                    apkFile.outputStream().use { out ->
                        val buf = ByteArray(16384)
                        var copied = 0L
                        while (true) {
                            val r = inp.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            copied += r
                            if (total > 0) {
                                val pct = ((copied * 100) / total).toInt().coerceIn(0, 100)
                                withContext(Dispatchers.Main) { progress = pct }
                            }
                        }
                    }
                }
                apkFile
            }
            withContext(Dispatchers.Main) {
                downloading = false
                res.onSuccess { file ->
                    runCatching {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        val install = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(install)
                    }.onFailure {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }.onFailure {
                    errorMsg = tr("تعذّر تنزيل التحديث، تأكد من الإنترنت وحاول مجدداً.")
                }
            }
        }
    }

    val info = update
    if (info != null && (!dismissed || info.force)) {
        AlertDialog(
            onDismissRequest = { if (!info.force && !downloading) dismissed = true },
            title = {
                Text(
                    if (info.name.isNotBlank()) tr("تحديث جديد متوفر") + " (v${info.name})"
                    else tr("تحديث جديد متوفر"),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(info.notes.ifBlank { tr("يتوفر إصدار أحدث من التطبيق. حدّث الآن للحصول على آخر الميزات والتحسينات.") })
                    if (downloading) {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Text(tr("جارٍ تنزيل التحديث داخل التطبيق...") + " $progress%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    errorMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(enabled = !downloading, onClick = { startInAppDownload(info.url) }) {
                    Text(if (downloading) "$progress%" else tr("تحديث الآن"), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = if (info.force || downloading) null else ({
                TextButton(onClick = { dismissed = true }) { Text(tr("لاحقاً")) }
            })
        )
    }
}
