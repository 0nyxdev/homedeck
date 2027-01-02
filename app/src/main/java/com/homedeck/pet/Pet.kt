package com.homedeck.pet

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val HOUR_MS = 3_600_000L
/** From full to empty. Nothing bad happens at empty: it only asks. */
private const val FOOD_LASTS_MS = 12 * HOUR_MS
private const val LOVE_LASTS_MS = 24 * HOUR_MS
private const val NAP_MS = HOUR_MS
/** Woken at night, it stays up this long after it was last touched. */
private const val UP_MS = 120_000L
internal const val NAME_LENGTH = 12

/** The dog or cat. [food] and [love], 0 to 1, are as they were at [at]; see [now]. */
@Serializable
internal data class Pet(
    val name: String,
    val breed: Breed,
    val food: Float = .6f,
    val love: Float = .6f,
    val at: Long = 0,
    val napUntil: Long = 0,
    val bed: Bed = Bed.BASKET,
    val rug: Rug = Rug.TEAL,
    val extra: Extra = Extra.PLANT,
    val hat: Hat = Hat.NONE,
    val neck: Neck = Neck.COLLAR,
) {
    fun now(ms: Long): Pet {
        val gone = (ms - at).coerceAtLeast(0) // the clock can be set back
        return copy(food = (food - gone.toFloat() / FOOD_LASTS_MS).coerceIn(0f, 1f), love = (love - gone.toFloat() / LOVE_LASTS_MS).coerceIn(0f, 1f), at = ms)
    }

    fun full(ms: Long) = now(ms).food > .9f
    fun fed(ms: Long) = now(ms).let { it.copy(food = (it.food + .35f).coerceAtMost(1f), napUntil = 0) }
    fun petted(ms: Long) = now(ms).let { it.copy(love = (it.love + .1f).coerceAtMost(1f), napUntil = 0) }
    fun tuckedIn(ms: Long) = now(ms).copy(napUntil = ms + NAP_MS)
    fun woken(ms: Long) = now(ms).copy(napUntil = 0)

    /** Naps when tucked in, and sleeps at [night] unless someone is playing with it. */
    fun asleep(ms: Long, night: Boolean) = ms < napUntil && napUntil - ms <= NAP_MS || night && ms - at !in 0..UP_MS

    fun mood(ms: Long, night: Boolean): String = now(ms).let {
        when {
            asleep(ms, night) -> "Fast asleep."
            it.food < .25f -> "Hungry! Is that the bowl?"
            it.love < .25f -> "Stroke me? I want a cuddle."
            it.food > .8f && it.love > .8f -> "The happiest ${if (breed.cat) "cat" else "dog"} there is."
            else -> "Happy to see you. Stroke me!"
        }
    }
}

/** Things a later version had and this one doesn't become the usual ones. */
private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

internal fun Pet.saved(): String = json.encodeToString(this)

/** Null for a file that can't be read: then one is picked again. */
internal fun petFrom(text: String): Pet? = runCatching { json.decodeFromString<Pet>(text) }.getOrNull()
