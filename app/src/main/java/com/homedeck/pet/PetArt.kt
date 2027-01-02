package com.homedeck.pet

import kotlin.math.hypot
import kotlin.math.pow

/** Small pictures made of square pixels (ARGB, 0 is see-through). Plain Kotlin, so the tests can draw them too. */
internal class Pixels(val w: Int, val h: Int) {
    val at = IntArray(w * h)

    fun dot(x: Int, y: Int, c: Long) {
        if (x in 0 until w && y in 0 until h) at[y * w + x] = c.toInt()
    }

    fun box(x: Int, y: Int, wide: Int, high: Int, c: Long) {
        for (j in y until y + high) for (i in x until x + wide) dot(i, j, c)
    }

    /** About the middle of pixel [cx], [cy]. */
    fun oval(cx: Int, cy: Int, rx: Float, ry: Float, c: Long) {
        for (y in 0 until h) for (x in 0 until w) {
            val dx = (x - cx) / rx
            val dy = (y - cy) / ry
            if (dx * dx + dy * dy <= 1f) at[y * w + x] = c.toInt()
        }
    }

    /**
     * About the corner between four pixels, so both halves are alike. [n] is 2 for an oval, and more for a squarer one. The rim
     * away from the light is [low]. [only] leaves alone what isn't drawn yet, for a mark on a coat.
     */
    fun blob(cx: Int, cy: Int, rx: Float, ry: Float, n: Float, c: Long, low: Long = c, only: Boolean = false) {
        fun within(x: Float, y: Float) = (kotlin.math.abs(x) / rx).pow(n) + (kotlin.math.abs(y) / ry).pow(n) <= 1f
        for (y in 0 until h) for (x in 0 until w) if (within(x - cx + .5f, y - cy + .5f) && (!only || at[y * w + x] != 0)) {
            at[y * w + x] = (if (within(x - cx + .5f, y - cy + 2.5f)) c else low).toInt()
        }
    }

    /** The same box left and right of the line before [cx], [dx] away from it. */
    fun both(cx: Int, dx: Int, y: Int, wide: Int, high: Int, c: Long) {
        box(cx + dx, y, wide, high, c)
        box(cx - dx - wide, y, wide, high, c)
    }

    /** A dark line round everything drawn so far. */
    fun outline(c: Long) {
        val filled = BooleanArray(at.size) { at[it] != 0 }
        fun has(x: Int, y: Int) = x in 0 until w && y in 0 until h && filled[y * w + x]
        for (y in 0 until h) for (x in 0 until w) {
            if (!filled[y * w + x] && (has(x - 1, y) || has(x + 1, y) || has(x, y - 1) || has(x, y + 1))) dot(x, y, c)
        }
    }

    fun put(other: Pixels, left: Int = 0, top: Int = 0) {
        for (y in 0 until other.h) for (x in 0 until other.w) other.at[y * other.w + x].let { if (it != 0) dot(x + left, y + top, it.toLong()) }
    }

    /** Without the empty space around it, and no more than its top [tall] rows. */
    fun trimmed(tall: Int = h): Pixels {
        val filled = at.indices.filter { at[it] != 0 }
        if (filled.isEmpty()) return Pixels(1, 1)
        val left = filled.minOf { it % w }
        val top = filled.first() / w
        val out = Pixels(filled.maxOf { it % w } - left + 1, minOf(tall, filled.last() / w - top + 1))
        for (y in 0 until out.h) for (x in 0 until out.w) out.at[y * out.w + x] = at[(y + top) * w + x + left]
        return out
    }
}

internal enum class Ears { UP, FLOP, FOLD, POM }
internal enum class Tail { CURL, PLUME, THIN, STUB, POM, LONG }
internal enum class Mark { NONE, BLAZE, MASK, SMUDGE, SPOTS, STRIPES, PATCHES, POINTS }
internal enum class Pose { SIT, WALK, EAT, SLEEP, WASH }
internal enum class Eyes { OPEN, SHUT, HAPPY, YAWN }

