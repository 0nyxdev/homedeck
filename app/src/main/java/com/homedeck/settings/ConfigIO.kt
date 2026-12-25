package com.homedeck.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.deck.DeckAction
import com.homedeck.deck.DeckButton
import com.homedeck.deck.splitService
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Format version written to every export. Import accepts only this version until a migration exists. */
const val CONFIG_VERSION = 1

/** Validated settings from a file. [settings] is the base merged with the file's values. */
data class ImportedConfig(val settings: Settings, val deckButtons: List<DeckButton>)

@Serializable
private data class ConfigFile(
    val format: String = "homedeck-config",
    val version: Int,
    /** Typed values keyed like [Settings]; see [exportSettings]. */
    val settings: JsonObject = JsonObject(emptyMap()),
    val deckButtons: List<DeckButton> = emptyList(),
)

private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
}

/** Versioned JSON for [settings] and [buttons]. Never contains credentials or tokens. */
fun exportJson(settings: Settings, buttons: List<DeckButton>): String {
    val file = ConfigFile(
        version = CONFIG_VERSION,
        settings = exportSettings(settings),
        // HTTP header values are often secrets (Authorization, API keys). Export keeps the URL and drops headers.
        deckButtons = buttons.map { b ->
            val action = b.action
            if (action is DeckAction.Http) b.copy(action = action.copy(headers = emptyMap())) else b
        },
    )
    return json.encodeToString(ConfigFile.serializer(), file)
}

/**
 * Puts back the headers [exportJson] left out, for a config that was exported, edited and sent back.
 * Only where the button still calls the same address: they may hold secrets meant for that server.
 */
internal fun List<DeckButton>.withHeadersFrom(stored: List<DeckButton>): List<DeckButton> = map { b ->
    val action = b.action as? DeckAction.Http ?: return@map b
    val old = stored.firstOrNull { it.id == b.id }?.action as? DeckAction.Http
    if (action.headers.isEmpty() && old?.url == action.url) b.copy(action = action.copy(headers = old.headers)) else b
}

private val notAConfig = IllegalArgumentException("Not a valid HomeDeck configuration file")

/**
 * Parses and validates [text]. Returns a failure with a user-facing message and never touches
 * [current]; the caller saves [ImportedConfig] only on success.
 */
fun importJson(text: String, current: Settings = Settings()): Result<ImportedConfig> {
    val file = try {
        json.decodeFromString(ConfigFile.serializer(), text)
    } catch (e: SerializationException) {
        return Result.failure(notAConfig)
    } catch (e: IllegalArgumentException) {
        return Result.failure(notAConfig)
    }
    return runCatching {
        require(file.version == CONFIG_VERSION) {
            if (file.version > CONFIG_VERSION) "Config version ${file.version} is newer than this app supports"
            else "Unsupported config version ${file.version}"
        }
        // ponytail: no migrations until version 2 exists; add a when(file.version) here when it does.
        val merged = importSettings(current, file.settings).getOrThrow()
        validateButtons(file.deckButtons)
        ImportedConfig(merged, file.deckButtons)
    }
}

private fun validateButtons(buttons: List<DeckButton>) {
    require(buttons.size <= 200) { "Too many deck buttons (max 200)" }
    val ids = buttons.map { it.id }
    require(ids.all { it.isNotBlank() } && ids.toSet().size == ids.size) {
        "Deck button IDs must be unique and non-blank"
    }
    buttons.forEach { b ->
        when (val a = b.resolvedAction) {
            is DeckAction.HaService -> {
                require(a.entityId.isNotBlank()) { "Deck button '${b.label}' has no entity" }
                splitService(a.service)
            }
            is DeckAction.Http -> require(a.url.startsWith("http://", true) || a.url.startsWith("https://", true)) {
                "Deck button '${b.label}' URL must start with http:// or https://"
            }
            else -> Unit
        }
    }
}

/**
 * Export and Import buttons backed by the Storage Access Framework. The caller supplies the
 * current state and saves the result of [onImport]; [onMessage] shows success or failure text.
 */
@Composable
fun ConfigIOSection(
    settings: Settings,
    deckButtons: List<DeckButton>,
    onImport: (ImportedConfig) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching { writeText(context, uri, exportJson(settings, deckButtons)) }
                .onSuccess { onMessage("Configuration exported") }
                .onFailure { onMessage("Export failed: ${it.message ?: "unknown error"}") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching { readText(context, uri) }
                .fold(onSuccess = { importJson(it, settings) }, onFailure = { Result.failure(it) })
                .onSuccess(onImport)
                .onFailure { onMessage("Import rejected: ${it.message}") }
        }
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = { exportLauncher.launch("homedeck-config.json") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Export", fontSize = 16.sp) }
        OutlinedButton(
            onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Import", fontSize = 16.sp) }
    }
}

private fun writeText(context: Context, uri: Uri, text: String) {
    val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("cannot open file for writing")
    out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
}

private fun readText(context: Context, uri: Uri): String {
    val input = context.contentResolver.openInputStream(uri) ?: error("cannot open file")
    return input.use { it.readBytes().toString(Charsets.UTF_8) }
}
