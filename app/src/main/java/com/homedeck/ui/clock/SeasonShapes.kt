package com.homedeck.ui.clock

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.homedeck.settings.ClockSeason
import kotlin.math.PI
import kotlin.math.cos

/** What falls, each drawn once as a picture from -1 to 1 both ways: that allows for detail and is cheap to draw often. */
internal object SeasonShapes {
    /** Made about as large as it is shown: shrinking it a lot would leave it jagged. */
    private fun picture(wide: Int, tall: Int = wide, draw: DrawScope.() -> Unit) = ImageBitmap(wide, tall).also { image ->
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(wide.toFloat(), tall.toFloat())) {
            withTransform({ translate(wide / 2f, tall / 2f); scale(wide / 2f, tall / 2f, Offset.Zero) }) { draw() }
        }
        image.asAndroidBitmap().setHasMipMap(true)
    }

    /** The right-hand side of each leaf from its tip to its foot; the left mirrors it. */
    private class Kind(val round: Boolean, val veins: List<Pair<Offset, Offset>>, val side: List<Offset>)

    private val KINDS = listOf(
        // Maple
        Kind(
            false, listOf(Offset(0f, .22f) to Offset(.66f, -.3f), Offset(0f, .24f) to Offset(.44f, .2f), Offset(0f, -.3f) to Offset(.2f, -.6f)),
            listOf(
            Offset(0f, -.96f), Offset(.15f, -.68f), Offset(.31f, -.76f), Offset(.23f, -.3f), Offset(.5f, -.56f), Offset(.57f, -.43f), Offset(.86f, -.48f),
            Offset(.76f, -.2f), Offset(.92f, -.1f), Offset(.52f, .18f), Offset(.58f, .36f), Offset(.05f, .29f), Offset(0f, .3f),
            ),
        ),
        // Oak
        Kind(
            true, listOf(Offset(0f, -.35f) to Offset(.3f, -.5f), Offset(0f, .05f) to Offset(.4f, -.06f), Offset(0f, .36f) to Offset(.26f, .3f)),
            listOf(
            Offset(0f, -.94f), Offset(.26f, -.9f), Offset(.17f, -.64f), Offset(.46f, -.62f), Offset(.46f, -.36f), Offset(.19f, -.27f), Offset(.58f, -.17f),
            Offset(.54f, .12f), Offset(.18f, .14f), Offset(.42f, .28f), Offset(.3f, .5f), Offset(.08f, .46f), Offset(0f, .6f),
            ),
        ),
        // Beech
        Kind(
            true, listOf(-.45f, -.15f, .15f, .4f).map { Offset(0f, it) to Offset(if (it < -.3f) .2f else .36f, it - .22f) },
            listOf(
            Offset(0f, -.98f), Offset(.1f, -.74f), Offset(.36f, -.5f), Offset(.5f, -.1f), Offset(.44f, .3f), Offset(.2f, .54f), Offset(0f, .6f),
            ),
        ),
        // Aspen
        Kind(
            true, listOf(Offset(0f, .3f) to Offset(.5f, .14f), Offset(0f, .1f) to Offset(.46f, -.16f), Offset(0f, -.2f) to Offset(.24f, -.42f)),
            listOf(
            Offset(0f, -.9f), Offset(.08f, -.62f), Offset(.5f, -.38f), Offset(.74f, .08f), Offset(.6f, .46f), Offset(.22f, .52f), Offset(0f, .4f),
            ),
        ),
    )

    /** Each leaf goes from the first colour at its heart to the second at its edge. */
    private val LEAF_COLOURS = listOf(
        Color(0xFFF0962E) to Color(0xFFC8401F), Color(0xFFF7C548) to Color(0xFFE07B1F), Color(0xFFD9482B) to Color(0xFF96211C),
        Color(0xFFF4D768) to Color(0xFFCF9A2B), Color(0xFFB9763A) to Color(0xFF7A4522),
    )
    private val PETAL_COLOURS = listOf(
        Color(0xFFF27BA8) to Color(0xFFFFD3E2), Color(0xFFEC6A9C) to Color(0xFFFFC0D6), Color(0xFFF58FB5) to Color(0xFFFFE6EF),
        Color(0xFFE85F95) to Color(0xFFFFB3CE), Color(0xFFF7A3C2) to Color(0xFFFFF4F8),
    )

    private fun outline(kind: Kind) = Path().apply {
        val points = kind.side + kind.side.drop(1).dropLast(1).reversed().map { Offset(-it.x, it.y) }
        moveTo(points[0].x, points[0].y)
        if (!kind.round) points.drop(1).forEach { lineTo(it.x, it.y) } else {
            // Through the middle of each side, with the points themselves pulling; the tip and the foot stay sharp.
            val foot = kind.side.size - 1
            for (i in 1 until points.size) {
                val here = points[i]
                val next = if (i == foot - 1 || i == foot || i == points.size - 1) points[(i + 1) % points.size] else (here + points[i + 1]) / 2f
                if (i == foot) lineTo(((here + points[i + 1]) / 2f).x, ((here + points[i + 1]) / 2f).y) else quadraticTo(here.x, here.y, next.x, next.y)
            }
        }
        close()
    }

    private fun leaf(kind: Kind, colours: Pair<Color, Color>) = picture(76) {
        val (heart, edge) = colours
        val path = outline(kind)
        val dark = lerp(edge, Color.Black, .45f)
        drawPath(Path().apply { moveTo(0f, .2f); quadraticTo(0f, .7f, .14f, .96f) }, dark, style = Stroke(.075f, cap = StrokeCap.Round))
        drawPath(path, Brush.radialGradient(listOf(heart, edge), Offset(0f, .1f), .95f))
        // One half lies in the shade.
        clipPath(path) { drawRect(Color.Black.copy(alpha = .14f), Offset.Zero, Size(1f, 1f)); drawRect(Color.Black.copy(alpha = .14f), Offset(0f, -1f), Size(1f, 1f)) }
        val vein = lerp(heart, Color(0xFFFFF0C0), .45f).copy(alpha = .85f)
        drawLine(vein, Offset(0f, .5f.coerceAtMost(kind.side.last().y)), Offset(0f, -.78f), .055f, StrokeCap.Round)
        for ((from, to) in kind.veins) for (way in listOf(-1, 1)) drawLine(vein, from, Offset(way * to.x, to.y), .04f, StrokeCap.Round)
        drawPath(path, dark.copy(alpha = .7f), style = Stroke(.045f, join = StrokeJoin.Round))
    }

    /** From its foot at the middle up, with the notch of a cherry petal. */
    private fun petal(size: Float, foot: Float) = Path().apply {
        fun y(v: Float) = foot - v * size
        moveTo(0f, y(0f))
        cubicTo(-.34f * size, y(.22f), -.66f * size, y(.72f), -.2f * size, y(1f))
        lineTo(0f, y(.84f))
        lineTo(.2f * size, y(1f))
        cubicTo(.66f * size, y(.72f), .34f * size, y(.22f), 0f, y(0f))
        close()
    }

    private fun DrawScope.petal(path: Path, size: Float, foot: Float, colours: Pair<Color, Color>) {
        drawPath(path, Brush.radialGradient(0f to colours.first, .45f to lerp(colours.first, colours.second, .75f), 1f to colours.second, center = Offset(0f, foot), radius = size))
        for (way in -1..1) drawLine(colours.first.copy(alpha = .45f), Offset(0f, foot - .15f * size), Offset(way * .2f * size, foot - .68f * size), .03f * size, StrokeCap.Round)
        drawPath(path, lerp(colours.first, Color(0xFF8C2F55), .3f).copy(alpha = .45f), style = Stroke(.035f, join = StrokeJoin.Round))
    }

    private val leaves by lazy { KINDS.map { kind -> LEAF_COLOURS.map { leaf(kind, it) } } }
    private val petals by lazy { PETAL_COLOURS.map { picture(40) { petal(petal(1.8f, .9f), 1.8f, .9f, it) } } }
    private val blossoms by lazy {
        PETAL_COLOURS.map { colours ->
            picture(56) {
                val one = petal(.94f, 0f)
                for (i in 0..4) rotate(i * 72f, Offset.Zero) { petal(one, .94f, 0f, colours) }
                for (i in 0..9) rotate(i * 36f + 18, Offset.Zero) {
                    val far = if (i % 2 == 0) .36f else .26f
                    drawLine(Color(0xFFC9386F), Offset.Zero, Offset(0f, -far), .03f)
                    drawCircle(Color(0xFFFFD75E), .05f, Offset(0f, -far))
                }
            }
        }
    }
    private val soft by lazy { picture(20) { drawCircle(Brush.radialGradient(0f to Color.White, .45f to Color.White.copy(alpha = .85f), 1f to Color.Transparent, center = Offset.Zero, radius = 1f), 1f, Offset.Zero) } }
    private val crystals by lazy {
        listOf(listOf(.45f to .3f, .7f to .2f), listOf(.35f to .2f, .6f to .32f), listOf(.62f to .34f)).map { twigs ->
            picture(42) {
                for (i in 0..5) rotate(i * 60f, Offset.Zero) {
                    drawLine(Color.White, Offset.Zero, Offset(0f, -.92f), .11f, StrokeCap.Round)
                    for ((at, long) in twigs) for (way in listOf(-1, 1)) drawLine(Color.White, Offset(0f, -at), Offset(way * long * .87f, -at - long * .5f), .09f, StrokeCap.Round)
                }
            }
        }
    }
    private val drop by lazy {
        picture(8, 56) {
            val path = Path().apply { moveTo(0f, -1f); cubicTo(.1f, 0f, .9f, .5f, .9f, .8f); cubicTo(.9f, 1.05f, -.9f, 1.05f, -.9f, .8f); cubicTo(-.9f, .5f, -.1f, 0f, 0f, -1f); close() }
            drawPath(path, Brush.verticalGradient(listOf(Color(0x008FC3F5), Color(0xFF8FC3F5), Color(0xFFD6ECFF)), -1f, 1f))
        }
    }

    private fun DrawScope.put(image: ImageBitmap, x: Float, y: Float, across: Float, tall: Float, turn: Float = 0f, alpha: Float = 1f) =
        withTransform({ translate(x, y); rotate(turn, Offset.Zero); scale(across / image.width, tall / image.height, Offset.Zero) }) {
            drawImage(image, Offset(-image.width / 2f, -image.height / 2f), alpha)
        }

    /** One leaf, petal or blossom, turned over as far as its roll. */
    fun DrawScope.bit(season: ClockSeason, f: Flake) {
        val kind = (f.luck * 997).toInt()
        val open = cos(f.roll * PI.toFloat() / 180)
        // Never quite edge on, or it would vanish.
        val flat = if (open < 0) minOf(open, -.3f) else maxOf(open, .3f)
        when {
            season == ClockSeason.AUTUMN -> put(leaves[kind % KINDS.size][f.look], f.x, f.y, f.size * flat, f.size, f.turn)
            kind % 6 == 0 -> put(blossoms[f.look], f.x, f.y, f.size * 1.5f * maxOf(flat, .7f), f.size * 1.5f, f.turn)
            else -> put(petals[f.look], f.x, f.y, f.size * flat, f.size, f.turn)
        }
    }

    fun DrawScope.snowflake(f: Flake) {
        if (!f.loose && f.luck > CRYSTAL) {
            val wide = (20 + 70 * (f.luck - CRYSTAL)) * density
            put(crystals[f.look % crystals.size], f.x, f.y, wide, wide, f.turn, .9f)
        } else put(soft, f.x, f.y, f.size * 2.8f, f.size * 2.8f, alpha = if (f.loose) 1f else .5f + .5f * f.luck)
    }

    fun DrawScope.raindrop(f: Flake) {
        val tall = (24 + 20 * f.luck) * density
        put(drop, f.x, f.y - tall / 2, (4f + 2 * f.luck) * density, tall, alpha = .45f + .4f * f.luck)
    }

    private const val CRYSTAL = .8f
}