/** [side] is how much longer than usual it is, in pixels. [saddle] is a darker back. */
internal enum class Breed(
    val label: String, val coat: Long, val light: Long, val dark: Long, val ears: Ears, val tail: Tail,
    val mark: Mark = Mark.NONE, val side: Int = 0, val saddle: Boolean = false, val eye: Long = 0xFF7A4630, val cat: Boolean = false,
) {
    CORGI("Corgi", 0xFFF5A95C, 0xFFFFF8EC, 0xFFDE8540, Ears.UP, Tail.STUB, Mark.BLAZE, side = 2),
    SHIBA("Shiba", 0xFFF09B50, 0xFFFFF1DC, 0xFFD27C36, Ears.UP, Tail.CURL, Mark.MASK),
    GOLDEN("Golden", 0xFFF8CE82, 0xFFFFEFC8, 0xFFE5A955, Ears.FLOP, Tail.PLUME),
    HUSKY("Husky", 0xFF93A4C0, 0xFFFFFFFF, 0xFF6F80A0, Ears.UP, Tail.PLUME, Mark.MASK, eye = 0xFF3FA4F0),
    BEAGLE("Beagle", 0xFFE8A560, 0xFFFFFBF3, 0xFF8A5A42, Ears.FLOP, Tail.THIN, Mark.BLAZE, saddle = true),
    SAUSAGE("Sausage", 0xFFB56B42, 0xFFEBB27C, 0xFF8C4A2C, Ears.FLOP, Tail.THIN, side = 8),
    DALMATIAN("Dalmatian", 0xFFFFFFFF, 0xFFFFFFFF, 0xFF564D5E, Ears.FLOP, Tail.THIN, Mark.SPOTS),
    PUG("Pug", 0xFFF5DAAE, 0xFFFFF0D6, 0xFF6B5450, Ears.FOLD, Tail.CURL, Mark.SMUDGE),
    POODLE("Poodle", 0xFFFFDCE2, 0xFFFFF4F6, 0xFFF7BFCA, Ears.POM, Tail.POM),
    LABRADOR("Labrador", 0xFF6D6280, 0xFF9488A6, 0xFF544A66, Ears.FLOP, Tail.THIN, eye = 0xFFB07A3C),
    GINGER("Ginger", 0xFFFBB769, 0xFFFFF3E0, 0xFFE38C40, Ears.UP, Tail.LONG, Mark.STRIPES, eye = 0xFF5DB85A, cat = true),
    TUXEDO("Tuxedo", 0xFF635A78, 0xFFFFFFFF, 0xFF4C4460, Ears.UP, Tail.LONG, Mark.BLAZE, eye = 0xFFF0CB45, cat = true),
    SIAMESE("Siamese", 0xFFFBEEDB, 0xFFFFF9EF, 0xFF8A6A60, Ears.UP, Tail.LONG, Mark.POINTS, eye = 0xFF4AA3F5, cat = true),
    CALICO("Calico", 0xFFFFFCF6, 0xFFFFFFFF, 0xFF665A68, Ears.UP, Tail.LONG, Mark.PATCHES, eye = 0xFF5DB85A, cat = true),
    GREY("Grey", 0xFFA7B4C9, 0xFFD3DCE8, 0xFF8593AC, Ears.UP, Tail.LONG, eye = 0xFFF2A93A, cat = true),
    PERSIAN("Persian", 0xFFFFF8EE, 0xFFFFFFFF, 0xFFEFDCC4, Ears.UP, Tail.PLUME, eye = 0xFF4AA3F5, cat = true);

    /** The middle of its head over the bowl. */
    val eatX get() = HEAD_X + side * 3 / 4 + 3
    /** The line round it: its own colour, nearly dark. */
    val ink get() = mix(coat, 0xFF45213A, .74f)
}

internal const val PET_W = 64
internal const val PET_H = 58
private const val GROUND = 56
/** Where its head is when it walks, sits and sleeps. */
private const val HEAD_X = 33
private const val SIT_X = 29
private const val PINK = 0xFFFF9EB0
private const val GINGER_PATCH = 0xFFF9AE62
private const val BLUSH = 0xFFFFA9AE
private const val WHITE = 0xFFFFFFFF
private const val INK = 0xFF4A2A40

internal fun mix(a: Long, b: Long, t: Float): Long {
    fun part(shift: Int) = ((a shr shift and 0xFF) + ((b shr shift and 0xFF) - (a shr shift and 0xFF)) * t).toLong() shl shift
    return 0xFF000000 or part(16) or part(8) or part(0)
}

/** One frame, facing right. [step] 0 or 1 for legs, chewing and breathing, [wag] 0 or 1 for the tail. */
internal fun drawn(b: Breed, pose: Pose, eyes: Eyes = Eyes.OPEN, step: Int = 0, wag: Int = 0, hat: Hat = Hat.NONE, neck: Neck = Neck.NONE): Pixels {
    val all = Pixels(PET_W, PET_H)
    fun layer(draw: Pixels.() -> Unit) = all.put(Pixels(PET_W, PET_H).apply { draw(); outline(b.ink) })
    val low = mix(b.coat, b.ink, .17f)
    val feet = if (b.mark == Mark.POINTS) b.dark else b.light
    when (pose) {
        Pose.SIT, Pose.WASH -> {
            val wash = pose == Pose.WASH
            layer { tail(b, SIT_X + 8, GROUND - 5, 1, wag) }
            layer {
                blob(SIT_X, GROUND - 7, 10.5f, 8.5f, 2.3f, b.coat, low)
                marks(b, SIT_X, GROUND - 8)
                blob(SIT_X, GROUND - 8, 5.5f, 7f, 2f, b.light, only = true)
                both(SIT_X, 6, GROUND - 3, 5, 3, low)
            }
            layer {
                if (wash) { box(SIT_X - 6, GROUND - 4, 5, 4, feet); box(SIT_X - 4, GROUND - 2, 1, 2, mix(feet, b.ink, .3f)) }
                else { both(SIT_X, 1, GROUND - 4, 5, 4, feet); both(SIT_X, 3, GROUND - 2, 1, 2, mix(feet, b.ink, .3f)) }
            }
            val y = GROUND - 23 + if (wash) 1 else step
            head(all, b, SIT_X, y, eyes, hat)
            all.put(worn(neck, SIT_X, y + 11))
            if (wash && b.cat) {
                // A paw to lick, and then over the cheek with it.
                if (step == 0) all.both(SIT_X + 1, 0, GROUND - 15, 2, 2, PINK)
                layer { if (step == 0) { box(SIT_X + 3, GROUND - 14, 5, 9, b.coat); blob(SIT_X + 5, GROUND - 14, 3.4f, 3f, 2f, feet) } else { box(SIT_X + 7, GROUND - 17, 4, 11, b.coat); blob(SIT_X + 9, GROUND - 19, 3.4f, 3.4f, 2f, feet) } }
            } else if (wash) layer {
                // A hind leg going behind the ear.
                for (i in 0..8) box(SIT_X + 8 + i * 2 / 3, GROUND - 6 - i, 4, 3, b.coat)
                blob(SIT_X + 15 + step, GROUND - 16 - step * 3, 3.4f, 3.4f, 2f, feet)
            }
        }
        Pose.WALK, Pose.EAT -> {
            val walking = pose == Pose.WALK
            val bob = if (walking) step else 0
            val x = 19
            val left = 12 - b.side / 8
            val right = 31 + b.side * 3 / 4
            layer { tail(b, left + 1, GROUND - 14 - bob, -1, wag) }
            val swing = if (walking) step * 2 - 1 else 0
            layer { box(left + 6 + swing, GROUND - 6, 5, 6, low); box(right - 4 + swing, GROUND - 6, 5, 6, low) }
            layer {
                box(left + 1 - swing, GROUND - 7, 5, 7, b.coat); box(right - 9 - swing, GROUND - 7, 5, 7, b.coat)
                blob((left + right) / 2, GROUND - 10 - bob, (right - left) / 2f + 1, 7f, 2.8f, b.coat, low)
                marks(b, x, GROUND - 11 - bob)
                box(left + 1 - swing, GROUND - 2, 5, 2, feet); box(right - 9 - swing, GROUND - 2, 5, 2, feet)
            }
            if (walking) all.put(worn(neck, right - 6, GROUND - 13 + bob))
            head(all, b, if (walking) HEAD_X + b.side * 3 / 4 else b.eatX, if (walking) GROUND - 22 + bob else GROUND - 15 + step, eyes, hat)
        }
        Pose.SLEEP -> {
            layer { blob(21, GROUND - 7, 15.5f, 8f + step, 2.4f, b.coat, low); marks(b, 17, GROUND - 9) }
            head(all, b, HEAD_X + 2, GROUND - 10, eyes, hat)
            layer {
                when (b.tail) {
                    Tail.POM -> blob(9, GROUND - 4, 4f, 4f, 2f, b.light)
                    Tail.STUB -> {}
                    else -> { blob(14, GROUND - 3, 8f, if (b.tail == Tail.PLUME) 3.6f else 2.6f, 2.2f, tip(b)) }
                }
            }
        }
    }
    return all
}

