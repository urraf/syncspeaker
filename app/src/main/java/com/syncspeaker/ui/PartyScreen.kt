package com.syncspeaker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.syncspeaker.Party
import com.syncspeaker.PartyState
import com.syncspeaker.Prefs
import com.syncspeaker.QueueItem
import com.syncspeaker.Role
import com.syncspeaker.Source
import kotlinx.coroutines.delay

@Composable
fun PartyScreen() {
    val ctx = LocalContext.current
    val role by Party.role.collectAsStateWithLifecycle()
    val state by Party.state.collectAsStateWithLifecycle()
    val status by Party.status.collectAsStateWithLifecycle()
    val isHost = role == Role.HOST
    var searching by rememberSaveable { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }

    var now by remember { mutableLongStateOf(Party.hostNow()) }
    var clockMs by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Party.hostNow()
            clockMs = Party.clockErrorMs()
            delay(250)
        }
    }

    if (searching && isHost) {
        SearchScreen(onClose = { searching = false })
        return
    }
    BackHandler { confirmLeave = true }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            containerColor = Surface1,
            title = { Text(if (isHost) "End the party?" else "Leave the party?", fontFamily = Display, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    when {
                        !isHost -> "The music stops on this phone."
                        state.listeners.isEmpty() -> "The music stops on every phone."
                        else -> "The music stops on every phone. To keep it going, tap \"connected\" under the party name and make someone else the host."
                    },
                    color = Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; Party.leave(ctx) }) {
                    Text(if (isHost) "End party" else "Leave", color = Danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Stay", color = TextHi) } },
        )
    }
    if (showInvite) InviteSheet(state, isHost, onDismiss = { showInvite = false })

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        item {
            Header(state, isHost, status, clockMs, onLeave = { confirmLeave = true }, onInvite = { showInvite = true })
            Spacer(Modifier.height(20.dp))
        }
        item { NowPlaying(state, isHost, now) }
        item {
            Spacer(Modifier.height(20.dp))
            TimingRow(isHost, clockMs)
            Spacer(Modifier.height(28.dp))
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                Label(if (state.queue.isEmpty()) "Queue" else "Queue · ${state.queue.size}", Modifier.weight(1f))
                if (isHost) Pill("Add songs", onClick = { searching = true }, accent = true, icon = AppIcons.Plus)
            }
        }
        if (state.queue.isEmpty()) {
            item {
                Text(
                    if (isHost) "Search YouTube or pick songs from your phone." else "The host hasn't added any songs yet.",
                    color = Muted, fontSize = 15.sp, modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        itemsIndexed(state.queue, key = { _, it -> it.id }) { i, item ->
            QueueRow(
                item, isCurrent = i == state.index, playing = state.playing && !state.loading, isHost = isHost,
                onPlay = { Party.host?.playIndex(i) }, onRemove = { Party.host?.remove(i) },
            )
        }
        if (isHost) item { AutoplayRow(state.autoplay) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun AutoplayRow(on: Boolean) {
    val ctx = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Surface1)
            .clickable { Party.setAutoplay(ctx, !on) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Autoplay", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Keeps adding similar songs so the music never stops", color = Muted, fontSize = 12.sp)
        }
        Switch(
            checked = on,
            onCheckedChange = { Party.setAutoplay(ctx, it) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ink, checkedTrackColor = Accent,
                uncheckedThumbColor = Muted, uncheckedTrackColor = Surface2, uncheckedBorderColor = Line,
            ),
        )
    }
}

@Composable
private fun Header(state: PartyState, isHost: Boolean, status: String, clockMs: Double?, onLeave: () -> Unit, onInvite: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                state.partyName.ifEmpty { "Party" },
                fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            val n = state.listeners.size
            when {
                status.isNotEmpty() -> StatusChip(status, Danger)
                isHost && n == 0 -> StatusChip("Invite friends", Muted, onClick = onInvite, chevron = true)
                isHost -> StatusChip("$n ${if (n == 1) "phone" else "phones"} connected", Accent, onClick = onInvite, chevron = true)
                clockMs == null -> StatusChip("Syncing…", Muted)
                else -> StatusChip("In sync with host", Accent)
            }
        }
        Spacer(Modifier.width(12.dp))
        Pill(if (isHost) "End" else "Leave", onClick = onLeave)
    }
}

