package com.homedeck.wheel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.homedeck.agenda.CalendarEvent
import com.homedeck.media.Night
import com.homedeck.media.NightView
import com.homedeck.media.WheelSeat
import com.homedeck.media.WheelView
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Plain = Color(0xFF4A4260)
private val DAYS = 0L..13L
private const val STEP = 30
private val LONG_DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

/** Propose a game night, answer one, or see who is coming. [events] is null without a calendar. */
@Composable
internal fun NightPage(state: NightState, events: List<CalendarEvent>?, now: Long, time: (LocalTime) -> String, onClose: () -> Unit) {
    val zone = ZoneId.systemDefault()
    LaunchedEffect(Unit) { state.clearMessage() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Stage).clickable(remember { MutableInteractionSource() }, null) {}.testTag("game-night")) {
        val density = LocalDensity.current
        val units = remember(maxHeight, density) { Units(maxHeight / 480, density) }
        val view = state.view
        val night = view?.night
        var picking by remember(night?.id) { mutableStateOf(night == null) }
        with(units) {
            Column(Modifier.fillMaxSize().padding(horizontal = 32.u, vertical = 22.u), Arrangement.spacedBy(14.u)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.u), Alignment.CenterVertically) {
                    Box(
                        Modifier.size(52.u).clip(CircleShape).background(Color.White.copy(alpha = .1f))
                            .clickable(role = Role.Button) { if (picking && night != null) picking = false else onClose() },
                        Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", Modifier.size(28.u), tint = Cream) }
                    Text(if (picking) "When's game night?" else NIGHT_TITLE, Modifier.weight(1f), color = Cream, fontSize = 40.t, fontFamily = Display, maxLines = 1)
                }
                if (picking || night == null) Picker(state, view, events, now, zone, time, units) { picking = false }
                else Planned(state, view, night, zone, time, units) { state.clearMessage(); picking = true }
            }
        }
    }
}