private fun tip(b: Breed) = when {
    b.tail == Tail.PLUME -> b.light
    b.mark in setOf(Mark.POINTS, Mark.STRIPES, Mark.PATCHES) -> b.dark
    else -> b.coat
}

/** Grows from [x], [y] up and to one [side], -1 or 1. */
private fun Pixels.tail(b: Breed, x: Int, y: Int, side: Int, wag: Int) {
    fun part(out: Int, up: Int, r: Float, c: Long) = blob(x + side * out, y - up, r, r, 2f, c)
    when (b.tail) {
        Tail.CURL -> { part(3 + wag, 5, 5f, b.coat); part(3 + wag, 5, 2f, b.light) }
        Tail.PLUME -> for (i in 0..4) part(2 + i + wag * i / 3, i * 2, 3f + (i % 4) * .4f, if (i > 2) b.light else b.coat)
        Tail.THIN -> for (i in 0..8) part(1 + i * 2 / 3 + wag * i / 3, i, 1.9f, if (i > 6 && b.saddle) b.light else b.coat)
        Tail.STUB -> part(2, 2 + wag, 3.4f, b.light)
        Tail.POM -> { for (i in 0..4) part(2, i, 1.5f, b.coat); part(3 + wag, 8, 4.4f, b.light) }
        // Straight up, with a hook at the end that flicks.
        Tail.LONG -> {
            for (i in 0..11) part(minOf(i, 5), i, 2f, if (b.mark == Mark.STRIPES && i % 4 > 1 || i > 7) tip(b) else b.coat)
            for (i in 1..3) part(5 + if (wag == 0) i else -i, 12, 2f, tip(b))
        }
    }
}

/** The coat's pattern on a body around [x], [y]. */
private fun Pixels.marks(b: Breed, x: Int, y: Int) {
    if (b.saddle) blob(x, y - 4, 10f, 5f, 2f, b.dark, only = true)
    when (b.mark) {
        Mark.SPOTS -> for ((dx, dy) in listOf(-7 to -2, -2 to 2, 3 to -3, 8 to 1, -8 to 4)) blob(x + dx, y + dy, 1.9f, 1.9f, 2f, b.dark, only = true)
        Mark.STRIPES -> for (i in -2..2) for (j in 0..3) if (at[(y - 5 + j) * w + x + i * 4] != 0) box(x + i * 4, y - 5 + j, 2, 1, b.dark)
        Mark.PATCHES -> { blob(x - 6, y - 1, 5f, 4.5f, 2f, GINGER_PATCH, only = true); blob(x + 5, y - 3, 4f, 4f, 2f, b.dark, only = true) }
        else -> {}
    }
}

