package com.homedeck.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Stands where something is still to come, and breathes while [onPage]: every page stays composed, and one nobody sees
 * must not keep the Show drawing.
 */
@Composable
internal fun Skeleton(modifier: Modifier, onPage: () -> Boolean, shape: Shape = RoundedCornerShape(16.dp), colour: Color = LocalPalette.current.text) {
    val shown by rememberUpdatedState(onPage)
    val seen by remember { derivedStateOf { shown() } }
    val alpha = if (seen) rememberInfiniteTransition(label = "skeleton").animateFloat(.05f, .13f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "skeleton")
    else remember { mutableFloatStateOf(.05f) }
    Box(modifier.clip(shape).drawBehind { drawRect(colour, alpha = alpha.value) })
}
