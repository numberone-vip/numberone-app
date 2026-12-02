package com.numberone.numberone.core.util

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApkDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val fileName = inputData.getString(KEY_FILE) ?: "NumberOne-update.apk"

        val dir = File(applicationContext.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, fileName)
        val temp = File(dir, "$fileName.part")

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            conn.connect()
            if (conn.responseCode !in 200..299) return Result.retry()

            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            setProgress(Data.Builder().putInt(KEY_PERCENT, ((done * 100) / total).toInt()).build())
                        }
                    }
                }
            }

            if (!isApkFile(temp)) {
                temp.delete()
                return Result.retry()
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                return Result.retry()
            }
            Result.success(Data.Builder().putString(KEY_PATH, target.absolutePath).build())
        } catch (e: IOException) {
            temp.delete()
            Result.retry()
        } finally {
            conn?.disconnect()
        }
    }

    private fun isApkFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 1024L * 1024L) return false
        return runCatching {
            val header = ByteArray(2)
            FileInputStream(file).use { it.read(header) == 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte() }
        }.getOrDefault(false)
    }

    companion object {
        const val KEY_URL = "url"
        const val KEY_FILE = "file"
        const val KEY_PERCENT = "percent"
        const val KEY_PATH = "path"
    }
}