/** Most of the animal: wide and round, with the eyes low and far apart. */
private fun head(to: Pixels, b: Breed, x: Int, y: Int, eyes: Eyes, hat: Hat) {
    val p = Pixels(PET_W, PET_H)
    val low = mix(b.coat, b.ink, .17f)
    if (b.ears == Ears.UP) {
        val tall = if (b.cat) 9 else 10
        for (s in intArrayOf(-1, 1)) {
            val colour = when (b.mark) { Mark.POINTS -> b.dark; Mark.PATCHES -> if (s < 0) GINGER_PATCH else b.dark; else -> b.coat }
            fun row(y: Int, from: Int, to: Int, c: Long) { for (dx in from..to) p.dot(if (s > 0) x + dx else x - 1 - dx, y, c) }
            for (i in 0..tall + 3) {
                row(y - 7 - tall + i, 10 - i * 7 / tall, 10 + (i + 2) * 3 / tall, colour)
                if (i > 3) row(y - 7 - tall + i, 11 - (i - 2) * 5 / tall, 9 + i * 3 / tall, PINK)
            }
        }
    }
    if (b.ears == Ears.POM) for (dx in intArrayOf(-5, 5, 0)) p.blob(x + dx, y - if (dx == 0) 12 else 10, 6f, 5f, 2f, b.light, mix(b.light, b.dark, .4f))
    p.blob(x, y, 14.7f, 11.3f, 2.25f, b.coat, low)
    when (b.mark) {
        Mark.BLAZE -> { p.both(x, 0, y - 11, 2, 9, b.light); p.both(x, 0, y - 3, 3, 5, b.light); p.blob(x, y + 7, 9f, 6f, 2.2f, b.light, only = true) }
        Mark.MASK -> { p.blob(x - 7, y + 6, 7f, 6.4f, 2.2f, b.light, only = true); p.blob(x + 7, y + 6, 7f, 6.4f, 2.2f, b.light, only = true); p.blob(x, y + 8, 7f, 5f, 2f, b.light, only = true); p.both(x, 5, y - 6, 3, 2, b.light) }
        Mark.SMUDGE -> { p.blob(x - 8, y + 1, 4.4f, 4.6f, 2f, mix(b.coat, b.dark, .4f)); p.blob(x + 8, y + 1, 4.4f, 4.6f, 2f, mix(b.coat, b.dark, .4f)); p.both(x, 0, y - 6, 3, 1, mix(b.coat, b.dark, .5f)) }
        Mark.SPOTS -> { p.blob(x + 8, y - 6, 3f, 2.4f, 2f, b.dark, only = true); p.blob(x - 4, y - 8, 1.9f, 1.9f, 2f, b.dark, only = true) }
        Mark.STRIPES -> { p.both(x, 0, y - 11, 1, 6, b.dark); p.both(x, 3, y - 11, 2, 4, b.dark); p.both(x, 12, y + 2, 3, 1, b.dark); p.both(x, 12, y + 5, 2, 1, b.dark) }
        Mark.PATCHES -> { p.blob(x - 9, y - 6, 8f, 7f, 2f, GINGER_PATCH, only = true); p.blob(x + 10, y - 7, 7f, 6f, 2f, b.dark, only = true) }
        Mark.POINTS -> p.blob(x, y + 4, 9f, 7.5f, 2f, mix(b.coat, b.dark, .45f), only = true)
        Mark.NONE -> {}
    }
    val muzzle = if (b.mark == Mark.SMUDGE || b.mark == Mark.POINTS) b.dark else b.light
    p.blob(x, y + 6, if (b.cat) 4f else 5f, if (b.cat) 2.8f else 3.6f, 2.2f, muzzle)
    p.outline(b.ink)
    to.put(p)

    // Ears that hang lie over the head, with a line of their own.
    if (b.ears != Ears.UP) to.put(Pixels(PET_W, PET_H).apply {
        for (s in intArrayOf(-1, 1)) when (b.ears) {
            Ears.FLOP -> { blob(x + s * 14, y - 1, 4f, 8.5f, 2.4f, b.dark); blob(x + s * 12, y - 7, 4f, 3f, 2f, b.dark) }
            Ears.FOLD -> blob(x + s * 12, y - 7, 4.4f, 4f, 2f, b.dark)
            else -> blob(x + s * 15, y + 1, 5f, 7f, 2f, b.light, mix(b.light, b.dark, .4f))
        }
        outline(b.ink)
    })

    to.put(worn(hat, x, y - if (b.ears == Ears.POM) 15 else 10))

    val black = 0xFF2B1A2B
    for (s in intArrayOf(-1, 1)) {
        val ex = if (s > 0) x + 5 else x - 9 // four wide
        val ey = y - 1
        when (eyes) {
            Eyes.OPEN -> {
                to.box(ex, ey, 4, 5, black)
                to.box(ex + 1, ey - 1, 2, 7, black)
                to.box(ex + 1, ey + 3, 2, 2, b.eye); to.dot(ex + 3, ey + 3, b.eye)
                to.box(ex, ey, 2, 2, WHITE)
                to.dot(ex + 3, ey + 4, mix(b.eye, WHITE, .6f))
            }
            Eyes.SHUT, Eyes.YAWN -> { to.box(ex, ey + 3, 4, 1, black); to.dot(ex - 1, ey + 2, black); to.dot(ex + 4, ey + 2, black) }
            Eyes.HAPPY -> { to.box(ex, ey + 1, 4, 1, black); to.box(ex - 1, ey + 2, 2, 1, black); to.box(ex + 3, ey + 2, 2, 1, black) }
        }
    }
    to.both(x, 9, y + 6, 3, 2, if (b.mark == Mark.SMUDGE) mix(BLUSH, b.coat, .3f) else BLUSH)
    val ink = if (muzzle == b.dark) black else b.ink
    val nose = if (b.cat) 0xFFF58AA0 else black
    to.both(x, 0, y + 4, if (b.cat) 1 else 2, 1, nose)
    to.both(x, 0, y + 5, 1, 1, nose)
    if (!b.cat) to.dot(x - 1, y + 4, mix(black, WHITE, .5f))
    if (eyes == Eyes.YAWN) { to.blob(x, y + 9, 3.4f, 3.4f, 2f, black); to.both(x, 0, y + 9, 2, 3, PINK); return }
    to.both(x, 0, y + 6, 1, 1, ink)
    to.both(x, 1, y + 7, 2, 1, ink)
    to.both(x, 3, y + 6, 1, 1, ink)
    if (eyes == Eyes.HAPPY && !b.cat) { to.both(x, 0, y + 7, 2, 2, PINK); to.both(x, 0, y + 9, 1, 1, PINK) }
}

internal enum class Hat(val label: String) { NONE("No hat"), PARTY("Party"), BEANIE("Beanie"), TOP("Top hat"), BOW("Bow"), CROWN("Crown"), COWBOY("Cowboy"), FLOWER("Flower") }
internal enum class Neck(val label: String) { NONE("Nothing"), COLLAR("Bell collar"), TAG("Tag collar"), BANDANA("Bandana"), BOW_TIE("Bow tie"), SCARF("Scarf") }

