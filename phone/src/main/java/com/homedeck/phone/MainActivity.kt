package com.homedeck.phone

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.link.PhoneAsk
import com.homedeck.link.PhoneReply
import com.homedeck.link.RemoteField
import kotlinx.coroutines.launch

private val Colors = darkColorScheme(
    primary = Color(0xFF7FD1DB),
    onPrimary = Color(0xFF00363C),
    primaryContainer = Color(0xFF1F6F78),
    onPrimaryContainer = Color.White,
    secondaryContainer = Color(0xFF1F6F78),
    onSecondaryContainer = Color.White,
    background = Color.Black,
    surface = Color.Black,
    surfaceContainer = Color(0xFF14181A),
    surfaceContainerHigh = Color(0xFF1B2123),
    onSurface = Color(0xFFECEFF0),
    onSurfaceVariant = Color(0xFFA3ADB0),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }
        val model: EchoModel by viewModels()
        setContent { MaterialTheme(Colors) { App(model) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(model: EchoModel) {
    val snackbars = remember { SnackbarHostState() }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var unpairing by remember { mutableStateOf(false) }
    val echo = model.echo
    var adding by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val pairing = adding || echo == null
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(model::sendPicture) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(echo) { if (echo != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.follow(echo) } }
    LaunchedEffect(Unit) { for (m in model.messages) snackbars.showSnackbar(m) }
    val page = SETTINGS_PAGES.firstOrNull { it.name == open && !pairing }
    BackHandler(page != null || (adding && echo != null)) { if (page != null) open = null else adding = false }
    if (unpairing) AlertDialog(
        onDismissRequest = { unpairing = false },
        title = { Text("Unpair ${echo?.name}?") },
        text = { Text("To use it again you need a new code from the Echo Show.") },
        confirmButton = { TextButton(onClick = { unpairing = false; echo?.let(model::forget) }) { Text("Unpair") } },
        dismissButton = { TextButton(onClick = { unpairing = false }) { Text("Cancel") } },
    )
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (pairing) "HomeDeck" else page?.name ?: echo.name) },
                navigationIcon = { if (page != null || (adding && echo != null)) IconButton(onClick = { if (page != null) open = null else adding = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (!pairing && page == null) {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Echo Shows") }
                        DropdownMenu(menu, { menu = false }) {
                            if (model.echos.size > 1) {
                                model.echos.forEach { e ->
                                    DropdownMenuItem({ Text(e.name) }, { menu = false; model.choose(e.show.fingerprint) }, trailingIcon = { if (e == echo) Icon(Icons.Filled.Check, "Chosen") })
                                }
                                HorizontalDivider()
                            }
                            DropdownMenuItem({ Text("Pair another Echo Show") }, { menu = false; adding = true })
                            DropdownMenuItem({ Text("Unpair ${echo.name}") }, { menu = false; unpairing = true })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbars) },
    ) { inside ->
        Column(Modifier.padding(inside).fillMaxSize()) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val reply = model.reply
            // Over every page, not scrolling away, and only while it is known to be true.
            if (!pairing && model.offline == null) reply?.alarm?.let { AlarmNow(it, echo.name, model::ask) }
            Column(Modifier.verticalScroll(remember(open) { ScrollState(0) }).padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
                if (pairing) {
                    Pairing(model.busy) { address, code, name -> model.pair(address, code, name) { adding = false } }
                    return@Column
                }
                val offline = model.offline
                if (offline != null) Offline(offline, model.busy, model::find)
                if (reply == null) {
                    if (offline == null) Text("Connecting to ${echo.name}…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@Column
                }
                val change = rememberChange(reply.fields, model::edit)
                if (page != null) SettingsGroups(placed(page, reply.fields), change, { model.ask(PhoneAsk(testAlarm = it)) }) { pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                else Home(reply, model.pictures, change, model::ask, model::move) { open = it }
            }
        }
    }
}

@Composable
private fun Offline(why: String, busy: Boolean, onFind: () -> Unit) = Card {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Text(why)
        TextButton(onClick = onFind, enabled = !busy) { Text("Look for it at another address") }
    }
}

@Composable
private fun Pairing(busy: Boolean, onPair: (String, String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    Text("Pair with your Echo Show", style = MaterialTheme.typography.headlineSmall)
    Text("On the Echo Show, open Settings, Connections, and tap Pair a phone. Then type what it shows.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Address") }, placeholder = { Text("192.168.1.20") },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Code") }, placeholder = { Text("ABCD-EFGH") },
        singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, placeholder = { Text("Bedroom") }, singleLine = true)
    Button(onClick = { onPair(address, code, name) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !busy) { Text(if (busy) "Pairing…" else "Pair") }
}

@Composable
private fun Home(reply: PhoneReply, pictures: Map<String, ImageBitmap>, change: (RemoteField, String) -> Unit, onAsk: (PhoneAsk) -> Unit, onMove: (String, Float?) -> Unit, onOpen: (String) -> Unit) {
    val s = reply.status
    fun field(key: String) = reply.fields.firstOrNull { it.key == key }
    if (reply.pages.isNotEmpty()) Mirror(reply.pages, reply.page, pictures, onMove)
    // The reading is on the glucose page and maybe the clock; here it is for when neither is showing.
    if (glucoseOn(reply.fields) && s.glucose.isNotEmpty()) Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.Bottom) {
        Text("${s.glucose} ${s.trend}", Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(" ${s.unit}", Modifier.alignByBaseline(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    field(reply.brightnessKey)?.takeIf(::slides)?.let { f -> Card { SliderSetting(f, { change(f, it) }) } }
    val theme = field("themeMode")
    val mutes = glucoseOn(reply.fields) || field("muteScreenControl")?.value == "true"
    val dark = s.brightness == 0
    Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) {
        theme?.let { t ->
            val on = t.value == "NIGHT"
            Tile("Night look", if (on) "Until you turn it off" else shownValue(t), Glyph.Moon, on, Modifier.weight(1f)) { change(t, if (on) "AUTO" else "NIGHT") }
        }
        Tile("Screen off", if (dark) "Tap to turn it on" else "On now", Glyph.Power, dark, Modifier.weight(1f)) { onAsk(PhoneAsk(screen = dark)) }
        if (mutes) Tile("Mute", s.mute.ifEmpty { "Off" }, Glyph.Muted, s.muted, Modifier.weight(1f)) { onAsk(PhoneAsk(mute = !s.muted)) }
    }
    AlarmControls(reply, change, onAsk)
    GroupTitle("Settings")
    Card {
        SETTINGS_PAGES.filter { placed(it, reply.fields).isNotEmpty() }.forEachIndexed { i, page ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 72.dp))
            Row(Modifier.fillMaxWidth().clickable { onOpen(page.name) }.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = .14f)), Alignment.Center) {
                    Icon(iconOf(page.name), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text(page.name, style = MaterialTheme.typography.titleMedium)
                    Text(page.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun iconOf(page: String) = when (page) {
    "Screen" -> Glyph.Screen
    "Quiet hours" -> Glyph.Moon
    "Clock" -> Glyph.Clock
    "Pages" -> Glyph.Pages
    "Glucose" -> Glyph.Drop
    "Alarms" -> Icons.Filled.Notifications
    else -> Glyph.Link
}

/** A switch as big as its words. */
@Composable
private fun Tile(name: String, detail: String, icon: ImageVector, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val text = if (on) colors.onPrimary else colors.onSurface
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(if (on) colors.primary else colors.surfaceContainer).toggleable(on, role = Role.Switch) { onClick() }.padding(16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = if (on) text else colors.primary)
        Column {
            Text(name, color = text, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = text.copy(alpha = .7f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun Card(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) { content() }

@Composable
internal fun GroupTitle(text: String) =
    Text(text, Modifier.padding(start = 16.dp, top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
