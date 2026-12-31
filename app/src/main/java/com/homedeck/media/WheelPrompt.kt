package com.homedeck.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A question in the wheel's own look, with two buttons big enough to hit from the sofa. */
@Composable
internal fun WheelPrompt(
    title: String,
    text: String,
    no: String,
    yes: String,
    onNo: () -> Unit,
    onYes: () -> Unit,
    colour: Color = Yes,
) = Dialog(onNo, DialogProperties(usePlatformDefaultWidth = false)) {
    BoxWithConstraints(
        Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = onNo),
        Alignment.Center,
    ) {
        val density = LocalDensity.current
        val units = remember(maxHeight, density) { Units(maxHeight / 480, density) }
        with(units) {
            val shape = RoundedCornerShape(36.u)
            Column(
                Modifier.width(520.u).clip(shape).background(Stage).border(3.u, Cream.copy(alpha = .25f), shape)
                    // Taps on the card stay on it.
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(32.u),
                Arrangement.spacedBy(16.u),
                Alignment.CenterHorizontally,
            ) {
                Text(title, color = Cream, fontSize = 34.t, fontFamily = Display, textAlign = TextAlign.Center)
                Text(text, color = Quiet, fontSize = 22.t, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.u)) {
                    BigButton(no, Color(0xFF4A4260), units, Modifier.weight(1f), height = 78, ink = Cream, onClick = onNo)
                    BigButton(yes, colour, units, Modifier.weight(1f), height = 78, onClick = onYes)
                }
            }
        }
    }
}