/** Two loops and a knot, about [x], [y]. */
private fun Pixels.bow(x: Int, y: Int, size: Int, c: Long, dark: Long) {
    for (i in 0..size) both(x, 1 + i, y - 1 - i / 2, 1, 3 + i / 2 * 2, c)
    both(x, 0, y - 1, 1, 3, dark)
}

/** Sits on the head: [y] is where its brim goes. */
private fun worn(hat: Hat, x: Int, y: Int) = Pixels(PET_W, PET_H).apply {
    when (hat) {
        Hat.NONE -> return@apply
        Hat.PARTY -> { for (i in 0..9) both(x, 0, y - 9 + i, 1 + i * 2 / 3, 1, if (i / 2 % 2 == 0) 0xFF6FC8E8 else 0xFFFF8FAB); blob(x, y - 10, 2.4f, 2.4f, 2f, 0xFFFFE27A) }
        Hat.BEANIE -> { blob(x, y, 11f, 8f, 2.2f, 0xFF7CC4B8); box(x - 13, y, 26, 10, 0); for (i in -12 until 12) box(x + i, y - 1, 1, 3, if (i and 1 == 0) 0xFF5AA79B else 0xFF8FD9CC); blob(x, y - 9, 3f, 3f, 2f, WHITE, 0xFFE4DCEC) }
        Hat.TOP -> { both(x, 0, y - 9, 6, 9, 0xFF55496B); both(x, 0, y - 3, 6, 2, 0xFFE8556E); both(x, 0, y, 10, 2, 0xFF55496B) }
        Hat.BOW -> bow(x, y - 1, 6, 0xFFFF7D9C, 0xFFD9557A)
        Hat.CROWN -> {
            both(x, 0, y - 3, 7, 4, 0xFFFFD24A); for (i in intArrayOf(-7, -1, 5)) { box(x + i, y - 6, 2, 3, 0xFFFFD24A); box(x + i, y - 7, 2, 1, 0xFFFFF0A8) }
            both(x, 0, y - 2, 1, 2, 0xFFE8556E); both(x, 4, y - 2, 1, 2, 0xFF6FC8E8)
        }
        Hat.COWBOY -> { blob(x, y - 3, 7.4f, 6f, 2.6f, 0xFFC98A55); both(x, 0, y - 9, 1, 2, 0); both(x, 0, y - 2, 7, 2, 0xFF7A4B30); both(x, 0, y, 13, 2, 0xFFC98A55); both(x, 11, y - 2, 3, 2, 0xFFC98A55) }
        Hat.FLOWER -> { for ((dx, dy) in listOf(-3 to 0, 3 to 0, 0 to -3, 0 to 3)) blob(x + 7 + dx, y + dy, 2.5f, 2.5f, 2f, 0xFFFFF4FA); blob(x + 7, y, 2f, 2f, 2f, 0xFFFFC93C) }
    }
    outline(INK)
}

/** Goes under the chin, which is at [y]. */
private fun worn(neck: Neck, x: Int, y: Int) = Pixels(PET_W, PET_H).apply {
    when (neck) {
        Neck.NONE -> return@apply
        Neck.COLLAR -> { both(x, 0, y, 7, 2, 0xFFE8556E); blob(x, y + 3, 2f, 2f, 2f, 0xFFFFD24A) }
        Neck.TAG -> { both(x, 0, y, 7, 2, 0xFF4F9BE8); blob(x, y + 3, 2f, 2f, 2f, 0xFFE4E8F0) }
        Neck.BANDANA -> { both(x, 0, y, 8, 2, 0xFFE8556E); for (i in 0..5) both(x, 0, y + 2 + i, 7 - i, 1, 0xFFE8556E); for ((dx, dy) in listOf(-5 to 2, 0 to 2, 4 to 3, -2 to 5, 2 to 6)) dot(x + dx, y + dy, WHITE) }
        Neck.BOW_TIE -> bow(x, y + 2, 4, 0xFF9A7BE0, 0xFF7355BC)
        Neck.SCARF -> { both(x, 0, y, 8, 3, 0xFF7CC46C); box(x + 2, y + 3, 4, 6, 0xFF7CC46C); for (i in intArrayOf(-6, -2, 2, 6)) box(x + i, y, 2, 3, 0xFFFFF4DC); box(x + 2, y + 5, 4, 1, 0xFFFFF4DC); box(x + 2, y + 7, 4, 1, 0xFFFFF4DC) }
    }
    outline(INK)
}

internal const val ROOM_W = 108
internal const val ROOM_H = 84
private const val FLOOR = 50
internal const val BOWL_X = 92
internal const val BOWL_Y = 76
internal const val BED_X = 28
internal const val BED_Y = 72

