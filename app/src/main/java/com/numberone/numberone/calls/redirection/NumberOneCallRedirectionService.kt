package com.numberone.numberone.calls.redirection

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.numberone.numberone.MainActivity
import com.numberone.numberone.R
import com.numberone.numberone.core.diagnostics.AppBlackBox
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf

@RequiresApi(Build.VERSION_CODES.Q)
class NumberOneCallRedirectionService : CallRedirectionService() {

    override fun onPlaceCall(
        handle: Uri,
        initialPhoneAccount: PhoneAccountHandle,
        allowInteractiveResponse: Boolean
    ) {
        val rawNumber = handle.schemeSpecificPart?.trim().orEmpty()

        // تمرير المكالمات العادية فوراً دون تأخير
        placeCallUnmodified()

        if (rawNumber.isBlank() || isEmergencyOrUssd(rawNumber)) return

        runCatching {
            showPrivateCallSuggestion(rawNumber)
            AppBlackBox.record("CALL_REDIRECT", "suggestion_shown", "target=$rawNumber")
        }
    }

    private fun isEmergencyOrUssd(number: String): Boolean {
        val clean = number.replace(" ", "").replace("-", "")
        if (clean.startsWith("*") || clean.endsWith("#")) return true
        val emergencyNumbers = setOf("110", "112", "113", "114", "115", "118", "119", "emergency services")
        return clean in emergencyNumbers
    }

    private fun showPrivateCallSuggestion(targetNumber: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "private_call_suggest"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                tr("اقتراح الاتصال الخاص"),
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("prefill_dial_number", targetNumber)
        }
        val pi = PendingIntent.getActivity(
            this,
            targetNumber.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(tr("اتصال خاص عبر Number One"))
            .setContentText(trf("اضغط للاتصال بـ {0} برقم دولي خاص يحمي خصوصيتك", targetNumber))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        nm.notify(targetNumber.hashCode(), notification)
    }
}
