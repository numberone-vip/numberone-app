package com.numberone.numberone.notifications

import com.numberone.numberone.calls.inbound.InboundCallController
import com.numberone.numberone.calls.inbound.InboundCallFeature
import com.numberone.numberone.calls.inbound.InboundCallService
import android.content.Intent
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives backend-pushed SMS-arrival events while the app is backgrounded.
 *
 * The title and body are written here in the app's language rather than taken from the
 * server payload. The OTP is never included in the push; the user opens the app to read it.
 */
class VirtualNumberMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // Saved locally; uploaded only once a session exists (see PushTokenRegistrar).
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            PushTokenRegistrar.onTokenRefreshed(applicationContext, token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] == "call_ended") {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, InboundCallService::class.java).setAction(InboundCallService.ACTION_END)
                )
            }
            return
        }
        if (message.data["type"] == "incoming_call") {
            // Ignore while the inbound feature is off: no notification, no SIP registration.
            if (!InboundCallFeature.isEnabled()) return
            runCatching {
                ContextCompat.startForegroundService(this, Intent(this, InboundCallService::class.java))
            }
            InboundCallController.start(this)
            return
        }
        val activationId = message.data["activation_id"]
        val phone = message.data["phone"]
        val title = tr("وصل رمز تفعيل جديد")
        val body = if (phone.isNullOrBlank()) {
            tr("افتح Number One لعرض الرسالة الجديدة.")
        } else {
            trf("وصلت رسالة جديدة إلى الرقم {0}. افتح التطبيق لعرضها.", phone)
        }
        val id = if (activationId != null) {
            SmsNotifications.notifyId(activationId)
        } else {
            System.currentTimeMillis().toInt()
        }
        SmsNotifications.show(this, id, title, body)
    }
}