/** What is behind the pet: the wall with its window, and the floor. */
internal fun room(light: Light): Pixels {
    val night = light == Light.NIGHT
    val p = Pixels(ROOM_W, ROOM_H)
    fun c(day: Long, dark: Long) = if (night) dark else day
    p.box(0, 0, ROOM_W, FLOOR, c(0xFFF7D9B8, 0xFF2B2647))
    for (x in 4 until ROOM_W step 12) for (y in 5 until FLOOR step 12) p.box(x + (y / 12 % 2) * 6, y, 2, 2, c(0xFFF1C69C, 0xFF353059))
    p.box(0, FLOOR - 4, ROOM_W, 4, c(0xFFFFF3E0, 0xFF3E3868))
    p.box(0, FLOOR, ROOM_W, ROOM_H - FLOOR, c(0xFFC98B5E, 0xFF3A2C46))
    for ((row, y) in (FLOOR until ROOM_H step 8).withIndex()) {
        p.box(0, y, ROOM_W, 1, c(0xFFB27649, 0xFF2F2339))
        for (x in 14 + row * 17 % 36 until ROOM_W step 36) p.box(x, y, 1, 8, c(0xFFB27649, 0xFF2F2339))
    }
    // The window.
    p.box(57, 7, 30, 27, c(0xFFFFFFFF, 0xFF5A5285))
    p.box(59, 9, 26, 23, c(if (light == Light.EVENING) 0xFFF59A7B else 0xFF9EDCF5, 0xFF141233))
    if (night) {
        p.oval(78, 16, 4f, 4f, 0xFFFFF1C2); p.oval(80, 15, 3f, 3f, 0xFF141233)
        for ((x, y) in listOf(63 to 13, 68 to 20, 64 to 27, 75 to 26)) p.dot(x, y, 0xFFFFF1C2)
    } else if (light == Light.EVENING) {
        p.box(59, 9, 26, 7, 0xFF8E6BB0); p.box(59, 16, 26, 6, 0xFFD97F9A)
        p.oval(79, 27, 4f, 4f, 0xFFFFD98A)
        p.box(59, 29, 26, 3, 0xFF5E7A68)
    } else {
        p.oval(79, 14, 3f, 3f, 0xFFFFE27A)
        p.oval(66, 20, 3.4f, 2.4f, 0xFFFFFFFF); p.oval(70, 20, 4f, 3.2f, 0xFFFFFFFF); p.oval(74, 21, 3f, 2f, 0xFFFFFFFF)
        p.box(59, 29, 26, 3, 0xFF8BCB7C)
    }
    p.box(71, 9, 2, 23, c(0xFFFFFFFF, 0xFF5A5285))
    p.box(55, 34, 34, 2, c(0xFFEAD2B5, 0xFF4B4474))
    // A picture of a bone.
    p.box(18, 11, 20, 15, c(0xFF8A5A3C, 0xFF4A3358)); p.box(20, 13, 16, 11, c(0xFFFFF6E6, 0xFF6A6294))
    bone(p, 24, 16, c(0xFFE9A36B, 0xFF9C93C6))
    // A lamp on a cord.
    p.put(Pixels(ROOM_W, ROOM_H).apply {
        box(LAMP_X, 0, 1, 7, INK)
        for (i in 0..5) box(LAMP_X - 2 - i, 6 + i, 5 + i * 2, 1, c(0xFF7CC4B8, 0xFF3A5C70))
        outline(INK)
        box(LAMP_X - 2, 12, 5, 2, if (light == Light.EVENING) 0xFFFFF6C8 else c(0xFFEFE3CC, 0xFF6A6294))
    })
    return p
}

/** The evening has its lamps on; only late at night are they out. */
internal enum class Light { DAY, EVENING, NIGHT }

internal fun lightAt(hour: Int) = when (hour) {
    in 7..16 -> Light.DAY
    in 17..22 -> Light.EVENING
    else -> Light.NIGHT
}

private const val LAMP_X = 47
private const val LAMP_Y = 12

/** What is in the room, as it looks in [light]: in the evening warm and bright round the lamps, and dusky away from them. */
internal fun Pixels.lit(light: Light, floorLamp: Boolean = false) = apply {
    if (light != Light.DAY) for (i in at.indices) if (at[i] != 0) {
        val c = at[i].toLong() and 0xFFFFFFFF
        at[i] = if (light == Light.NIGHT) mix(c, 0xFF1C1838, .45f).toInt() else {
            fun away(x: Int, y: Int) = hypot((i % w - x).toFloat(), (i / w - y).toFloat())
            val far = minOf(away(LAMP_X, LAMP_Y), if (floorLamp) away(97, 37) else 999f)
            if (far < 24f) mix(c, 0xFFFFE9A8, .5f * (1 - far / 24f)).toInt()
            // In steps, as pixels would.
            else mix(c, 0xFF4A2A58, (((far - 24f) / 9).toInt() * .09f).coerceAtMost(.42f)).toInt()
        }
    }
}

/** Everything behind the pet. */
internal fun scenery(light: Light, bed: Bed, rug: Rug, extra: Extra): Pixels {
    val things = Pixels(ROOM_W, ROOM_H).apply { put(rug(rug)); put(extra(extra)); put(bedBack(bed)) }
    val p = room(light)
    if (light == Light.NIGHT) p.put(things.lit(light)) else { p.put(things); p.lit(light, extra == Extra.LAMP) }
    return p
}

/** Where the pet sleeps. [lift] is how far above the floor. */
internal enum class Bed(val label: String, val lift: Int) {
    BASKET("Basket", 0), COUCH("Couch", 8), CUSHION("Cushion", 5), BOX("Box", 2), TENT("Tent", 2), ROYAL("Royal", 5)
}
internal enum class Rug(val label: String) { TEAL("Teal"), HEART("Heart"), STRIPES("Stripes"), STARS("Starry"), GRASS("Grass"), NONE("No rug") }
internal enum class Extra(val label: String) { PLANT("Plant"), LAMP("Lamp"), TOWER("Cat tower"), TEDDY("Teddy"), BOOKS("Books"), NONE("Nothing") }

