package com.numberone.numberone.calls.inbound

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.numberone.numberone.core.components.ltr
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors

/**
 * Full-screen incoming-call screen. It is shown over the lock screen and closes by itself
 * when the call ends. It never shows wallet or account data.
 */
class InboundCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Window flags work on every supported API level (setShowWhenLocked needs API 27+).
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        setContent {
            val call by InboundCallController.incoming.collectAsState()
            val autoAnswer = remember { intent.getBooleanExtra(EXTRA_AUTO_ANSWER, false) }

            val micLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted -> if (granted) InboundCallController.accept() }

            fun answer() {
                val granted = ContextCompat.checkSelfPermission(
                    this@InboundCallActivity, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) InboundCallController.accept() else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }

            LaunchedEffect(call?.callId) {
                if (autoAnswer && call != null && call?.connected == false) answer()
            }
            LaunchedEffect(call) {
                if (call == null) finish()
            }

            val current = call
            val pulse by rememberInfiniteTransition(label = "incoming_ring").animateFloat(
                initialValue = 1f,
                targetValue = 1.18f,
                animationSpec = infiniteRepeatable(animation = tween(1400), repeatMode = RepeatMode.Reverse),
                label = "incoming_pulse"
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF0B0B0D), Color(0xFF1C1607), Color(0xFF0B0B0D))
                        )
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 28.dp, vertical = 40.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Header: brand badge and call state
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = NumberOneColors.GoldMid.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, NumberOneColors.GoldLight.copy(alpha = 0.5f))
                        ) {
                            Text(
                                "NUMBER ONE",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                                color = NumberOneColors.GoldLight,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 2.sp
                            )
                        }
                        Text(
                            if (current?.connected == true) tr("متصل") else tr("مكالمة واردة"),
                            color = NumberOneColors.GoldLight,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Center: pulsing gold avatar and caller number
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(180.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(150.dp)
                                    .scale(pulse)
                                    .clip(CircleShape)
                                    .background(NumberOneColors.GoldMid.copy(alpha = 0.12f))
                            )
                            Box(
                                modifier = Modifier
                                    .size(124.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep)
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Filled.Call,
                                    contentDescription = null,
                                    tint = NumberOneColors.Obsidian,
                                    modifier = Modifier.size(52.dp)
                                )
                            }
                        }
                        Text(
                            current?.fromNumber?.takeIf { it.isNotBlank() }?.let { ltr(it) } ?: tr("رقم غير معروف"),
                            color = Color.White,
                            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp),
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }

                    // Footer: circular answer / decline / hang-up buttons
                    if (current != null) {
                        if (current.connected) {
                            CallActionButton(
                                color = Color(0xFFD32F2F),
                                icon = Icons.Filled.CallEnd,
                                label = tr("إنهاء"),
                                onClick = { InboundCallController.hangup() }
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                CallActionButton(
                                    color = Color(0xFFD32F2F),
                                    icon = Icons.Filled.CallEnd,
                                    label = tr("رفض"),
                                    onClick = { InboundCallController.decline() }
                                )
                                CallActionButton(
                                    color = Color(0xFF2E7D32),
                                    icon = Icons.Filled.Call,
                                    label = tr("رد"),
                                    onClick = { answer() }
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.height(78.dp))
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_AUTO_ANSWER = "auto_answer"
    }
}

/** Large circular call button with its label underneath. */
@Composable
private fun CallActionButton(color: Color, icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(color)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(34.dp))
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}
