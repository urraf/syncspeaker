package com.syncspeaker.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.syncspeaker.Party
import com.syncspeaker.Prefs
import com.syncspeaker.net.DiscoveryListener
import com.syncspeaker.net.FoundHost

@Composable
private fun rememberNotificationPermission(): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
fun Wordmark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        EqBars(playing = false, height = 18.dp, barWidth = 4.dp)
        Spacer(Modifier.width(10.dp))
        Text("syncspeaker", fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 19.sp)
    }
}

@Composable
fun HomeScreen(onJoin: () -> Unit) {
    val ctx = LocalContext.current
    var name by rememberSaveable { mutableStateOf(Prefs.name(ctx)) }
    val askNotifications = rememberNotificationPermission()

    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Wordmark()
        Spacer(Modifier.weight(1f))
        Text(
            buildAnnotatedString {
                append("Every phone.\n")
                withStyle(SpanStyle(color = Accent)) { append("One speaker.") }
            },
            fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 46.sp, lineHeight = 48.sp,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "Phones on the same Wi-Fi or hotspot play the same song at the same moment.",
            color = Muted, fontSize = 16.sp, lineHeight = 22.sp,
        )
        Spacer(Modifier.height(36.dp))
        Label("Your name")
        Spacer(Modifier.height(8.dp))
        Field(name, { name = it.take(24) }, "So friends know it's you", Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        BigButton("Start a party", onClick = {
            val n = name.trim().ifBlank { "Party" }
            Prefs.setName(ctx, n)
            askNotifications()
            Party.startHost(ctx, "$n's party")
        })
        Spacer(Modifier.height(10.dp))
        BigButton("Join a party", primary = false, onClick = {
            Prefs.setName(ctx, name.trim().ifBlank { "Guest" })
            askNotifications()
            onJoin()
        })
    }
}

@Composable
fun JoinScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var hosts by remember { mutableStateOf(emptyList<FoundHost>()) }
    var manualIp by rememberSaveable { mutableStateOf("") }
    BackHandler(onBack = onBack)

    DisposableEffect(Unit) {
        val listener = DiscoveryListener(ctx) { found -> hosts = found }
        listener.start()
        onDispose { listener.close() }
    }

    fun join(ip: String) = Party.join(ctx, ip.trim(), Prefs.name(ctx))

    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        TileButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
        Spacer(Modifier.height(24.dp))
        Text("Join a party", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            EqBars(playing = true, height = 12.dp, barWidth = 2.5.dp)
            Spacer(Modifier.width(10.dp))
            Text(if (hosts.isEmpty()) "Looking on this network" else "Tap a party to join", color = Muted, fontSize = 15.sp)
        }
        Spacer(Modifier.height(20.dp))

        LazyColumn(Modifier.weight(1f)) {
            items(hosts, key = { it.ip }) { h ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { join(h.ip) }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Surface2),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(h.name.take(1).uppercase(), color = Accent, fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(h.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        Text(h.ip, color = Muted, fontSize = 13.sp, style = Tabular)
                    }
                    Pill("Join", onClick = { join(h.ip) }, accent = true)
                }
                HorizontalDivider(color = Line)
            }
            if (hosts.isEmpty()) {
                item {
                    Text(
                        "Make sure the host has started a party and you're on the same Wi-Fi or their hotspot.",
                        color = Muted, fontSize = 14.sp, lineHeight = 20.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }

        Label("Or enter the host's IP")
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(
                manualIp,
                { manualIp = it.filter { c -> c.isDigit() || c == '.' }.take(15) },
                "192.168.43.1",
                Modifier.weight(1f),
                keyboardType = KeyboardType.Decimal,
            )
            Spacer(Modifier.width(10.dp))
            val valid = manualIp.count { it == '.' } == 3 && !manualIp.endsWith(".")
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (valid) Accent else Surface2)
                    .clickable(enabled = valid) { join(manualIp) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, "Join", tint = if (valid) Ink else Muted)
            }
        }
    }
}
