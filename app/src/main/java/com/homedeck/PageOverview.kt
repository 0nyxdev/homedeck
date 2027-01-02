package com.homedeck

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.homedeck.settings.Page
import com.homedeck.settings.label
import com.homedeck.ui.LocalPalette
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.max

private const val CLOSES_AFTER_MS = 30_000L

/** Two fingers closing. From the second finger on, what is underneath sees none of it, so a pinch never draws, taps or swipes. */
internal fun Modifier.onPinchIn(onPinch: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        var widest = 0f
        var done = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val down = event.changes.filter { it.pressed }
            if (down.size >= 2) {
                val apart = (down[0].position - down[1].position).getDistance()
                widest = max(widest, apart)
                if (!done && apart < widest * .75f && widest - apart > 48.dp.toPx()) {
                    done = true
                    onPinch()
                }
            }
            if (widest > 0f) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

private const val COLUMNS = 3
private const val ROWS_IN_VIEW = 3

/** Every page, small, three to a row; a tap goes to one. An arrow says there are more rows below. Leaves by itself, so it can't hide the clock all day. */
@Composable
internal fun PageOverview(pages: List<Page>, current: Page, shots: Map<Page, GraphicsLayer>, onPick: (Page) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    BoxWithConstraints(
        Modifier.fillMaxSize().background(p.background)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close", onClick = onClose)
            .padding(16.dp).testTag("page-overview"),
        contentAlignment = Alignment.Center,
    ) {
        val rows = pages.chunked(COLUMNS)
        val gap = 12.dp
        val name = 24.dp
        val inView = rows.size.coerceAtMost(ROWS_IN_VIEW)
        val arrow = if (rows.size > ROWS_IN_VIEW) 20.dp else 0.dp
        val width = min((maxWidth - gap * (rows[0].size - 1)) / rows[0].size, ((maxHeight - arrow - gap * (inView - 1)) / inView - name) * 2)
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val row = with(LocalDensity.current) { (width / 2 + name + gap).roundToPx() }
        // Opens with the page you are on in view.
        LaunchedEffect(Unit) { scroll.scrollTo(row * (pages.indexOf(current) / COLUMNS - ROWS_IN_VIEW + 1).coerceAtLeast(0)) }
        LaunchedEffect(scroll) {
            snapshotFlow { scroll.value }.collectLatest { // not while someone is looking through them
                delay(CLOSES_AFTER_MS)
                onClose()
            }
        }
        Column(Modifier.padding(bottom = arrow).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = Alignment.CenterHorizontally) {
            for (row in rows) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (page in row) {
                    val here = page == current
                    val shape = RoundedCornerShape(10.dp)
                    Column(
                        Modifier.clip(shape).clickable(onClickLabel = "Open") { onPick(page) }.testTag("overview-${page.tag}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(width, width / 2).clip(shape).drawBehind {
                                val shot = shots[page] ?: return@drawBehind
                                if (shot.size.width > 0) scale(size.width / shot.size.width, Offset.Zero) { drawLayer(shot) }
                            }.border(if (here) 2.dp else 1.dp, if (here) p.text else p.muted.copy(alpha = .4f), shape),
                            contentAlignment = Alignment.Center,
                        ) { if (page !in shots) Text("Opens when you tap", color = p.muted, fontSize = 13.sp) }
                        Text(
                            page.label, Modifier.height(name).padding(top = 3.dp), color = if (here) p.text else p.muted,
                            fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
        // Rounding can leave a pixel to go at the end.
        val more by remember { derivedStateOf { scroll.maxValue - scroll.value > 4 } }
        if (more) Icon(
            Icons.Filled.KeyboardArrowDown, "More pages below",
            Modifier.align(Alignment.BottomCenter).offset(y = 10.dp).size(26.dp).clip(CircleShape).background(p.text)
                .clickable { scope.launch { scroll.animateScrollBy(row.toFloat()) } }.testTag("overview-more"),
            tint = p.background,
        )
    }
}