@Composable
private fun StatusChip(text: String, dot: Color, onClick: (() -> Unit)? = null, chevron: Boolean = false) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dot)
        )
        Spacer(Modifier.width(8.dp))
        Text(text, color = if (dot == Danger) Danger else Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (chevron) Text("  ›", color = Muted, fontSize = 16.sp)
    }
}

@Composable
private fun NowPlaying(state: PartyState, isHost: Boolean, now: Long) {
    val cur = state.current
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(Surface1),
        contentAlignment = Alignment.Center,
    ) {
        if (cur?.thumb != null) {
            AsyncImage(model = cur.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            EqBars(playing = false, color = Surface2, height = 72.dp, barWidth = 14.dp)
        }
    }
    Spacer(Modifier.height(20.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                cur?.title ?: "Nothing playing",
                fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 27.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    state.loading -> "Loading…"
                    cur != null -> cur.artist
                    isHost -> "Add a song to get started"
                    else -> "Waiting for the host"
                },
                color = if (state.loading) Accent else Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Spacer(Modifier.height(14.dp))

    val duration = state.durationMs
    val pos = state.positionMsAt(now)
    var scrub by remember { mutableStateOf<Float?>(null) }
    SeekBar(
        fraction = if (duration > 0) pos.toFloat() / duration else 0f,
        enabled = isHost && cur != null && duration > 0,
        onScrub = { scrub = it },
        onSeek = { f -> Party.host?.seekTo((f * duration).toLong()) },
    )
    Row(Modifier.fillMaxWidth()) {
        val shownPos = scrub?.let { (it * duration).toLong() } ?: pos
        Text(formatTime(shownPos), color = Muted, fontSize = 12.sp, style = Tabular, modifier = Modifier.weight(1f))
        Text(if (duration > 0) formatTime(duration) else "", color = Muted, fontSize = 12.sp, style = Tabular)
    }

    if (isHost) {
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlainIconButton(AppIcons.SkipPrevious, "Previous", 34.dp) { Party.host?.prev() }
            Box(
                Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(Accent)
                    .clickable { Party.host?.toggle() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (state.playing) AppIcons.Pause else AppIcons.Play, "Play or pause", tint = Ink, modifier = Modifier.size(36.dp))
            }
            PlainIconButton(AppIcons.SkipNext, "Next", 34.dp) { Party.host?.next() }
        }
    }
    state.error?.let {
        Spacer(Modifier.height(12.dp))
        Text(it, color = Danger, fontSize = 13.sp)
    }
}

@Composable
private fun PlainIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = TextHi, modifier = Modifier.size(size)) }
}

/** Per-phone timing nudge, for phones that sound a hair early/late (e.g. Bluetooth). */
@Composable
private fun TimingRow(isHost: Boolean, clockMs: Double?) {
    val ctx = LocalContext.current
    var delayMs by remember { mutableIntStateOf(Prefs.delayMs(ctx)) }
    fun set(v: Int) {
        delayMs = v.coerceIn(-500, 500)
        Party.setDelay(ctx, delayMs)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Surface1)
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Timing", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(
                when {
                    isHost -> "This phone is the reference"
                    clockMs == null -> "Measuring Wi-Fi…"
                    else -> "Clock locked · ±%.1f ms".format(clockMs)
                },
                color = Muted, fontSize = 12.sp, style = Tabular,
            )
        }
        TileButton(AppIcons.Minus, "Play earlier", { set(delayMs - 10) })
        Text(
            (if (delayMs > 0) "+" else "") + "$delayMs ms",
            style = Tabular, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            color = if (delayMs == 0) Muted else Accent,
            modifier = Modifier
                .width(76.dp)
                .clickable { set(0) },
        )
        TileButton(AppIcons.Plus, "Play later", { set(delayMs + 10) })
    }
}

