package com.homedeck.deck

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** What a deck button does when pressed. Serialised with a "type" discriminator. */
@Serializable
sealed interface DeckAction {
    /** Calls "domain.service" with entity_id plus [data]. Also covers scenes and scripts. */
    @Serializable @SerialName("ha_service")
    data class HaService(val entityId: String, val service: String, val data: JsonObject? = null) : DeckAction

    /** Reads the entity state, then calls turn_on or turn_off for its domain. */
    @Serializable @SerialName("ha_toggle")
    data class HaToggle(val entityId: String) : DeckAction

    @Serializable @SerialName("http")
    data class Http(
        val url: String,
        val method: HttpMethod = HttpMethod.GET,
        val headers: Map<String, String> = emptyMap(),
        val body: String? = null,
        val timeoutSeconds: Int = 5,
        /** Exact status expected; null accepts any 2xx. */
        val expectStatus: Int? = null,
    ) : DeckAction {
        // Header values may be secrets: keep them out of logs and diagnostics.
        override fun toString() =
            "Http(url=$url, method=$method, headers=${headers.keys}, timeoutSeconds=$timeoutSeconds, expectStatus=$expectStatus)"
    }

    /** POST to a webhook URL with an optional body. Never retried. */
    @Serializable @SerialName("webhook")
    data class Webhook(val url: String, val body: String? = null) : DeckAction

    @Serializable @SerialName("wake_on_lan")
    data class WakeOnLan(val mac: String, val name: String = "", val broadcast: String = "255.255.255.255", val port: Int = 9) : DeckAction

    // Device-local actions. ActionRunner hands these to its `local` handler (the UI owns Android APIs).
    @Serializable @SerialName("launch_app")
    data class LaunchApp(val packageName: String) : DeckAction

    @Serializable @SerialName("open_url")
    data class OpenUrl(val url: String) : DeckAction

    @Serializable @SerialName("brightness")
    data class Brightness(val percent: Int) : DeckAction

    @Serializable @SerialName("media_volume")
    data class MediaVolume(val percent: Int) : DeckAction

    @Serializable @SerialName("night_mode")
    data class NightMode(val enabled: Boolean) : DeckAction

    @Serializable @SerialName("open_panel")
    data class OpenPanel(val panel: String) : DeckAction

    @Serializable @SerialName("open_page")
    data class OpenPage(val page: Int) : DeckAction
}

@Serializable
enum class HttpMethod { GET, POST, PUT }
