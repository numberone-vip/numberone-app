package com.numberone.numberone.core.util

import com.numberone.numberone.core.localization.tr
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL

private const val VERSION_URL = "https://github.com/numberone-vip/numberone-app/releases/latest/download/version.json"
private const val APK_URL = "https://github.com/numberone-vip/numberone-app/releases/latest/download/NumberOne.apk"

private data class RemoteVersionInfo(val code: Long, val name: String, val force: Boolean, val notes: String)

private fun isValidApkFile(file: File): Boolean {
    if (!file.exists() || file.length() <= 1024L * 1024L) return false
    return runCatching {
        val header = ByteArray(2)
        FileInputStream(file).use {
            it.read(header) == 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
        }
    }.getOrDefault(false)
}

@Composable
fun InAppUpdateDialog() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var update by remember { mutableStateOf<RemoteVersionInfo?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var apkFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
        val info = withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                val currentCode = if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
                val connection = (URL("$VERSION_URL?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000; readTimeout = 10000; requestMethod = "GET"
                }
                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) throw Exception("فشل التحقق من التحديثات")
                    val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    val remoteCode = json.optLong("latestVersionCode", 0)
                    if (remoteCode > currentCode) {
                        RemoteVersionInfo(
                            code = remoteCode,
                            name = json.optString("latestVersionName", ""),
                            force = json.optBoolean("forceUpdate", false),
                            notes = json.optString("notesAr", "")
                        )
                    } else null
                } finally { connection.disconnect() }
            }.getOrNull()
        }
        if (info != null) {
            val cachedApk = File(File(context.cacheDir, "updates"), "NumberOne-update-v${info.code}.apk")
            if (isValidApkFile(cachedApk)) { apkFile = cachedApk; progress = 100 }
        }
        update = info
    }

    fun installApk(file: File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(settingsIntent)
                errorMsg = "فعّل السماح بتثبيت التطبيقات من هذا المصدر ثم اضغط تثبيت التحديث"
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) { errorMsg = "تعذر فتح التحديث، حاول مرة أخرى."}
    }

    val info = update
    if (info != null && (!dismissed || info.force)) {
        val canDismiss = !info.force && !downloading
        AlertDialog(
            onDismissRequest = { if (canDismiss) dismissed = true },
            properties = DialogProperties(dismissOnBackPress = canDismiss, dismissOnClickOutside = canDismiss),
            title = { Text(tr("يتوفر تحديث جديد")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الإصدار ${info.name}")
                    if (info.notes.isNotBlank()) Text(info.notes)
                    if (downloading) {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Text("جارٍ تنزيل التحديث: $progress% (يرجى عدم إغلاق النافذة)")
                    } else if (apkFile != null && isValidApkFile(apkFile!!)) {
                        Text("اكتمل تنزيل التحديث وجاهز للتثبيت الآن.")
                    }
                    errorMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    enabled = !downloading,
                    onClick = {
                        val existing = apkFile
                        if (existing != null && isValidApkFile(existing)) {
                            installApk(existing)
                        } else {
                            scope.launch {
                                downloading = true; progress = 0; errorMsg = null
                                try {
                                    val downloaded = withContext(Dispatchers.IO) {
                                        val dir = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }
                                        val tmp = File(dir, "NumberOne-update-v${info.code}.apk.part")
                                        val out = File(dir, "NumberOne-update-v${info.code}.apk")
                                        val conn = (URL(APK_URL).openConnection() as HttpURLConnection).apply {
                                            connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
                                        }
                                        try {
                                            if (conn.responseCode != HttpURLConnection.HTTP_OK) throw Exception("تعذر تنزيل ملف التحديث")
                                            val total = conn.contentLengthLong
                                            var bytes = 0L
                                            conn.inputStream.use { input ->
                                                tmp.outputStream().buffered().use { output ->
                                                    val buf = ByteArray(8192)
                                                    while (true) {
                                                        val n = input.read(buf)
                                                        if (n == -1) break
                                                        output.write(buf, 0, n)
                                                        bytes += n
                                                        if (total > 0) {
                                                            val pct = ((bytes * 100) / total).toInt().coerceIn(0, 100)
                                                            scope.launch { progress = pct }
                                                        }
                                                    }
                                                }
                                            }
                                            if (!isValidApkFile(tmp)) throw Exception("الملف غير مكتمل")
                                            if (out.exists()) out.delete()
                                            if (!tmp.renameTo(out)) throw Exception("تعذر تجهيز التحديث")
                                            out
                                        } finally { conn.disconnect() }
                                    }
                                    apkFile = downloaded; progress = 100; installApk(downloaded)
                                } catch (e: Exception) {
                                    errorMsg = "تعذر تنزيل التحديث. تحقق من الإنترنت وحاول مرة أخرى."
                                } finally { downloading = false }
                            }
                        }
                    }
                ) {
                    Text(when {
                        downloading -> "جارٍ التنزيل..."
                        apkFile != null && isValidApkFile(apkFile!!) -> "تثبيت التحديث"
                        else -> "تنزيل التحديث"
                    })
                }
            },
            dismissButton = {
                if (canDismiss) TextButton(onClick = { dismissed = true }) { Text(tr("لاحقاً")) }
            }
        )
    }
}
