package com.numberone.numberone.calls.inbound

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class InboundCallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NotificationCompat.Builder(this, "virtual_number_sms")
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle("مكالمة واردة")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 7101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
        Handler(Looper.getMainLooper()).postDelayed({ stopSelf() }, 60_000)
        return START_NOT_STICKY
    }
}