internal fun rug(rug: Rug) = Pixels(ROOM_W, ROOM_H).apply {
    fun rings(outer: Long, inner: Long) { oval(68, 73, 32.4f, 8.4f, outer); oval(68, 73, 28.4f, 6.4f, inner); oval(68, 73, 24.4f, 4.6f, outer) }
    when (rug) {
        Rug.TEAL -> rings(0xFF5FA8A0, 0xFF86C9BE)
        Rug.HEART -> { blob(58, 71, 15f, 7.5f, 2f, 0xFFFF9DB4); blob(78, 71, 15f, 7.5f, 2f, 0xFFFF9DB4); for (i in 0..7) box(45 + i * 3, 74 + i, 46 - i * 6, 1, 0xFFFF9DB4); blob(58, 69, 6f, 2.4f, 2f, 0xFFFFC2D0) }
        Rug.STRIPES -> for (x in 38..98) box(x, 66, 1, 14, listOf(0xFFF2C14E, 0xFFFFF4DC, 0xFFE8706A, 0xFFFFF4DC)[(x - 38) / 5 % 4])
        Rug.STARS -> { oval(68, 73, 32.4f, 8.4f, 0xFF4C4C8F); for ((x, y) in listOf(46 to 71, 55 to 76, 64 to 69, 73 to 75, 82 to 70, 90 to 74)) { box(x - 1, y, 3, 1, 0xFFFFE27A); box(x, y - 1, 1, 3, 0xFFFFE27A) } }
        Rug.GRASS -> { oval(68, 73, 32.4f, 8.4f, 0xFF7CC46C); for (i in 0..14) box(42 + i * 11 % 52, 69 + i * 3 % 8, 1, 2, 0xFF5AA650); for ((x, y) in listOf(50 to 70, 66 to 77, 86 to 72)) { box(x - 1, y, 3, 1, WHITE); box(x, y - 1, 1, 3, WHITE); dot(x, y, 0xFFFFD24A) } }
        Rug.NONE -> {}
    }
}

/** Stands against the wall on the right, behind the bowl. */
internal fun extra(extra: Extra) = Pixels(ROOM_W, ROOM_H).apply {
    when (extra) {
        Extra.PLANT -> {
            for ((x, y) in listOf(91 to 44, 103 to 43, 97 to 37, 92 to 51, 103 to 51)) { blob(x, y, 4.5f, 6f, 2f, 0xFF6BBF73, 0xFF4C9C5C); box(x - 1, y - 2, 1, 6, 0xFF8FD994) }
            blob(97, 52, 3f, 6f, 2f, 0xFF4C9C5C)
            for (i in 0..8) box(91 + i / 4, 56 + i, 13 - i / 4 * 2, 1, 0xFFE8845A)
            box(90, 56, 15, 3, 0xFFF2A077); outline(INK)
        }
        Extra.LAMP -> {
            box(97, 44, 2, 20, 0xFF9A6A4A); box(92, 63, 12, 2, 0xFF9A6A4A)
            for (i in 0..11) box(93 - i / 3, 31 + i, 10 + i / 3 * 2, 1, 0xFFFFD98A)
            outline(INK)
        }
        Extra.TOWER -> {
            box(96, 30, 4, 34, 0xFFE8C9A0); for (y in 32..62 step 3) box(96, y, 4, 1, 0xFFC9A274)
            box(89, 27, 17, 4, 0xFF9DB4E8); box(88, 46, 11, 4, 0xFF9DB4E8); box(88, 62, 19, 4, 0xFF9DB4E8)
            outline(INK)
            box(91, 50, 1, 4, INK); blob(92, 55, 2f, 2f, 2f, 0xFFFF7D9C)
        }
        Extra.TEDDY -> {
            blob(97, 59, 6.5f, 6.5f, 2f, 0xFFC98F5E, 0xFFAF7546); both(97, 4, 62, 4, 4, 0xFFC98F5E)
            both(97, 4, 42, 4, 4, 0xFFC98F5E); blob(97, 49, 7.5f, 6.5f, 2f, 0xFFC98F5E, 0xFFAF7546)
            blob(97, 52, 3f, 2.4f, 2f, 0xFFF0D2A8); outline(INK)
            both(97, 3, 48, 1, 2, INK); both(97, 0, 50, 1, 1, INK); both(97, 1, 55, 3, 2, 0xFFE8556E); both(97, 0, 55, 1, 2, 0xFFB83A54)
        }
        Extra.BOOKS -> {
            box(88, 30, 19, 35, 0xFFB57A4E)
            for (shelf in 0..2) { box(90, 32 + shelf * 11, 15, 9, 0xFF7A4B30); for (i in 0..4) { val tall = 6 + (i * 2 + shelf) % 3; box(90 + i * 3, 41 + shelf * 11 - tall, 2, tall, listOf(0xFFE8706A, 0xFFF2C14E, 0xFF7CC4B8, 0xFF9DB4E8, 0xFFFF9DB4)[(i + shelf * 2) % 5]) } }
            outline(INK)
        }
        Extra.NONE -> {}
    }
}

