package com.homedeck.media

import com.homedeck.home.HomeEntity
import com.homedeck.link.RemoteField
import com.homedeck.link.ShowStatus
import kotlinx.serialization.Serializable

/** What the Show and the companion send each other; the other half is in companion/src. */

@Serializable
internal data class PcPlayback(
    val available: Boolean = false,
    /** Player name from the companion, e.g. "Spotify" or "Chrome". */
    val source: String = "",
    val title: String = "",
    val artist: String = "",
    val playing: Boolean = false,
    val canToggle: Boolean = false,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    /** Changes with the track; artwork is refetched only when it does. Blank means no artwork. */
    val artId: String = "",
    /** Whether the PC's speakers are muted; null when it has none or the companion is older. */
    val muted: Boolean? = null,
    /** How far into the track it is, and its length; null when the player doesn't say. */
    val positionMs: Long? = null,
    val durationMs: Long? = null,
    /** The music card is turned off in the companion's Buttons tab. */
    val hideCard: Boolean = false,
)

/** A custom button provisioned in the companion. The Show never sees what it does, only its caption. */
@Serializable
internal data class PcButton(
    val id: String,
    val label: String,
    val color: String = "",
    val caption: String = "",
    /** Hash of the button's picture; changes when the picture does. Null when it has none. */
    val image: String? = null,
    /** For toggles such as the PC microphone: true while it is muted. Null for ordinary buttons. */
    val active: Boolean? = null,
    /** Half as wide as the others. */
    val half: Boolean = false,
)

/** A game installed on the PC. */
@Serializable
internal data class PcGame(val id: String, val name: String, val store: String = "", val cover: Boolean = false)

/** [ready] is false while the PC is still looking. */
@Serializable
internal data class PcGames(val ready: Boolean = false, val games: List<PcGame> = emptyList())

/** Home Assistant's one-time code from its sign-in page, and the address that page was opened for. */
@Serializable
internal data class HaCode(val code: String, val clientId: String, val baseUrl: String = "")

/** What the Show posts to the companion: its editable settings, and how the last edits went. */
@Serializable
internal data class SettingsReport(
    val fields: List<RemoteField>,
    val applied: Long = 0,
    val error: String? = null,
    val status: ShowStatus? = null,
    /** What the Home page can show, once after the companion asks. */
    val haEntities: HaEntities? = null,
)

@Serializable
internal data class HaEntities(val request: Long, val devices: List<HomeEntity> = emptyList(), val error: String? = null)

/** Edits waiting in the companion; id 0 means none. */
/** A touch on the PC's screen: tap, hold or scroll, at [x] and [y] from 0 to 1. */
@Serializable
internal data class ScreenTouch(val x: Float, val y: Float, val action: String, val lines: Int = 0)

@Serializable
internal data class SettingsEdits(
    val id: Long = 0,
    val edits: Map<String, String> = emptyMap(),
    /** Mute mode as asked for on the PC; null when it asked for nothing. */
    val mute: Boolean? = null,
    /** An alarm type (AlarmType name) to test once, or STOP to end a held test; null when none. */
    val testAlarm: String? = null,
    /** Unsaved volume and sound to test with; null uses the saved ones. */
    val testVolume: Int? = null,
    val testSound: String? = null,
    /** Play the PC's sound here; see [PcAudio]. */
    val audio: Boolean = false,
    /** Someone signed in to Home Assistant on the PC, for this Show. */
    val haSignIn: HaCode? = null,
    /** The companion wants to list what the Home page can show. */
    val haEntities: Long? = null,
    /** The PC's network cards, kept for [wakePc]. */
    val macs: List<String> = emptyList(),
    /** Hash of the picture for behind the clock, fetched on its own when it changes. */
    val wallpaper: String? = null,
    /** The PC offers one of its screens; see [MonitorPage]. */
    val screen: Boolean = false,
    /** Its picture is kept ready on the other pages too. */
    val screenKeep: Boolean = false,
)

@Serializable
internal data class WheelSeat(val id: String, val name: String = "", val here: Boolean = false, val online: Boolean = false)

@Serializable
internal data class WheelSlice(val id: String, val name: String)

@Serializable
internal data class WheelRound(
    /** Changes each time the round moves on. */
    val n: String,
    val ageMs: Long = 0,
    val players: List<String> = emptyList(),
    val spinner: String = "",
    val canSpin: Boolean = false,
    /** The slice it lands on, decided the moment someone spins, and how far across it. */
    val pick: Int? = null,
    val land: Float = .5f,
    val votes: Map<String, Boolean> = emptyMap(),
    val voteMs: Long = 45_000,
    val outcome: Boolean? = null,
    val decidedMs: Long = 0,
    /** "installed" on this Show's PC, "store" when only its Steam page can be opened, or "". */
    val launch: String = "",
)

/** The game wheel as the companion last described it. [round] is null between games. */
@Serializable
internal data class WheelView(
    val me: String,
    val group: Boolean = false,
    val people: List<WheelSeat> = emptyList(),
    val slices: List<WheelSlice> = emptyList(),
    val round: WheelRound? = null,
) {
    val myName get() = people.firstOrNull { it.id == me }?.name.orEmpty()
}

@Serializable
internal data class NightGuest(val id: String, val name: String = "", val answer: Boolean? = null)

@Serializable
internal data class Night(
    /** Another one for each proposal. */
    val id: String,
    /** Milliseconds since 1970. */
    val at: Long,
    /** Who proposed it. */
    val by: String = "",
    /** "asked" until everyone has answered, "on" once all said yes, "off" when someone can't. */
    val state: String = "asked",
)

/** The game night the group plans. [people] are those asked, or the whole group while there is none. */
@Serializable
internal data class NightView(val me: String, val people: List<NightGuest> = emptyList(), val night: Night? = null)

/** One message. What is written by hand or by key is in the picture; [text] is for this Show to write. */
@Serializable
internal data class ChatMessage(
    val id: String, val from: String = "", val name: String = "", val colour: Int = 0, val at: Long = 0,
    /** In base64. */
    val png: String = "", val text: String = "",
)

/** The messages that arrived since [rev] was last something else. */
@Serializable
internal data class NerdoChatView(
    val rev: Long = 0, val me: String = "", val group: Boolean = false, val people: List<WheelSeat> = emptyList(), val messages: List<ChatMessage> = emptyList(),
)
