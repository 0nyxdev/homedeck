package com.homedeck

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Grows from the middle of the screen; a swipe any way throws it off. Leaves by itself so it can't hide the clock all night. */
@Composable
internal fun Pongus(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val grow = remember { Animatable(0f) }
    val drag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 120f)) }
    LaunchedEffect(Unit) {
        delay(30_000)
        onClose()
    }
    Box(
        Modifier.fillMaxSize()
            .drawBehind { drawRect(Color.White, alpha = (grow.value - drag.value.getDistance() / size.width).coerceIn(0f, 1f)) }
            .pointerInput(Unit) {
                fun release() {
                    scope.launch {
                        val d = drag.value
                        if (d.getDistance() > 48.dp.toPx()) {
                            drag.animateTo(d / d.getDistance() * size.width.toFloat(), tween(250))
                            onClose()
                        } else {
                            drag.animateTo(Offset.Zero)
                        }
                    }
                }
                detectDragGestures(onDragEnd = ::release, onDragCancel = ::release) { change, by ->
                    change.consume()
                    scope.launch { drag.snapTo(drag.value + by) }
                }
            },
    ) {
        Image(
            painterResource(R.drawable.pongus), "Pongus",
            Modifier.fillMaxSize().padding(32.dp).graphicsLayer {
                scaleX = grow.value
                scaleY = grow.value
                translationX = drag.value.x
                translationY = drag.value.y
            },
        )
    }
}
