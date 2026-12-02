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
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL

private const val VERSION_URL =
    "https://numberone-vip.github.io/numberone-app/version.json"

private const val APK_URL =
    "https://numberone-vip.github.io/numberone-app/NumberOne.apk"

private data class RemoteVersionInfo(
    val code: Long,
    val name: String,
    val force: Boolean,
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
    var apkFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
        val info = withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                val packageInfo = context.packageManager.getPackageInfo(
                    context.packageName, 0
                )

                val currentCode =
                    if (Build.VERSION.SDK_INT >= 28) {
                        packageInfo.longVersionCode
                    } else {
                        packageInfo.versionCode.toLong()
                    }

                val connection =
                    (URL("$VERSION_URL?t=${System.currentTimeMillis()}")
                        .openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10000
                        readTimeout = 10000
                        requestMethod = "GET"
                    }

                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        throw Exception("تعذر الاتصال بخادم التحديث")
                    }

                    val json = JSONObject(
                        connection.inputStream.bufferedReader().use {
                            it.readText()
                        }
                    )

                    val remoteCode = json.optLong("latestVersionCode", 0)

                    if (remoteCode > currentCode) {
                        RemoteVersionInfo(
                            code = remoteCode,
                            name = json.optString("latestVersionName", ""),
                            force = json.optBoolean("forceUpdate", false),
                            notes = json.optString("notesAr", "")
                        )
                    } else null
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }

        update = info
    }

    fun installApk(file: File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

                context.startActivity(settingsIntent)
                errorMsg = "اسمح للتطبيق بتثبيت التطبيقات، ثم ارجع واضغط تثبيت التحديث."
                return
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            context.startActivity(intent)
        } catch (e: Exception) {
            errorMsg = "تعذر فتح التحديث: ${e.message}"
        }
    }

    val info = update

    if (info != null && (!dismissed || info.force)) {
        AlertDialog(
            onDismissRequest = {
                if (!info.force) dismissed = true
            },
            title = {
                Text("يتوفر تحديث جديد")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الإصدار ${info.name}")

                    if (info.notes.isNotBlank()) {
                        Text(info.notes)
                    }

                    if (downloading) {
                        LinearProgressIndicator(
                            progress = progress / 100f,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("جارٍ تنزيل التحديث: $progress%")
                    }

                    errorMsg?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !downloading,
                    onClick = {
                        val existing = apkFile

                        if (existing != null && existing.exists()) {
                            installApk(existing)
                        } else {
                            scope.launch {
                                downloading = true
                                progress = 0
                                errorMsg = null

                                try {
                                    val downloaded = withContext(Dispatchers.IO) {
                                        val directory = File(
                                            context.cacheDir,
                                            "updates"
                                        )

                                        if (!directory.exists()) {
                                            directory.mkdirs()
                                        }

                                        val temporaryFile = File(
                                            directory,
                                            "NumberOne-update.apk.part"
                                        )

                                        val finalFile = File(
                                            directory,
                                            "NumberOne-update.apk"
                                        )

                                        val connection =
                                            (URL(APK_URL).openConnection()
                                                as HttpURLConnection).apply {
                                                connectTimeout = 15000
                                                readTimeout = 30000
                                                instanceFollowRedirects = true
                                            }

                                        try {
                                            if (connection.responseCode !=
                                                HttpURLConnection.HTTP_OK
                                            ) {
                                                throw Exception(
                                                    "فشل تنزيل ملف التحديث"
                                                )
                                            }

                                            val total =
                                                connection.contentLengthLong
                                            var downloadedBytes = 0L

                                            connection.inputStream.use { input ->
                                                temporaryFile.outputStream().buffered().use { output ->
                                                    val buffer = ByteArray(8192)

                                                    while (true) {
                                                        val count = input.read(buffer)
                                                        if (count == -1) break

                                                        output.write(buffer, 0, count)
                                                        downloadedBytes += count

                                                        if (total > 0) {
                                                            val percent =
                                                                ((downloadedBytes * 100) / total)
                                                                    .toInt()
                                                                    .coerceIn(0, 100)

                                                            scope.launch {
                                                                progress = percent
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (!temporaryFile.exists() ||
                                                temporaryFile.length() < 1024 * 1024
                                            ) {
                                                throw Exception("ملف التحديث غير مكتمل")
                                            }

                                            val header = ByteArray(2)
                                            FileInputStream(temporaryFile).use {
                                                if (it.read(header) != 2 ||
                                                    header[0] != 'P'.code.toByte() ||
                                                    header[1] != 'K'.code.toByte()
                                                ) {
                                                    throw Exception(
                                                        "الملف الذي تم تنزيله ليس APK صالحًا"
                                                    )
                                                }
                                            }

                                            if (finalFile.exists()) {
                                                finalFile.delete()
                                            }

                                            if (!temporaryFile.renameTo(finalFile)) {
                                                throw Exception(
                                                    "تعذر تجهيز ملف التثبيت"
                                                )
                                            }

                                            finalFile
                                        } finally {
                                            connection.disconnect()
                                        }
                                    }

                                    apkFile = downloaded
                                    progress = 100
                                } catch (e: Exception) {
                                    errorMsg = e.message ?: "حدث خطأ أثناء التحديث"
                                } finally {
                                    downloading = false
                                }
                            }
                        }
                    }
                ) {
                    Text(
                        when {
                            downloading -> "جارٍ التنزيل..."
                            apkFile?.exists() == true -> "تثبيت التحديث"
                            else -> "تنزيل التحديث"
                        }
                    )
                }
            },
            dismissButton = {
                if (!info.force) {
                    TextButton(onClick = { dismissed = true }) {
                        Text("لاحقًا")
                    }
                }
            }
        )
    }
}
