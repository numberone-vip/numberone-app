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
 * Receives backend-pushed SMS-arrival and account events.
 *
 * For SMS, OTP is never included in the push; the user opens the app to read it.
 * For deposit/offer/system events while foregrounded, title/body are read from payload.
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
        val type = message.data["type"]

        if (type == "call_ended") {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, InboundCallService::class.java).setAction(InboundCallService.ACTION_END)
                )
            }
            return
        }
        if (type == "incoming_call") {
            // Ignore while the inbound feature is off: no notification, no SIP registration.
            if (!InboundCallFeature.isEnabled()) return
            runCatching {
                ContextCompat.startForegroundService(this, Intent(this, InboundCallService::class.java))
            }
            InboundCallController.start(this)
            return
        }

        if (type == "deposit" || type == "offer" || type == "system") {
            val title = message.data["title"]?.takeIf { it.isNotBlank() }
                ?: message.notification?.title?.takeIf { it.isNotBlank() }
                ?: tr("Number One")
            val body = message.data["body"]?.takeIf { it.isNotBlank() }
                ?: message.notification?.body?.takeIf { it.isNotBlank() }
                ?: tr("افتح Number One لعرض التحديث الجديد.")
            val tag = message.data["notification_id"] ?: message.data["event_id"] ?: message.messageId
            val id = if (!tag.isNullOrBlank()) {
                SmsNotifications.notifyId(tag)
            } else {
                System.currentTimeMillis().toInt()
            }
            SmsNotifications.show(this, id, title, body)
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
