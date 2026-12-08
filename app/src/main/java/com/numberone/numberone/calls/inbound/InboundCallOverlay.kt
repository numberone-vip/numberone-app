package com.numberone.numberone.calls.inbound

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.components.ltr
import com.numberone.numberone.core.localization.tr

/**
 * Incoming-call overlay. Shown as a dialog, so it appears above whichever screen is open.
 * Renders nothing while [InboundCallFeature.isEnabled] is false.
 */
@Composable
fun InboundCallHost() {
    if (!InboundCallFeature.isEnabled()) return
    val call by InboundCallController.incoming.collectAsState()
    val current = call ?: return
    val ctx = LocalContext.current

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            InboundCallController.accept()
        } else {
            InboundCallController.decline()
        }
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                current.waiting?.let {
                    CallWaitingBanner(it)
                    Spacer(Modifier.height(20.dp))
                }
                Text(
                    text = if (current.connected) tr("مكالمة واردة نشطة") else tr("مكالمة واردة"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = ltr(current.phoneNumber),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (current.fromNumber.isNotBlank() && current.fromNumber != "unknown") {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = tr("من: ") + ltr(current.fromNumber),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (current.connected) {
                    Spacer(Modifier.height(12.dp))
                    CallDurationText(current.connectedAtMs, color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.height(36.dp))

                if (current.connected) {
                    ConnectedCallControls(current, labelColor = MaterialTheme.colorScheme.onSurface)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        Button(
                            onClick = { InboundCallController.decline() },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text(tr("رفض"), fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    ctx,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    InboundCallController.accept()
                                } else {
                                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                        ) {
                            Text(tr("رد"), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