@Composable
private fun QueueRow(item: QueueItem, isCurrent: Boolean, playing: Boolean, isHost: Boolean, onPlay: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = isHost, onClick = onPlay)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(item.thumb, 52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                color = if (isCurrent) Accent else TextHi,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
            )
            Text(
                listOf(if (item.auto) "Autoplay" else "", item.artist, if (item.durationMs > 0) formatTime(item.durationMs) else "")
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (isCurrent) {
            Spacer(Modifier.width(8.dp))
            EqBars(playing = playing, height = 14.dp, barWidth = 3.dp)
        }
        if (isHost) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Close, "Remove", tint = Muted, modifier = Modifier.size(18.dp)) }
        }
    }
}

@Composable
fun Thumb(url: String?, size: Dp, ratio: Float = 1f) {
    Box(
        Modifier
            .size(width = size * ratio, height = size)
            .clip(RoundedCornerShape(8.dp))
            .background(Surface2),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else EqBars(playing = false, color = Muted, height = size * 0.3f, barWidth = 3.dp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteSheet(state: PartyState, isHost: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val ips = remember { Party.localIps() }
    var makeHost by remember { mutableStateOf<Pair<String, String>?>(null) }
    makeHost?.let { (id, name) ->
        val hasLocal = state.queue.any { it.source is Source.Local }
        AlertDialog(
            onDismissRequest = { makeHost = null },
            containerColor = Surface1,
            title = { Text("Make $name the host?", fontFamily = Display, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "$name will control the music and stream it from their phone. They need internet for YouTube. " +
                        "This phone stays in the party as a speaker." +
                        if (hasLocal) "\n\nSongs stored on this phone will be removed from the queue." else "",
                    color = Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    makeHost = null
                    onDismiss()
                    Party.transferTo(ctx, id, name)
                }) { Text("Make host", color = Accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { makeHost = null }) { Text("Cancel", color = TextHi) } },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Surface1) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
            Text("Invite friends", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp)
            Spacer(Modifier.height(20.dp))
            Step("1", "Connect to this phone's hotspot, or the same Wi-Fi")
            Step("2", "Open SyncSpeaker and tap Join a party")
            Spacer(Modifier.height(20.dp))
            Label("If the party doesn't show up, enter")
            Spacer(Modifier.height(6.dp))
            if (ips.isEmpty()) {
                Text("Turn on Wi-Fi or hotspot first", color = Danger, fontSize = 15.sp)
            } else {
                Text(ips.first(), fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 34.sp, color = Accent, style = Tabular)
                if (ips.size > 1) Text("also: " + ips.drop(1).joinToString(", "), color = Muted, fontSize = 13.sp, style = Tabular)
            }
            Spacer(Modifier.height(24.dp))
            Label(if (state.listeners.isEmpty()) "Connected" else "Connected · ${state.listeners.size}")
            Spacer(Modifier.height(8.dp))
            if (state.listeners.isEmpty()) Text("Nobody yet", color = Muted, fontSize = 15.sp)
            // state.listeners makes this recompose whenever someone joins or leaves.
            val guests = if (isHost) Party.host?.guests().orEmpty() else state.listeners.map { "" to it }
            guests.forEach { (id, name) ->
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Accent)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(name, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (isHost) Pill("Make host", onClick = { makeHost = id to name })
                }
            }
            if (isHost && guests.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Leaving early? Make someone else the host and the music keeps going.", color = Muted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Step(n: String, text: String) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Surface2),
            contentAlignment = Alignment.Center,
        ) { Text(n, color = Accent, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        Spacer(Modifier.width(14.dp))
        Text(text, fontSize = 16.sp)
    }
}
