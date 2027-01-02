package com.homedeck.pet

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.wheel.BigButton
import com.homedeck.wheel.Cream
import com.homedeck.wheel.Display
import com.homedeck.wheel.NameField
import com.homedeck.wheel.Quiet
import com.homedeck.wheel.Stage
import com.homedeck.wheel.Units
import com.homedeck.wheel.WheelInk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin

private val Plain = Color(0xFF4A4260)
private val Rose = Color(0xFFFF8FAB)
/** How far, in the room's pixels, and how long a finger rubs for another stroke. */
private const val RUB = 12f
private const val RUB_MS = 1_300L
/** How long it makes noises by itself after someone came or did something. */
private const val CHATTY_MS = 60_000L
private const val TICK_MS = 100L

private fun Pixels.image(): ImageBitmap = Bitmap.createBitmap(at, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()

/** Square pixels, [k] screen pixels wide, with the picture's corner at pixel [x], [y]. */
private fun DrawScope.pixels(image: ImageBitmap, k: Float, x: Float = 0f, y: Float = 0f) = drawImage(
    image, dstOffset = IntOffset((x * k).toInt(), (y * k).toInt()), dstSize = IntSize((image.width * k).toInt(), (image.height * k).toInt()), filterQuality = FilterQuality.None,
)

/** A dog or cat of your own: pick one, name it, and keep it fed, loved and rested. */
@Composable
internal fun PetPage(file: File, onPage: () -> Boolean, silent: () -> Boolean) {
    var pet by remember { mutableStateOf<Pet?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(file) {
        pet = withContext(Dispatchers.IO) { runCatching { petFrom(file.readText()) }.getOrNull() }
        loaded = true
        snapshotFlow { pet }.collect { now ->
            if (now != null) withContext(Dispatchers.IO) {
                // Whole or not at all: a Show unplugged while writing keeps the pet it had.
                runCatching { File(file.path + ".new").run { writeText(now.saved()); renameTo(file) } }
            }
        }
    }
    val rest = remember { FocusRequester() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Stage).testTag("pet")) {
        // Focus rests here when the name field goes. Left to itself it finds a button on the next page, and the pager follows it.
        Box(Modifier.focusRequester(rest).focusTarget())
        val density = LocalDensity.current
        val units = remember(maxHeight, density) { Units(maxHeight / 480, density) }
        if (!loaded) return@BoxWithConstraints
        val mine = pet
        var picking by remember { mutableStateOf(false) }
        var furnishing by remember { mutableStateOf(false) }
        var dressing by remember { mutableStateOf(false) }
        var chosen by remember { mutableStateOf<Breed?>(null) }
        val breed = chosen
        when {
            breed != null -> Naming(breed, mine?.name.orEmpty(), units, onBack = { rest.requestFocus(); chosen = null }) { name ->
                rest.requestFocus()
                val now = System.currentTimeMillis()
                pet = mine?.now(now)?.copy(name = name, breed = breed) ?: Pet(name, breed, at = now)
                chosen = null
                picking = false
            }
            mine == null || picking -> Picker(units, onClose = { picking = false }.takeIf { mine != null }) { chosen = it }
            furnishing -> Furniture(mine, units, onClose = { furnishing = false }) { pet = it }
            dressing -> Wardrobe(mine, units, onClose = { dressing = false }) { pet = it }
            else -> Home(mine, units, onPage, silent, onSwap = { picking = true }, onFurnish = { furnishing = true }, onDress = { dressing = true }) { pet = it }
        }
    }
}

@Composable
private fun Round(units: Units, label: String, onClick: () -> Unit) = with(units) {
    Box(Modifier.size(52.u).clip(CircleShape).background(Color.White.copy(alpha = .1f)).clickable(role = Role.Button, onClick = onClick), Alignment.Center) {
        Icon(Icons.Filled.Close, label, Modifier.size(28.u), tint = Cream)
    }
}

private class Choice(val label: String, val on: Boolean, val picture: () -> Pixels, val pick: () -> Unit)

/** A page of pictures to pick from, with a button for each of [tabs]. */
@Composable
private fun Chooser(title: String, tabs: List<Pair<String, List<Choice>>>, units: Units, onClose: (() -> Unit)?) = with(units) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(start = 32.u, end = 32.u, top = 20.u, bottom = 26.u), Arrangement.spacedBy(14.u)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.u), Alignment.CenterVertically) {
            if (onClose != null) Round(units, "Close", onClose)
            Text(title, Modifier.weight(1f), color = Cream, fontSize = 38.t, fontWeight = FontWeight.Bold, fontFamily = Display, maxLines = 1)
            tabs.forEachIndexed { i, (name, _) -> BigButton(name, if (i == tab) Cream else Plain, units, Modifier.width(128.u), height = 60, ink = if (i == tab) WheelInk else Cream) { tab = i } }
        }
        val choices = tabs[tab].second
        for (row in choices.chunked((choices.size + 1) / 2)) Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(12.u)) {
            for (choice in row) key(tabs[tab].first, choice.label) {
                val picture = remember { choice.picture().trimmed().image() }
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(24.u)).background(if (choice.on) Plain else Color.White.copy(alpha = .08f))
                        .clickable(role = Role.Button, onClickLabel = "Pick", onClick = choice.pick).semantics { selected = choice.on }.padding(4.u),
                    Arrangement.spacedBy(3.u), Alignment.CenterHorizontally,
                ) {
                    Canvas(Modifier.fillMaxWidth().weight(1f)) {
                        // Whole screen pixels for each of the picture's, or some would come out wider than others.
                        val k = minOf(size.width / picture.width, size.height / picture.height, 4 * 1.u.toPx()).toInt().coerceAtLeast(1).toFloat()
                        pixels(picture, k, (size.width / k - picture.width) / 2, (size.height / k - picture.height) / 2)
                    }
                    Text(choice.label, color = Cream, fontSize = 22.t, lineHeight = 26.t, fontFamily = Display, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Picker(units: Units, onClose: (() -> Unit)?, onPick: (Breed) -> Unit) {
    fun tab(name: String, cats: Boolean) = name to Breed.entries.filter { it.cat == cats }.map { breed -> Choice(breed.label, false, { drawn(breed, Pose.SIT) }) { onPick(breed) } }
    Chooser("Who's coming home?", listOf(tab("Dogs", false), tab("Cats", true)), units, onClose)
}

/** Everything goes in at once, so what is picked can be seen by closing this. */
@Composable
private fun Furniture(pet: Pet, units: Units, onClose: () -> Unit, onPet: (Pet) -> Unit) = Chooser("Make it cosy", listOf(
    "Beds" to Bed.entries.map { bed -> Choice(bed.label, bed == pet.bed, { bedBack(bed).apply { put(bedFront(bed)) } }) { onPet(pet.copy(bed = bed)) } },
    "Rugs" to Rug.entries.map { rug -> Choice(rug.label, rug == pet.rug, { rug(rug) }) { onPet(pet.copy(rug = rug)) } },
    "Extras" to Extra.entries.map { extra -> Choice(extra.label, extra == pet.extra, { extra(extra) }) { onPet(pet.copy(extra = extra)) } },
), units, onClose)

@Composable
private fun Wardrobe(pet: Pet, units: Units, onClose: () -> Unit, onPet: (Pet) -> Unit) = Chooser("Dress up ${pet.name}", listOf(
    "Hats" to Hat.entries.map { hat -> Choice(hat.label, hat == pet.hat, { drawn(pet.breed, Pose.SIT, hat = hat, neck = pet.neck).trimmed(42) }) { onPet(pet.copy(hat = hat)) } },
    "Neck" to Neck.entries.map { neck -> Choice(neck.label, neck == pet.neck, { drawn(pet.breed, Pose.SIT, neck = neck) }) { onPet(pet.copy(neck = neck)) } },
), units, onClose)

@Composable
private fun Naming(breed: Breed, current: String, units: Units, onBack: () -> Unit, onDone: (String) -> Unit) = with(units) {
    Box(Modifier.fillMaxSize()) {
        // High on the page, clear of the keyboard.
        val portrait = remember(breed) { drawn(breed, Pose.SIT, Eyes.HAPPY).trimmed().image() }
        Canvas(Modifier.offset(200.u, 10.u).size(200.u, 176.u)) { pixels(portrait, size.height / 44) }
        Box(Modifier.padding(20.u)) { Round(units, "Back", onBack) }
        Box(Modifier.offset(x = 564.u).width(364.u)) { NameField(current, units, "Name your ${if (breed.cat) "cat" else "dog"}", "Its name", "Welcome home", NAME_LENGTH, onDone) }
    }
}

@Composable
private fun Home(pet: Pet, units: Units, onPage: () -> Boolean, silent: () -> Boolean, onSwap: () -> Unit, onFurnish: () -> Unit, onDress: () -> Unit, onPet: (Pet) -> Unit) = with(units) {
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    val latest by rememberUpdatedState(pet)
    val scene = remember { PetScene() }
    val scope = rememberCoroutineScope()
    val sounds = remember { PetSounds() }
    DisposableEffect(Unit) { onDispose { sounds.release() } }
    fun sound(play: PetSounds.() -> Unit) { if (!silent()) scope.launch(Dispatchers.Default) { sounds.play() } }
    fun say(choices: List<Noise>) { if (choices.isNotEmpty()) latest.breed.let { breed -> sound { say(choices, breed) } } }
    // Just come home, or just dressed up.
    LaunchedEffect(Unit) { if (System.currentTimeMillis() - pet.at in 0..1_000) say(hello(pet.breed)) }

    // Ten steps a second, and only while the page is looked at. Read while drawing; the words change once a second.
    val step = remember { mutableIntStateOf(0) }
    val seconds = remember { mutableLongStateOf(System.currentTimeMillis()) }
    var light by remember { mutableStateOf(lightAt(LocalTime.now().hour)) }
    LaunchedEffect(lifecycle) {
        snapshotFlow(onPage).collectLatest { on ->
            if (on) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val came = System.currentTimeMillis()
                while (true) {
                    val ms = System.currentTimeMillis()
                    if (step.intValue % 10 == 0) { seconds.longValue = ms; light = lightAt(LocalTime.now().hour) }
                    val before = scene.doing
                    scene.tick(SystemClock.elapsedRealtime(), latest.asleep(ms, light == Light.NIGHT), latest.breed)
                    if (scene.doing != before) say(when {
                        scene.doing == Doing.EAT -> noises(Doing.EAT, latest.breed)
                        scene.doing == Doing.HAPPY -> if (before == Doing.EAT) rubbed(latest.breed) else hello(latest.breed)
                        // Left open on a desk, it soon keeps itself to itself.
                        ms - maxOf(came, latest.at) > CHATTY_MS -> emptyList()
                        scene.doing == Doing.SIT && latest.now(ms).food < .25f -> begging(latest.breed)
                        else -> noises(scene.doing, latest.breed)
                    })
                    step.intValue++
                    delay(TICK_MS)
                }
            }
        }
    }

    val night = light == Light.NIGHT
    val ms = seconds.longValue.coerceAtLeast(pet.at)
    val now = pet.now(ms)
    val asleep = pet.asleep(ms, night)
    var note by remember { mutableStateOf("") }
    LaunchedEffect(note) { if (note.isNotEmpty()) { delay(2_500); note = "" } }

    fun feed() {
        val at = System.currentTimeMillis()
        when {
            scene.foodOut -> {}
            latest.full(at) -> { note = "Full to the ears!"; onPet(latest.woken(at)) }
            else -> { onPet(latest.fed(at)); scene.feed(latest.breed, SystemClock.elapsedRealtime()); say(hello(latest.breed)) }
        }
    }
    fun stroke(rubbing: Boolean = false) {
        onPet(latest.petted(System.currentTimeMillis()))
        scene.pet(SystemClock.elapsedRealtime())
        say(if (rubbing) rubbed(latest.breed) else stroked(latest.breed))
    }
    fun play() {
        if (scene.ballX != null) return
        onPet(latest.petted(System.currentTimeMillis()))
        scene.play(SystemClock.elapsedRealtime())
        sound { boing() }
        say(chasing(latest.breed))
    }

    Box(Modifier.fillMaxSize()) {
        Room(pet, scene, { step.intValue }, light, hungry = now.food < .25f && !asleep,
            Modifier.offset(24.u, 30.u).size((ROOM_W * 5).u, (ROOM_H * 5).u).clip(RoundedCornerShape(36.u))
                .pointerInput(scene) {
                    // Only on the animal, and then the page stays put. The rest of the room still swipes.
                    awaitEachGesture {
                        val k = size.width / ROOM_W.toFloat()
                        val down = awaitFirstDown()
                        if (!scene.touched(down.position.x / k, down.position.y / k, latest.bed)) return@awaitEachGesture
                        down.consume()
                        stroke()
                        var last = down.uptimeMillis
                        var rubbed = 0f
                        drag(down.id) {
                            rubbed += it.positionChange().getDistance() / k
                            it.consume()
                            if (rubbed > RUB && it.uptimeMillis - last > RUB_MS) { stroke(rubbing = true); last = it.uptimeMillis; rubbed = 0f }
                        }
                    }
                }
                .semantics { contentDescription = "${pet.name}, a ${pet.breed.label}"; role = Role.Button; onClick("Stroke") { stroke(); true } })
        Column(Modifier.offset(x = 592.u).width(344.u).fillMaxHeight(), Arrangement.spacedBy(10.u, Alignment.CenterVertically)) {
            Text(pet.name, color = Cream, fontSize = if (pet.name.length > 9) 42.t else 54.t, lineHeight = 56.t, fontWeight = FontWeight.Bold, fontFamily = Display, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(note.ifEmpty { pet.mood(ms, night) }, color = Quiet, fontSize = 20.t, lineHeight = 26.t, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Meter("Food", now.food, if (pet.breed.cat) 0xFF8CC4FF else 0xFFFFC46B, units) { c -> if (pet.breed.cat) fish(c) else Pixels(8, 5).also { bone(it, 0, 0, c) } }
            Meter("Love", now.love, 0xFFFF7D9C, units) { heart(it) }
            Spacer(Modifier.height(2.u))
            Row(horizontalArrangement = Arrangement.spacedBy(12.u)) {
                BigButton("Feed", Cream, units, Modifier.weight(1f), height = 80) { feed() }
                BigButton("Play", Rose, units, Modifier.weight(1f), height = 80) { play() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.u)) {
                BigButton(if (asleep) "Wake" else "Bed", Plain, units, Modifier.weight(1f), height = 64, ink = Cream) {
                    val at = System.currentTimeMillis()
                    onPet(if (asleep) latest.woken(at) else latest.tuckedIn(at))
                    seconds.longValue = at
                }
                BigButton("Room", Plain, units, Modifier.weight(1f), height = 64, ink = Cream, onClick = onFurnish)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.u)) {
                BigButton("Outfit", Plain, units, Modifier.weight(1f), height = 64, ink = Cream, onClick = onDress)
                BigButton("Swap", Plain, units, Modifier.weight(1f), height = 64, ink = Cream, onClick = onSwap)
            }
        }
    }
}

/** Five little pictures, as many lit as it has. */
@Composable
private fun Meter(label: String, value: Float, colour: Long, units: Units, picture: (Long) -> Pixels) = with(units) {
    val lit = remember(colour) { picture(colour).image() }
    val dark = remember(colour) { picture(0xFF38304A).image() }
    val on = ceil(value * 5).toInt()
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "$label $on of 5" }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(84.u), color = Cream, fontSize = 22.t, fontFamily = Display)
        Canvas(Modifier.size(210.u, 26.u)) {
            val k = size.height / 26 * 4
            for (i in 0 until 5) pixels(if (i < on) lit else dark, k, i * 10.5f, (6.5f - lit.height) / 2)
        }
    }
}

