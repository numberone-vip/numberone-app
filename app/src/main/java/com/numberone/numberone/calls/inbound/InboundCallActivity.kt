package com.numberone.numberone.calls.inbound

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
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
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.VolumeUp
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
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import java.util.Locale
import kotlinx.coroutines.delay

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
            // Consumed once: a caller promoted from "waiting" must never be answered automatically.
            var autoAnswer by remember {
                mutableStateOf(intent.getBooleanExtra(EXTRA_AUTO_ANSWER, false))
            }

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
                if (autoAnswer && call != null) {
                    autoAnswer = false
                    intent.removeExtra(EXTRA_AUTO_ANSWER)
                    if (call?.connected == false) answer()
                }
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
                            listOf(NumberOneColors.Obsidian, Color(0xFF14110A), NumberOneColors.Obsidian)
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
                            current?.fromNumber?.takeIf { it.isNotBlank() && it != "unknown" }?.let { ltr(it) }
                                ?: tr("رقم غير معروف"),
                            color = Color.White,
                            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp),
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                        if (current?.connected == true) {
                            CallDurationText(current.connectedAtMs, color = NumberOneColors.GoldLight)
                        }
                    }

                    // Footer: circular answer / decline / hang-up buttons
                    if (current != null) {
                        if (current.connected) {
                            ConnectedCallControls(current, labelColor = Color.White)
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
                current?.waiting?.let {
                    CallWaitingBanner(
                        it,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(16.dp)
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_AUTO_ANSWER = "auto_answer"
    }
}

/** Live call duration, counted from the moment of answering. */
@Composable
internal fun CallDurationText(connectedAtMs: Long, color: Color) {
    var seconds by remember(connectedAtMs) { mutableLongStateOf(elapsedSeconds(connectedAtMs)) }
    LaunchedEffect(connectedAtMs) {
        while (true) {
            seconds = elapsedSeconds(connectedAtMs)
            delay(250)
        }
    }
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    val text = if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
    Text(ltr(text), color = color, fontSize = 22.sp, fontWeight = FontWeight.Medium)
}

private fun elapsedSeconds(sinceMs: Long): Long =
    ((SystemClock.elapsedRealtime() - sinceMs) / 1000).coerceAtLeast(0)

/** Mute, hang up and speaker buttons of an answered call. */
@Composable
internal fun ConnectedCallControls(call: InboundCallController.Ui, labelColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        CallToggleButton(
            active = call.muted,
            icon = if (call.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
            label = if (call.muted) tr("إلغاء الكتم") else tr("كتم"),
            labelColor = labelColor,
            onClick = { InboundCallController.toggleMute() }
        )
        CallActionButton(
            color = Color(0xFFD32F2F),
            icon = Icons.Filled.CallEnd,
            label = tr("إنهاء"),
            labelColor = labelColor,
            onClick = { InboundCallController.hangup() }
        )
        CallToggleButton(
            active = call.speakerOn,
            icon = Icons.Filled.VolumeUp,
            label = tr("مكبر الصوت"),
            labelColor = labelColor,
            onClick = { InboundCallController.toggleSpeaker() }
        )
    }
}

/** Circular on/off button: gold fill when on, dark with a gold ring when off. */
@Composable
private fun CallToggleButton(
    active: Boolean,
    icon: ImageVector,
    label: String,
    labelColor: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(if (active) NumberOneColors.GoldMid else NumberOneColors.Obsidian)
                .border(1.5.dp, NumberOneColors.GoldLight, CircleShape)
                .toggleable(value = active, role = Role.Switch, onValueChange = { onClick() }),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (active) NumberOneColors.Obsidian else NumberOneColors.GoldLight,
                modifier = Modifier.size(32.dp)
            )
        }
        Text(label, color = labelColor, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

/** Large circular call button with its label underneath. */
@Composable
private fun CallActionButton(
    color: Color,
    icon: ImageVector,
    label: String,
    labelColor: Color = Color.White,
    onClick: () -> Unit
) {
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
        Text(label, color = labelColor, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}


