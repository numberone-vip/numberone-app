package com.numberone.numberone.core.util

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import java.io.File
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

            if (target.exists()) target.delete()
            temp.renameTo(target)
            Result.success(Data.Builder().putString(KEY_PATH, target.absolutePath).build())
        } catch (e: IOException) {
            temp.delete()
            Result.retry()
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        const val KEY_URL = "url"
        const val KEY_FILE = "file"
        const val KEY_PERCENT = "percent"
        const val KEY_PATH = "path"
    }
}
