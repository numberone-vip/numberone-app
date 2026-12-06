package com.numberone.numberone.calls.inbound

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class InboundCallService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val stopIfNoCall = Runnable { stopSelf() }
    private var scope: CoroutineScope? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NotificationCompat.Builder(this, "virtual_number_sms")
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle("مكالمة واردة")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 7101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)

        // Stop after 60s only if no call ever arrives. Once a call is seen, the service
        // lives until that call ends, however long it lasts.
        handler.removeCallbacks(stopIfNoCall)
        handler.postDelayed(stopIfNoCall, 60_000)

        if (scope == null) {
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            scope = sc
            sc.launch {
                var seenCall = false
                InboundCallController.incoming.collect { call ->
                    if (call != null) {
                        seenCall = true
                        handler.removeCallbacks(stopIfNoCall)
                    } else if (seenCall) {
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(stopIfNoCall)
        scope?.cancel()
        scope = null
        super.onDestroy()
    }
}
