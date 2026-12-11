package com.homedeck.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.homedeck.deck.DeckAction
import com.homedeck.deck.DeckButton
import com.homedeck.deck.splitService
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Format version written to every export. Import accepts only this version until a migration exists. */
const val CONFIG_VERSION = 1

/** Validated settings from a file. [settings] is the base merged with the file's values. */
data class ImportedConfig(val settings: Settings, val deckButtons: List<DeckButton>)

@Serializable
private data class ConfigFile(
    val format: String = "homedeck-config",
    val version: Int,
    val settings: SettingsDto = SettingsDto(),
    val deckButtons: List<DeckButton> = emptyList(),
)

/**
 * Exported settings. Only fields listed here leave the device: no LibreLinkUp credentials or
 * patient ID, no Home Assistant token, no glucose thresholds or alarm settings, no onboarding flag.
 * Defaults come from [Settings], so a file that omits a field keeps the default.
 */
@Serializable
private data class SettingsDto(
    val units: String = Settings().units.name,
    val haBaseUrl: String = Settings().haBaseUrl,
    val alarmPhoneBluetooth: String = Settings().alarmPhoneBluetooth,
    val alarmPhoneCheckMinutes: Int = Settings().alarmPhoneCheckMinutes,
    val clock24h: Boolean = Settings().clock24h,
    val clockShowSeconds: Boolean = Settings().clockShowSeconds,
    val clockLeadingZero: Boolean = Settings().clockLeadingZero,
    val clockFont: String = Settings().clockFont.name,
    val clockBold: Boolean = Settings().clockBold,
    val clockBackdrop: String = Settings().clockBackdrop.name,
    val clockColorRgb: Int? = null,
    val clockShowGlucose: Boolean = Settings().clockShowGlucose,
    val clockMediaControls: Boolean = Settings().clockMediaControls,
    val showPageIndicators: Boolean = Settings().showPageIndicators,
    val animationsEnabled: Boolean = Settings().animationsEnabled,
    val themeMode: String = Settings().themeMode.name,
    val nightStyle: String = Settings().nightStyle.name,
    val defaultPanel: String = Settings().defaultPanel.name,
    val enabledPanels: List<String> = Panel.entries.map { it.name },
    val panelOrder: List<String> = Settings().panelOrder.map { it.name },
    val startOnLastPanel: Boolean = Settings().startOnLastPanel,
    val autoReturnMinutes: Int = Settings().autoReturnMinutes,
    val nightDimStartHour: Int = Settings().nightDimStartHour,
    val nightDimEndHour: Int = Settings().nightDimEndHour,
    val nightBrightness: Int = Settings().nightBrightness,
    val dayBrightnessPercent: Int = Settings().dayBrightnessPercent,
    val alarmBrightnessPercent: Int = Settings().alarmBrightnessPercent,
    val inactivityDimMinutes: Int = Settings().inactivityDimMinutes,
    val screenTimeoutMinutes: Int = Settings().screenTimeoutMinutes,
    val blankDuringQuietHours: Boolean = Settings().blankDuringQuietHours,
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
        settings = SettingsDto(
            units = settings.units.name,
            haBaseUrl = settings.haBaseUrl,
            alarmPhoneBluetooth = settings.alarmPhoneBluetooth,
            alarmPhoneCheckMinutes = settings.alarmPhoneCheckMinutes,
            clock24h = settings.clock24h,
            clockShowSeconds = settings.clockShowSeconds,
            clockLeadingZero = settings.clockLeadingZero,
            clockFont = settings.clockFont.name,
            clockBold = settings.clockBold,
            clockBackdrop = settings.clockBackdrop.name,
            clockColorRgb = settings.clockColorRgb,
            clockShowGlucose = settings.clockShowGlucose,
            clockMediaControls = settings.clockMediaControls,
            showPageIndicators = settings.showPageIndicators,
            animationsEnabled = settings.animationsEnabled,
            themeMode = settings.themeMode.name,
            nightStyle = settings.nightStyle.name,
            defaultPanel = settings.defaultPanel.name,
            enabledPanels = settings.enabledPanels.map { it.name },
            panelOrder = settings.panelOrder.map { it.name },
            startOnLastPanel = settings.startOnLastPanel,
            autoReturnMinutes = settings.autoReturnMinutes,
            nightDimStartHour = settings.nightDimStartHour,
            nightDimEndHour = settings.nightDimEndHour,
            nightBrightness = settings.nightBrightness,
            dayBrightnessPercent = settings.dayBrightnessPercent,
            alarmBrightnessPercent = settings.alarmBrightnessPercent,
            inactivityDimMinutes = settings.inactivityDimMinutes,
            screenTimeoutMinutes = settings.screenTimeoutMinutes,
            blankDuringQuietHours = settings.blankDuringQuietHours,
        ),
        // HTTP header values are often secrets (Authorization, API keys). Export keeps the URL and drops headers.
        deckButtons = buttons.map { b ->
            val action = b.action
            if (action is DeckAction.Http) b.copy(action = action.copy(headers = emptyMap())) else b
        },
    )
    return json.encodeToString(ConfigFile.serializer(), file)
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
        val s = file.settings
        val merged = current.copy(
            units = parseEnum(s.units, "units"),
            haBaseUrl = s.haBaseUrl.trim(),
            alarmPhoneBluetooth = s.alarmPhoneBluetooth.trim(),
            alarmPhoneCheckMinutes = s.alarmPhoneCheckMinutes,
            clock24h = s.clock24h,
            clockShowSeconds = s.clockShowSeconds,
            clockLeadingZero = s.clockLeadingZero,
            clockFont = parseEnum(s.clockFont, "clock font"),
            clockBold = s.clockBold,
            clockBackdrop = parseEnum(s.clockBackdrop, "clock backdrop"),
            clockColorRgb = s.clockColorRgb,
            clockShowGlucose = s.clockShowGlucose,
            clockMediaControls = s.clockMediaControls,
            showPageIndicators = s.showPageIndicators,
            animationsEnabled = s.animationsEnabled,
            themeMode = parseEnum(s.themeMode, "theme"),
            nightStyle = parseEnum(s.nightStyle, "night style"),
            defaultPanel = parseEnum(s.defaultPanel, "default panel"),
            enabledPanels = s.enabledPanels.map { parseEnum<Panel>(it, "panel") }.toSet(),
            panelOrder = s.panelOrder.map { parseEnum<Panel>(it, "panel") },
            startOnLastPanel = s.startOnLastPanel,
            autoReturnMinutes = s.autoReturnMinutes,
            nightDimStartHour = s.nightDimStartHour,
            nightDimEndHour = s.nightDimEndHour,
            nightBrightness = s.nightBrightness,
            dayBrightnessPercent = s.dayBrightnessPercent,
            alarmBrightnessPercent = s.alarmBrightnessPercent,
            inactivityDimMinutes = s.inactivityDimMinutes,
            screenTimeoutMinutes = s.screenTimeoutMinutes,
            blankDuringQuietHours = s.blankDuringQuietHours,
        )
        merged.validationError()?.let { throw IllegalArgumentException(it) }
        validateButtons(file.deckButtons)
        ImportedConfig(merged, file.deckButtons)
    }
}

private inline fun <reified E : Enum<E>> parseEnum(raw: String, field: String): E =
    enumValues<E>().firstOrNull { it.name == raw } ?: throw IllegalArgumentException("Unknown $field: $raw")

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