/** The part of the bed behind the pet. */
internal fun bedBack(bed: Bed) = Pixels(ROOM_W, ROOM_H).apply {
    val l = BED_X - 26
    when (bed) {
        Bed.BASKET -> { oval(BED_X, BED_Y - 5, 26.4f, 8.4f, 0xFFD9577A); outline(INK); oval(BED_X, BED_Y - 4, 22.4f, 5.4f, 0xFFFFE3E8) }
        Bed.COUCH -> {
            box(l + 4, 76, 3, 4, 0xFF9A6A4A); box(l + 45, 76, 3, 4, 0xFF9A6A4A)
            blob(BED_X, 56, 25f, 15f, 5f, 0xFF6FA8DC); box(l + 2, 62, 48, 15, 0xFF5E97CC)
            outline(INK)
            box(BED_X, 43, 1, 22, 0xFF5487B8); box(l + 3, 66, 46, 5, 0xFF8CC0EE); box(l + 3, 71, 46, 1, 0xFF4A7CAC)
            for ((x, y) in listOf(BED_X - 12 to 51, BED_X + 12 to 51)) dot(x, y, 0xFF4A7CAC)
        }
        Bed.CUSHION -> { blob(BED_X, 73, 27f, 7f, 2.6f, 0xFFB9A2F0, 0xFF977DD6); outline(INK); blob(BED_X, 70, 21f, 3.4f, 2f, 0xFFD2C2FA) }
        Bed.BOX -> { box(l + 2, 60, 48, 14, 0xFFA87B4F); for (i in 0..4) { box(l - i / 2 + 1, 60 - i, 6, 1, 0xFFD9AC78); box(l + 45 + i / 2, 60 - i, 6, 1, 0xFFD9AC78) }; outline(INK) }
        Bed.TENT -> {
            box(BED_X - 1, 22, 2, 8, 0xFF9A6A4A); dot(BED_X - 3, 21, 0xFF9A6A4A); dot(BED_X + 2, 21, 0xFF9A6A4A); dot(BED_X - 2, 22, 0xFF9A6A4A); dot(BED_X + 1, 22, 0xFF9A6A4A)
            for (i in 0..50) { val half = 2 + i / 2; box(BED_X - half, 27 + i, half * 2, 1, if (i / 7 % 2 == 0) 0xFFFFF4DC else 0xFFF7B2A0) }
            outline(INK)
            for (i in 0..41) { val half = 1 + i * 11 / 20; box(BED_X - half, 36 + i, half * 2, 1, 0xFF6B4A62) }
            box(BED_X - 22, 75, 44, 3, 0xFFFFE3A8)
        }
        Bed.ROYAL -> {
            blob(BED_X, 58, 25f, 16f, 3f, 0xFFF2C14E); box(l + 1, 60, 50, 17, 0xFFF2C14E)
            for (x in intArrayOf(l + 4, BED_X, l + 48)) blob(x, 41, 2.5f, 2.5f, 2f, 0xFFFFE27A)
            outline(INK)
            blob(BED_X, 59, 21f, 13f, 3f, 0xFF9A5BC4); for (x in intArrayOf(-12, 0, 12)) for (y in intArrayOf(51, 58)) dot(BED_X + x + (y % 2) * 6 - 3, y, 0xFFFFE27A)
            box(l + 2, 69, 48, 4, WHITE); box(l + 2, 73, 48, 4, 0xFFC65B8C)
        }
    }
}

/** The part of the bed over the pet lying in it. */
internal fun bedFront(bed: Bed) = Pixels(ROOM_W, ROOM_H).apply {
    val l = BED_X - 26
    when (bed) {
        Bed.BASKET -> {
            for (x in l..BED_X + 26) {
                val d = (x - BED_X) / 26f
                val lip = BED_Y - 4 + (7 * kotlin.math.sqrt(1 - d * d) * .7f).toInt()
                box(x, lip - 2, 1, 6, 0xFFEB6F8F)
                dot(x, lip - 2, 0xFFFF9DB4)
            }
            outline(INK)
            bone(this, BED_X - 4, BED_Y + 1, 0xFFFFF6E6)
        }
        Bed.COUCH -> { for (x in intArrayOf(l, l + 46)) blob(x + 3, 68, 4f, 10f, 4f, 0xFF7DB4E6, 0xFF5E97CC); outline(INK) }
        Bed.BOX -> { box(l + 2, 68, 48, 12, 0xFFC99A66); box(l + 2, 68, 48, 1, 0xFFE0B684); outline(INK); put(heart(0xFFA87B4F), BED_X - 3, 71) }
        Bed.CUSHION, Bed.TENT, Bed.ROYAL -> {}
    }
}

internal fun bowl(food: Boolean) = Pixels(ROOM_W, ROOM_H).apply {
    if (food) { oval(BOWL_X, BOWL_Y - 4, 6f, 3f, 0xFFA9683C); dot(BOWL_X - 2, BOWL_Y - 6, 0xFFC98A55); dot(BOWL_X + 2, BOWL_Y - 5, 0xFFC98A55) }
    for (i in 0..4) box(BOWL_X - 7 - i / 2, BOWL_Y - 3 + i, 15 + i / 2 * 2, 1, if (i == 0) 0xFF8CC4FF else 0xFF4F9BE8)
    outline(INK)
}

/** What it runs after: a tennis ball, or wool for a cat. */
internal fun ball(cat: Boolean) = Pixels(9, 9).apply {
    oval(4, 4, 3.4f, 3.4f, if (cat) 0xFFE8659A else 0xFFD3EE54)
    if (cat) { box(2, 3, 5, 1, 0xFFC04A7C); box(3, 5, 4, 1, 0xFFC04A7C); dot(4, 2, 0xFFFF9DC2) }
    else { dot(2, 2, 0xFFFFFFFF); dot(3, 3, 0xFFFFFFFF); dot(3, 4, 0xFFFFFFFF); dot(3, 5, 0xFFFFFFFF); dot(2, 6, 0xFFFFFFFF) }
    outline(INK)
}

internal fun snore() = Pixels(5, 5).apply { box(0, 0, 5, 1, 0xFFFFFFFF); box(0, 4, 5, 1, 0xFFFFFFFF); for (i in 1..3) dot(4 - i, i, 0xFFFFFFFF) }

/** 8 by 5. */
internal fun bone(p: Pixels, x: Int, y: Int, c: Long) {
    p.box(x + 1, y + 1, 6, 3, c)
    for (i in intArrayOf(0, 6)) { p.box(x + i, y, 2, 2, c); p.box(x + i, y + 3, 2, 2, c) }
}

/** 7 by 6. */
internal fun heart(c: Long) = Pixels(7, 6).apply {
    for ((y, row) in listOf(".XX.XX.", "XXXXXXX", "XXXXXXX", ".XXXXX.", "..XXX..", "...X...").withIndex()) row.forEachIndexed { x, k -> if (k == 'X') dot(x, y, c) }
    dot(1, 1, 0xFFFFFFFF)
}

/** 9 by 5. */
internal fun fish(c: Long) = Pixels(9, 5).apply {
    for ((y, row) in listOf("..XXX...X", ".XXXXX.XX", "XXXXXXXX.", ".XXXXX.XX", "..XXX...X").withIndex()) row.forEachIndexed { x, k -> if (k == 'X') dot(x, y, c) }
    dot(2, 1, 0xFF2B1A2B)
}