@Composable
private fun Room(pet: Pet, scene: PetScene, step: () -> Int, light: Light, hungry: Boolean, modifier: Modifier) {
    val breed = pet.breed
    val back = remember(light, pet.rug, pet.extra, pet.bed) { scenery(light, pet.bed, pet.rug, pet.extra).image() }
    val front = remember(light, pet.bed) { bedFront(pet.bed).lit(light).image() }
    val bowls = remember(light) { listOf(bowl(false).lit(light).image(), bowl(true).lit(light).image()) }
    val heart = remember { heart(0xFFFF6F91).image() }
    val snore = remember { snore().image() }
    val ball = remember(breed) { ball(breed.cat).image() }
    val wish = remember(breed) { (if (breed.cat) fish(0xFF8CC4FF) else Pixels(8, 5).also { bone(it, 0, 0, 0xFFFFC46B) }).image() }
    // Each frame is drawn the first time it is needed, and there are only a few.
    val frames = remember(breed, pet.hat, pet.neck) { HashMap<Int, ImageBitmap>() }
    fun frame(pose: Pose, eyes: Eyes, legs: Int, wag: Int) =
        frames.getOrPut(pose.ordinal * 100 + eyes.ordinal * 10 + legs * 2 + wag) { drawn(breed, pose, eyes, legs, wag, pet.hat, pet.neck).image() }
    Canvas(modifier) {
        val n = step()
        val now = SystemClock.elapsedRealtime()
        val k = size.width / ROOM_W
        val doing = scene.doing
        pixels(back, k)
        val blink = if (n % 37 < 2) Eyes.SHUT else Eyes.OPEN
        val image = when (doing) {
            Doing.SIT -> frame(Pose.SIT, blink, n / 9 % 2, n / 5 % 2)
            Doing.WALK -> frame(Pose.WALK, Eyes.OPEN, n / 2 % 2, n / 2 % 2)
            Doing.EAT -> frame(Pose.EAT, Eyes.SHUT, n / 2 % 2, n / 2 % 2)
            Doing.HAPPY -> frame(Pose.SIT, Eyes.HAPPY, n / 2 % 2, n / 2 % 2)
            Doing.WASH -> frame(Pose.WASH, if (breed.cat) Eyes.SHUT else Eyes.HAPPY, if (breed.cat) n / 5 % 2 else n % 2, n / 5 % 2)
            Doing.YAWN -> frame(Pose.SIT, Eyes.YAWN, 0, 0)
            Doing.LIE -> frame(Pose.SLEEP, blink, n / 12 % 2, 0)
            Doing.SNIFF -> frame(Pose.EAT, Eyes.OPEN, n / 4 % 2, n / 3 % 2)
            Doing.CHASE -> frame(Pose.WALK, Eyes.HAPPY, n % 2, n % 2)
            Doing.SLEEP -> frame(Pose.SLEEP, Eyes.SHUT, n / 12 % 2, 0)
        }
        if (doing != Doing.SLEEP) pixels(front, k)
        val y = scene.top(pet.bed).toFloat()
        scale(if (scene.left) -1f else 1f, 1f, Offset((scene.x + PET_W / 2f) * k, 0f)) { pixels(image, k, scene.x, y) }
        if (doing == Doing.SLEEP) pixels(front, k)
        pixels(bowls[if (scene.foodOut) 1 else 0], k)

        scene.ballX?.let { to ->
            val t = ((now - scene.thrown) / THROW_MS.toFloat()).coerceIn(0f, 1f)
            // In from the top right, with a bounce.
            val high = if (t < .6f) 1 - (t / .6f) * (t / .6f) else .22f * sin((t - .6f) / .4f * PI.toFloat())
            pixels(ball, k, ROOM_W + (to - 4 - ROOM_W) * t, FLOOR_Y - 9 - high * 50)
        }
        val age = (now - scene.since) / 1_000f
        if (doing == Doing.HAPPY) for (i in 0..2) {
            val t = age - i * .35f
            if (t in 0f..1.3f) pixels(heart, k, scene.x + 10 + i * 15 + 2 * sin(t * 6 + i), y + 8 - t * 16)
        }
        if (doing == Doing.SLEEP) for (i in 0..1) {
            val t = (now / 1_000f + i * 1.5f) % 3
            pixels(snore, k, scene.x + 50 + t * 5, y + 20 - t * 9)
        }
        if (hungry && doing == Doing.SIT && abs(n / 10 % 4) < 2) pixels(wish, k, scene.x + 25, y + 2)
    }
}
