package com.numberone.numberone.core.util

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

object ApkDownloadScheduler {
    const val WORK_NAME = "apk-update"

    fun apkFileName(versionCode: Long): String = "NumberOne-update-v$versionCode.apk"

    fun enqueue(context: Context, url: String, versionCode: Long) {
        val request = OneTimeWorkRequestBuilder<ApkDownloadWorker>()
            .setInputData(
                workDataOf(
                    ApkDownloadWorker.KEY_URL to url,
                    ApkDownloadWorker.KEY_FILE to apkFileName(versionCode)
                )
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }
}
