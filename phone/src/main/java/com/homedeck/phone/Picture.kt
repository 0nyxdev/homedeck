package com.homedeck.phone

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import com.homedeck.link.PICTURE_BYTES
import com.homedeck.link.SCREEN_HEIGHT
import com.homedeck.link.SCREEN_WIDTH
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** The picture filling the Show's screen, as a JPEG: what doesn't fit is cut off evenly, as the companion does. */
internal fun screenPicture(content: ContentResolver, uri: Uri): ByteArray {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(content, uri)) { decoder, info, _ ->
        val (w, h) = filling(info.size.width, info.size.height)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize(w, h)
        val left = (w - SCREEN_WIDTH) / 2
        val top = (h - SCREEN_HEIGHT) / 2
        decoder.crop = Rect(left, top, left + SCREEN_WIDTH, top + SCREEN_HEIGHT)
    }
    return listOf(90, 75, 50, 25).firstNotNullOf { quality ->
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray().takeIf { it.size <= PICTURE_BYTES }
    }
}

/** The smallest size of the same shape that covers the screen. */
internal fun filling(width: Int, height: Int): Pair<Int, Int> {
    val scale = max(SCREEN_WIDTH / width.toDouble(), SCREEN_HEIGHT / height.toDouble())
    return max(SCREEN_WIDTH, (width * scale).roundToInt()) to max(SCREEN_HEIGHT, (height * scale).roundToInt())
}
