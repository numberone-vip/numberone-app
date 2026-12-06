package com.numberone.numberone.calls.inbound

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Handles the Answer and Decline buttons on the incoming-call notification. */
class InboundCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ANSWER -> {
                // Answering needs the microphone permission, so the call screen does it.
                val open = Intent(context, InboundCallActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(InboundCallActivity.EXTRA_AUTO_ANSWER, true)
                context.startActivity(open)
            }
            ACTION_DECLINE -> InboundCallController.decline()
        }
    }

    companion object {
        const val ACTION_ANSWER = "com.numberone.numberone.inbound.ANSWER"
        const val ACTION_DECLINE = "com.numberone.numberone.inbound.DECLINE"
    }
}