@Composable
private fun Picker(state: NightState, view: NightView?, events: List<CalendarEvent>?, now: Long, zone: ZoneId, time: (LocalTime) -> String, units: Units, onAsked: () -> Unit) = with(units) {
    val scope = rememberCoroutineScope()
    val today = at(now, zone).toLocalDate()
    var day by remember { mutableStateOf(today) }
    var minutes by remember { mutableIntStateOf(20 * 60) }
    fun startOn(date: java.time.LocalDate) = date.atTime(minutes / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli()
    val shape = RoundedCornerShape(20.u)
    for (week in DAYS.chunked(7)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.u)) {
        for (i in week) {
            val date = today.plusDays(i)
            val on = date == day
            val busy = events?.let { busyAt(it, startOn(date)) } != null
            Column(
                Modifier.weight(1f).height(82.u).clip(shape).background(if (on) Cream else Color.White.copy(alpha = .08f))
                    .clickable(role = Role.Button) { day = date }
                    .semantics(mergeDescendants = true) { contentDescription = date.format(LONG_DAY) + if (busy) ", busy" else ""; selected = on },
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                Text(if (i == 0L) "Today" else date.format(DateTimeFormatter.ofPattern("EEE", Locale.UK)), color = if (on) WheelInk else Quiet, fontSize = 18.t)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.u)) {
                    Text("${date.dayOfMonth}", color = if (on) WheelInk else Cream, fontSize = 32.t, fontFamily = Display)
                    if (busy) Box(Modifier.size(9.u).clip(CircleShape).background(No))
                }
            }
        }
    }
    val start = startOn(day)
    val clash = events?.let { busyAt(it, start) }
    Text(
        when {
            state.message.isNotEmpty() -> state.message
            start <= now -> "That time has passed."
            clash != null -> "You have ${clash.title} at ${time(at(clash.start, zone).toLocalTime())}."
            (view?.people?.size ?: 1) < 2 -> "Invite friends in HomeDeck Companion on your PC, under Game wheel."
            events != null -> "You're free then. It's on once everyone says yes."
            else -> "It's on once everyone says yes."
        },
        color = if (state.message.isNotEmpty() || start <= now || clash != null) No else Quiet, fontSize = 20.t, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.u), Alignment.CenterVertically) {
        BigButton("−", Plain, units, Modifier.width(84.u).semantics { contentDescription = "Earlier" }, 78, Cream) { minutes = (minutes - STEP).coerceAtLeast(0) }
        Text(time(LocalTime.of(minutes / 60, minutes % 60)), Modifier.width(170.u), color = Cream, fontSize = 52.t, fontFamily = Display, textAlign = TextAlign.Center, maxLines = 1)
        BigButton("+", Plain, units, Modifier.width(84.u).semantics { contentDescription = "Later" }, 78, Cream) { minutes = (minutes + STEP).coerceAtMost(24 * 60 - STEP) }
        Spacer(Modifier.width(10.u))
        BigButton("Ask everyone", if (start > now) Yes else Plain, units, Modifier.weight(1f), 78) {
            if (start > now) scope.launch { if (state.propose(start)) onAsked() }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Planned(state: NightState, view: NightView, night: Night, zone: ZoneId, time: (LocalTime) -> String, units: Units, onPick: () -> Unit) = with(units) {
    val scope = rememberCoroutineScope()
    var calling by remember { mutableStateOf(false) }
    fun name(id: String) = view.people.firstOrNull { it.id == id }?.name?.ifEmpty { null } ?: "Someone"
    val mine = view.people.firstOrNull { it.id == view.me }?.answer
    val then = at(night.at, zone)
    Text("${then.format(LONG_DAY)}, ${time(then.toLocalTime())}", color = Cream, fontSize = 46.t, fontFamily = Display, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val out = view.people.filter { it.answer == false }.map { if (it.id == view.me) "You" else name(it.id) }
    val waiting = view.people.filter { it.answer == null }.map { if (it.id == view.me) "you" else name(it.id) }
    Text(
        state.message.ifEmpty {
            when (night.state) {
                "on" -> "It's on! Everyone's in."
                "off" -> "${out.joinToString(" and ")} can't make it. Try another time?"
                else -> "${if (night.by == view.me) "You" else name(night.by)} asked. Waiting for ${waiting.joinToString(", ")}."
            }
        },
        color = if (night.state == "on") Yes else if (night.state == "off") No else Quiet, fontSize = 22.t, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    val seats = remember(view) { WheelView(view.me, people = view.people.map { WheelSeat(it.id, it.name) }) }
    Row(Modifier.fillMaxWidth().height(86.u), Arrangement.spacedBy(16.u)) {
        for (p in view.people.take(12)) androidx.compose.runtime.key(p.id, p.answer) { Player(WheelSeat(p.id, p.name), seats, units, vote = p.answer) }
    }
    Spacer(Modifier.weight(1f))
    fun act(action: String) { scope.launch { state.act(action) } }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.u)) {
        if (mine != true) BigButton("I'm in", Yes, units, Modifier.weight(1f), 78) { act("yes") }
        if (mine != false) BigButton(if (mine == null) "Can't" else "I can't now", if (mine == null) No else Plain, units, Modifier.weight(1f), 78, if (mine == null) WheelInk else Cream) { act("no") }
        BigButton("Another time", Plain, units, Modifier.weight(1f), 78, Cream, onPick)
        BigButton("Call it off", Plain, units, Modifier.weight(1f), 78, Cream) { calling = true }
    }
    if (night.state == "on") Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.u), Alignment.CenterVertically) {
        Text("Add to calendar", color = Quiet, fontSize = 20.t)
        for ((label, key) in listOf("Google" to "google", "Outlook" to "outlook")) Box(
            Modifier.height(48.u).clip(CircleShape).border(2.u, Cream.copy(alpha = .3f), CircleShape).clickable(role = Role.Button) { scope.launch { state.addTo(key) } }.padding(horizontal = 24.u),
            Alignment.Center,
        ) { Text(label, color = Cream, fontSize = 20.t) }
    }
    if (calling) WheelPrompt("Call it off?", "It goes for everyone.", "Keep it", "Call it off", onNo = { calling = false }, onYes = { calling = false; act("cancel") }, colour = No)
}
