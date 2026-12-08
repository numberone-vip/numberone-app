package com.numberone.numberone.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.numberone.numberone.core.theme.NumberOneColors

// ---------------------------------------------------------------------------
// Royal surfaces: one visual language for cards, buttons and inputs.
// Every surface is painted from the gradients in NumberOneColors so the whole
// app reads as one obsidian-and-gold family.
// ---------------------------------------------------------------------------

/** Gold border used on cards and fields: a warm gold edge fading into the dark border tone. */
private val RoyalEdge: Brush
    get() = Brush.linearGradient(
        listOf(NumberOneColors.GoldDeep.copy(alpha = 0.45f), NumberOneColors.DarkBorder)
    )

/**
 * Card painted with [NumberOneColors.CardGradient]. Use it for every content card in the app.
 * Pass [onClick] to make the whole card tappable.
 */
@Composable
fun RoyalCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(6.dp, shape, ambientColor = Color.Black, spotColor = NumberOneColors.GoldDeep)
            .clip(shape)
            .background(NumberOneColors.CardGradient)
            .border(1.dp, RoyalEdge, shape)
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                else Modifier
            )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

/**
 * Primary call-to-action painted with [NumberOneColors.GoldGradient].
 * Text and spinner use [NumberOneColors.InkOnGold] for contrast on gold.
 * When disabled or loading, the gold fades to graphite so it never looks tappable.
 */
@Composable
fun RoyalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val active = enabled && !loading
    val shape = RoundedCornerShape(16.dp)
    val fill: Brush = if (active) NumberOneColors.GoldGradient else SolidColor(NumberOneColors.Graphite)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .shadow(
                elevation = if (active) 10.dp else 0.dp,
                shape = shape,
                ambientColor = NumberOneColors.GoldMid,
                spotColor = NumberOneColors.GoldMid
            )
            .clip(shape)
            .background(fill)
            .border(1.dp, Color.White.copy(alpha = 0.22f), shape)
            .clickable(enabled = active, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = NumberOneColors.InkOnGold,
                strokeWidth = 2.dp
            )
        } else {
            Text(
                text = text,
                color = if (active) NumberOneColors.InkOnGold else NumberOneColors.DarkMutedText,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

/**
 * Text input on the same card gradient as [RoyalCard]. The border turns gold while focused
 * and red when [isError] is true. The label sits above the field, and [supportingText]
 * (hint or error) sits below it.
 */
@Composable
fun RoyalTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(16.dp)

    val borderBrush: Brush = when {
        isError -> SolidColor(MaterialTheme.colorScheme.error)
        focused -> NumberOneColors.GoldGradient
        else -> RoyalEdge
    }
    val labelColor = when {
        isError -> MaterialTheme.colorScheme.error
        focused -> NumberOneColors.GoldMid
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = labelColor
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(shape)
                .background(NumberOneColors.CardGradient)
                .border(1.dp, borderBrush, shape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty() && placeholder != null) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = NumberOneColors.DarkMutedText
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    singleLine = singleLine,
                    interactionSource = interaction,
                    keyboardOptions = keyboardOptions,
                    visualTransformation = visualTransformation,
                    cursorBrush = SolidColor(NumberOneColors.GoldMid),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
            trailingIcon?.invoke()
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else NumberOneColors.DarkMutedText
            )
        }
    }
}
