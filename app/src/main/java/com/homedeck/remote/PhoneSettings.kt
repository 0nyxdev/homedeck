package com.homedeck.remote

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.R
import kotlinx.coroutines.delay

/** Pairing and removing phones, under Connections. [phones] maps each phone's token hash to its name. */
@Composable
internal fun PhoneSettings(door: PhoneDoor, phones: Map<String, String>, address: () -> String?, onRemove: (String) -> Unit) {
    val code by door.code.collectAsState()
    val quiet = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f)
    // Gone when Settings closes: nobody can read it then.
    DisposableEffect(door) { onDispose { door.stopPairing() } }
    LaunchedEffect(code) {
        if (code != null) {
            delay(PhoneDoor.CODE_MS)
            door.stopPairing()
        }
    }
    phones.forEach { (hash, name) ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), fontSize = 16.sp)
            OutlinedButton(onClick = { onRemove(hash) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove", fontSize = 16.sp) }
        }
    }
    code?.let {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Image(painterResource(R.drawable.phone_app_qr), "QR code that downloads the phone app", Modifier.size(180.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. No app on the phone yet? Scan this with its camera.\n2. Type these in the app. The code works once, for three minutes.", fontSize = 14.sp, color = quiet)
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    Labelled("Address", address() ?: "No network")
                    Labelled("Code", PhoneDoor.spaced(it))
                }
                OutlinedButton(onClick = door::stopPairing, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel", fontSize = 16.sp) }
            }
        }
    } ?: Button(onClick = door::startPairing, modifier = Modifier.heightIn(min = 48.dp)) { Text("Pair a phone", fontSize = 16.sp) }
}

@Composable
private fun Labelled(label: String, value: String) = Column {
    Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
    Text(value, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
}
