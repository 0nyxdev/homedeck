package com.homedeck.link

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * What the phone app and the Show say to each other, over TLS: the phone asks, the Show answers. Each message is its
 * length and then JSON. The two are updated separately: add fields with a default, don't rename or remove one.
 */

/** A setting another device can edit. Values travel as text. */
@Serializable
data class RemoteField(
    val key: String,
    val section: String,
    val label: String,
    /** bool, number, text, choice, days, or order: its options from left to right, blank for the order they come in. */
    val type: String,
    val value: String,
    val unit: String = "",
    val options: List<RemoteOption> = emptyList(),
    /** What a number may be, so the other side can say so before sending it. */
    val min: Int? = null,
    val max: Int? = null,
)

@Serializable
data class RemoteOption(val value: String, val label: String)

/** What the Show is doing, for the companion's status card and tray icon, and the phone. */
@Serializable
data class ShowStatus(
    /** Latest reading as shown, e.g. "5.2"; blank when there is no recent one. */
    val glucose: String = "",
    val unit: String = "",
    val trend: String = "",
    /** urgent, low, high, ok, or stale. */
    val level: String = "stale",
    val muted: Boolean = false,
    /** "Muted until 07:00" or "Muted"; blank when not muted. */
    val mute: String = "",
    val alarms: String = "",
    /** Screen brightness 0-100, or -1 when unknown. */
    val brightness: Int = -1,
    val lux: Float? = null,
    /** How signing in to Home Assistant stands, e.g. "Signed in". */
    val ha: String = "",
)

/** The first message on a connection has [token], or [pair] and [name]; later ones need neither. */
@Serializable
data class PhoneAsk(
    val token: String? = null,
    /** Proof of knowing the code on the Show's screen, see [pairProof]. */
    val pair: String? = null,
    val name: String = "",
    val edits: Map<String, String> = emptyMap(),
    /** The page to move the Show to. */
    val page: String? = null,
    /** With [page] while a finger is still swiping: how far from it, -0.5 to 0.5 of a page. Null when let go. */
    val offset: Float? = null,
    /** Only what changes by itself is wanted back, not the settings: for swiping, and for keeping up. */
    val brief: Boolean = false,
    /** Asks for a picture of the Show's screen, unless it still is the one with this hash. */
    val look: String? = null,
    /** Silences the alarm called this (see [ShowAlarm.type]), by the Show's own rules. Refused when another is sounding by now. */
    val dismiss: String? = null,
    val snooze: String? = null,
    /** Pauses alarms for this long; 0 ends a pause. */
    val pauseMinutes: Int? = null,
    /** Mute mode, as the button on top of the Show. */
    val mute: Boolean? = null,
    /** Turns the Show's screen on or off. */
    val screen: Boolean? = null,
    /** Plays an alarm type's sound on the Show for a few seconds. */
    val testAlarm: String? = null,
    /** A JPEG for behind the Show's pages, in base64. */
    val picture: String? = null,
)

/** The Show's screen while it stood still on [page]. */
@Serializable
data class ShowPicture(val page: String, val hash: String, /** In base64. */ val jpeg: String)

/** The alarm sounding on the Show, in words the phone can show as they are. */
@Serializable
data class ShowAlarm(
    val type: String,
    val title: String,
    /** The reading, or how long there hasn't been one. */
    val detail: String = "",
    val snoozeMinutes: Int = 15,
    /** What dismissing does, e.g. "returns in 15 min if still low". */
    val dismissed: String = "",
    val test: Boolean = false,
)

@Serializable
data class PhoneReply(
    /** Why the ask was refused; the rest is still what the Show has now. */
    val error: String? = null,
    /** The phone isn't, or is no longer, paired. */
    val unpaired: Boolean = false,
    /** Only [page], [alarm] and [picture] are filled in; the rest is as it was. */
    val brief: Boolean = false,
    /** After pairing: this phone's token, and the Show's own proof of knowing the code. */
    val token: String? = null,
    val proof: String? = null,
    val fields: List<RemoteField> = emptyList(),
    val status: ShowStatus = ShowStatus(),
    /** The Show's pages from left to right, and the one it is on. */
    val pages: List<RemoteOption> = emptyList(),
    val page: String = "",
    val alarm: ShowAlarm? = null,
    /** "18:30" while alarms are paused from the quick controls or a phone. */
    val pausedUntil: String = "",
    /** The setting behind the screen's brightness now: the night's or the day's. */
    val brightnessKey: String = "",
    val picture: ShowPicture? = null,
)

/** The Show's screen, which a picture has to fill. */
const val SCREEN_WIDTH = 960
const val SCREEN_HEIGHT = 480

/** Fits in a message, as base64. */
const val PICTURE_BYTES = 700_000

const val PHONE_PORT = 8767

/** Most that is read from someone who hasn't proved who they are, and from someone who has. */
const val STRANGER_BYTES = 4 * 1024
const val FRIEND_BYTES = 1024 * 1024

val wireJson = Json { ignoreUnknownKeys = true }

inline fun <reified T> DataOutputStream.send(message: T) {
    val bytes = wireJson.encodeToString(message).toByteArray()
    writeInt(bytes.size)
    write(bytes)
    flush()
}

inline fun <reified T> DataInputStream.receive(limit: Int): T {
    val size = readInt()
    if (size !in 0..limit) throw IOException("Message too long")
    return try {
        wireJson.decodeFromString<T>(String(ByteArray(size).also(::readFully)))
    } catch (e: IllegalArgumentException) {
        throw IOException("Message not understood", e)
    }
}

fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

/** 256 random bits. */
fun newToken(): String = hex(ByteArray(32).also(SecureRandom()::nextBytes))

/** No 0, 1, I or O, which look like others. */
private const val CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
const val CODE_LENGTH = 8

fun newCode(): String = SecureRandom().let { r -> String(CharArray(CODE_LENGTH) { CODE_LETTERS[r.nextInt(CODE_LETTERS.length)] }) }

/** A typed code without its dash, spaces or small letters. */
fun plainCode(typed: String): String = typed.uppercase().filter { it in CODE_LETTERS }

/**
 * Shows that [side] ("phone" or "show") knows the pairing code, and sees the certificate with this [fingerprint].
 * Someone in between has another certificate, so what they pass on doesn't match, and the slow key keeps them from
 * working the code out of it before it expires.
 */
fun pairProof(code: String, fingerprint: String, side: String): String {
    val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(plainCode(code).toCharArray(), fingerprint.toByteArray(), 50_000, 256)).encoded
    return hex(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(side.toByteArray()))
}

fun sameProof(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
