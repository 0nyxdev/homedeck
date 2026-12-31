package com.homedeck.phone

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homedeck.link.RemoteOption
import kotlinx.coroutines.launch

/**
 * The Echo Show's own screen. The real one moves with the finger on this one, and this one follows when someone swipes that.
 * [pictures] has what each page looked like last; one not seen yet has only its name.
 */
@Composable
internal fun Mirror(pages: List<RemoteOption>, page: String, pictures: Map<String, ImageBitmap>, onMove: (page: String, offset: Float?) -> Unit) {
    val scope = rememberCoroutineScope()
    val now by rememberUpdatedState(pages)
    val pager = rememberPagerState(pages.indexOfFirst { it.value == page }.coerceAtLeast(0)) { now.size }
    // Only a finger here moves the Show; following it must not send it anywhere.
    var swiped by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect {
            when (it) {
                is DragInteraction.Start -> { swiped = true; held = true }
                is DragInteraction.Stop, is DragInteraction.Cancel -> held = false
            }
        }
    }
    LaunchedEffect(pager) {
        // Let go: where it is going, at once, so both screens get there together.
        snapshotFlow {
            if (!swiped) null
            else if (held) pager.currentPage to pager.currentPageOffsetFraction
            else pager.targetPage to null
        }.collect { move -> move?.let { (at, offset) -> now.getOrNull(at)?.let { onMove(it.value, offset) } } }
    }
    LaunchedEffect(page, pages) {
        val at = pages.indexOfFirst { it.value == page }
        if (at >= 0 && at != pager.targetPage && !held) {
            swiped = false
            pager.animateScrollToPage(at)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalPager(
            pager,
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xFF1C2123)).border(1.dp, Color(0xFF353C3F), RoundedCornerShape(24.dp)).padding(10.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black).aspectRatio(2f),
            beyondViewportPageCount = 1,
            key = { now.getOrNull(it)?.value ?: it },
        ) { i ->
            val shown = now.getOrNull(i) ?: return@HorizontalPager
            val picture = pictures[shown.value]
            if (picture != null) Image(picture, "${shown.label} on the Echo Show", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium)
            else Box(Modifier.fillMaxSize(), Alignment.Center) { Text(shown.label, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            pages.forEachIndexed { i, p ->
                val chosen = pager.targetPage == i
                val view = remember { BringIntoViewRequester() }
                LaunchedEffect(chosen) { if (chosen) view.bringIntoView() }
                FilterChip(
                    chosen, { swiped = false; onMove(p.value, null); scope.launch { pager.animateScrollToPage(i) } }, { Text(p.label) },
                    Modifier.bringIntoViewRequester(view).semantics { contentDescription = "Show ${p.label}" },
                    shape = CircleShape, border = null,
                    colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                )
            }
        }
    }
}
