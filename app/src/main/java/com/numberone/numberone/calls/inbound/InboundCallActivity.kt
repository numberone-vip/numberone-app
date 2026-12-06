package com.numberone.numberone.calls.inbound

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.localization.tr

/**
 * Full-screen incoming-call screen. It is shown over the lock screen and closes by itself
 * when the call ends. It never shows wallet or account data.
 */
class InboundCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Window flags work on every supported API level (setShowWhenLocked needs API 27+).
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        setContent {
            val call by InboundCallController.incoming.collectAsState()
            val autoAnswer = remember { intent.getBooleanExtra(EXTRA_AUTO_ANSWER, false) }

            val micLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted -> if (granted) InboundCallController.accept() }

            fun answer() {
                val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) InboundCallController.accept() else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }

            LaunchedEffect(call?.callId) {
                if (autoAnswer && call != null && call?.connected == false) answer()
            }
            LaunchedEffect(call) {
                if (call == null) finish()
            }

            val current = call
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0B0B0D))
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (current != null) {
                    Text(
                        if (current.connected) tr("متصل") else tr("مكالمة واردة"),
                        color = Color(0xFFD4AF37),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        current.fromNumber.ifBlank { tr("رقم غير معروف") },
                        color = Color.White,
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                    if (current.connected) {
                        Button(
                            onClick = { InboundCallController.hangup() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(tr("إنهاء")) }
                    } else {
                        Button(
                            onClick = { InboundCallController.decline() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(tr("رفض")) }
                        Button(
                            onClick = { answer() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                        ) { Text(tr("رد")) }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_AUTO_ANSWER = "auto_answer"
    }
}
