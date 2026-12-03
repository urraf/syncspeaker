package com.syncspeaker.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.syncspeaker.LocalMedia
import com.syncspeaker.Party
import com.syncspeaker.host.SearchResult
import com.syncspeaker.host.YouTube
import com.syncspeaker.host.toQueueItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SearchScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<SearchResult>()) }
    var added by remember { mutableStateOf(emptySet<String>()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    var typing by remember { mutableStateOf(false) }
    var fromPlaylist by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    LaunchedEffect(query, typing) {
        if (!typing || query.isBlank() || YouTube.findUrl(query) != null) {
            suggestions = emptyList(); return@LaunchedEffect
        }
        delay(200) // wait until the user pauses typing
        suggestions = withContext(Dispatchers.IO) {
            try { YouTube.suggestions(query) } catch (_: Exception) { emptyList() }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val items = withContext(Dispatchers.IO) { uris.map { LocalMedia.toQueueItem(ctx, it) } }
            Party.host?.add(items, playNow = false)
            Toast.makeText(ctx, "Added ${items.size} song${if (items.size == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
            onClose()
        }
    }

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        typing = false
        suggestions = emptyList()
        fromPlaylist = YouTube.findUrl(q)?.contains("list=") == true
        focus.clearFocus()
        loading = true
        error = null
        scope.launch {
            try {
                results = withContext(Dispatchers.IO) { YouTube.search(q) }
                if (results.isEmpty()) error = "Nothing found for \"$q\""
            } catch (e: Exception) {
                results = emptyList()
                error = "Search failed. Check this phone's internet connection."
            }
            loading = false
        }
    }

    fun toItem(r: SearchResult) = r.toQueueItem()

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TileButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClose, size = 56.dp)
            Spacer(Modifier.width(10.dp))
            Field(
                query, { query = it; typing = true }, "Song, artist or YouTube link",
                Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                leading = { Icon(Icons.Filled.Search, null, tint = Muted) },
                trailing = if (query.isNotEmpty()) {
                    { Box(Modifier.size(40.dp).clip(CircleShape).clickable { query = "" }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Clear, "Clear", tint = Muted, modifier = Modifier.size(18.dp)) } }
                } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
            )
        }
        Spacer(Modifier.height(16.dp))

        if (typing && suggestions.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(suggestions) { sug ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { query = sug; search() }
                            .padding(vertical = 14.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Search, null, tint = Muted, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(sug, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            return@Column
        }

        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { picker.launch(arrayOf("audio/*")) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Surface2),
                        contentAlignment = Alignment.Center,
                    ) { Icon(AppIcons.Folder, null, tint = Accent, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Songs on this phone", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("MP3, M4A, WAV, FLAC", color = Muted, fontSize = 13.sp)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
                }
                HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 8.dp))
                if (results.isEmpty() && !loading && error == null) {
                    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Share, null, tint = Accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Faster: in the YouTube app tap Share → SyncSpeaker. The song lands in the queue and you stay in YouTube.",
                            color = Muted, fontSize = 13.sp, lineHeight = 18.sp,
                        )
                    }
                }
            }
            when {
                loading -> item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Accent, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                    }
                }
                error != null -> item { Text(error!!, color = Muted, fontSize = 15.sp, modifier = Modifier.padding(vertical = 16.dp)) }
                fromPlaylist && results.size > 1 -> item {
                    Spacer(Modifier.height(4.dp))
                    BigButton("Add all ${results.size} songs", onClick = {
                        Party.host?.add(results.map { it.toQueueItem() }, playNow = false)
                        Toast.makeText(ctx, "Added ${results.size} songs", Toast.LENGTH_SHORT).show()
                        onClose()
                    })
                    Spacer(Modifier.height(12.dp))
                }
                results.isNotEmpty() -> item { Label("YouTube", Modifier.padding(top = 4.dp, bottom = 6.dp)) }
            }
            if (!loading) items(results, key = { it.url }) { r ->
                val isAdded = r.url in added
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            Party.host?.add(listOf(toItem(r)), playNow = true)
                            onClose()
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Thumb(r.thumb, 54.dp, ratio = 16f / 9f)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, lineHeight = 19.sp)
                        Text(
                            "${r.artist} · ${formatTime(r.durationSec * 1000)}",
                            color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Tabular,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (isAdded) Accent else Surface2)
                            .clickable(enabled = !isAdded) {
                                Party.host?.add(listOf(toItem(r)), playNow = false)
                                added = added + r.url
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (isAdded) AppIcons.Check else AppIcons.Plus,
                            if (isAdded) "Added" else "Add to queue",
                            tint = if (isAdded) Ink else TextHi, modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
