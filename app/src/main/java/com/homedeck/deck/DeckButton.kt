package com.homedeck.deck

import android.content.Context
import com.homedeck.settings.homeDeckStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * One Stream Deck-style button. [service] is "domain.service", e.g. "light.toggle".
 *
 * [action] is the typed action. When null (buttons saved before the typed model), the button
 * means an HA service call built from [entityId], [service] and [data]; see [resolvedAction].
 */
@Serializable
data class DeckButton(
    val id: String,
    val label: String,
    val icon: String = "",
    val entityId: String,
    val service: String,
    val data: JsonObject? = null,
    val action: DeckAction? = null,
    /** Ask the user before running (sensitive or destructive actions). */
    val confirm: Boolean = false,
    /** Tile background as "#RRGGBB". Empty means the theme colour. Old saved buttons decode to "". */
    val color: String = "",
) {
    val resolvedAction: DeckAction
        get() = action ?: DeckAction.HaService(entityId, service, data)
}

/** Splits "light.toggle" into ("light", "toggle"). Throws IllegalArgumentException if malformed. */
fun splitService(service: String): Pair<String, String> {
    val parts = service.split('.')
    require(parts.size == 2 && parts.all { it.isNotBlank() }) { "Service must be domain.service" }
    return parts[0] to parts[1]
}

/** Persists the deck as one JSON list in DataStore. */
class DeckRepository(context: Context) {
    private val store = context.applicationContext.homeDeckStore

    val buttons: Flow<List<DeckButton>> = store.data.map { p ->
        p[KEY]?.let { runCatching { json.decodeFromString(ListSerializer(DeckButton.serializer()), it) }.getOrNull() } ?: emptyList()
    }

    suspend fun save(buttons: List<DeckButton>) {
        store.edit { it[KEY] = json.encodeToString(ListSerializer(DeckButton.serializer()), buttons) }
    }

    private companion object {
        val KEY = stringPreferencesKey("deck_buttons_json")
        val json = Json { ignoreUnknownKeys = true }
    }
}
