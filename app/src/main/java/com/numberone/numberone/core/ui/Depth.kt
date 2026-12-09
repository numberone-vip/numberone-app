package com.numberone.numberone.core.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.theme.NumberOneColors

/** Layered glass card: soft ambient shadow, metal-glass fill, and a top specular rim. */
fun Modifier.layeredGlass(
    radius: Dp = 22.dp,
    elevation: Dp = 14.dp,
    fill: Brush = NumberOneColors.CardGradient
): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = NumberOneColors.DeepShadow,
            spotColor = NumberOneColors.GoldDeep
        )
        .clip(shape)
        .background(fill)
        .drawWithContent {
            drawContent()
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(0f to NumberOneColors.SpecularRim, 0.45f to Color.Transparent),
                    startY = 0f,
                    endY = size.height
                ),
                cornerRadius = CornerRadius(radius.toPx()),
                style = Stroke(width = 1.dp.toPx())
            )
        }
}

/** Press-down micro-interaction. */
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.97f
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "pressScale"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Pulsing "network connected" dot. */
@Composable
fun LiveStatusDot(modifier: Modifier = Modifier, color: Color = NumberOneColors.LiveGreen) {
    val transition = rememberInfiniteTransition(label = "liveStatus")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    Box(
        modifier = modifier
            .size(8.dp)
            .graphicsLayer { alpha = pulse }
            .background(color, CircleShape)
    )
}
