package app.randoread.ui

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.WindowInsets
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.key
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.randoread.api.WatchRecord
import app.randoread.api.WatchingState
import kotlinx.coroutines.launch

/** Watching It Later (design doc 05.09.06, S3 commit 4): draws [Watching]'s state. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WatchingScreen(watching: Watching) {
    val ui by watching.state.collectAsState()
    val scope = rememberCoroutineScope()
    // Entering the section loads it; leaving it cancels any polling with this scope.
    LaunchedEffect(Unit) { watching.load() }
    // Back from the history list returns to the video.
    BackHandler(enabled = ui.showingHistory) { scope.launch { watching.load() } }
    // Back leaves a full-screen video (05.15, D45).
    val full by watching.fullScreen.state.collectAsState()
    BackHandler(enabled = full) { watching.fullScreen.back() }

    Column(Modifier.fillMaxSize()) {
        // 05.11 (D22): hidden in the compact layout, to leave the keyboard room for the editor.
        if (!full && !ui.compact(WindowInsets.isImeVisible)) WatchingTitle(ui, onBreadcrumb = { scope.launch { watching.openHistory() } })
        Column(
            Modifier.weight(1f).fillMaxWidth().background(c(Palette.bgSecondary)).padding(horizontal = if (full) 0.dp else 16.dp),
        ) {
            when {
                ui.loading && (ui.showingHistory || ui.view == null) -> Muted("Loading…", Modifier.padding(top = 12.dp))
                ui.error != null -> Text(ui.error!!, Modifier.padding(top = 12.dp), color = c(Palette.h5))
                ui.showingHistory -> History(ui, onPick = { scope.launch { watching.stage(it) } })
                else -> Video(ui, watching)
            }
        }
    }
}

@Composable
private fun WatchingTitle(ui: WatchingUi, onBreadcrumb: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val crumb = buildAnnotatedString {
            withLink(LinkAnnotation.Clickable("history", TextLinkStyles(SpanStyle(color = c(Palette.cyan), textDecoration = TextDecoration.Underline))) {
                onBreadcrumb()
            }) { append(Watching.TITLE) }
        }
        // The title keeps its natural width; the countdown gets what's left and wraps (it once squeezed the title to one word a line).
        Text(crumb, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, softWrap = false)
        val right = ui.view?.titleRight.orEmpty()
        if (!ui.showingHistory && right.isNotEmpty()) {
            Text(
                right, Modifier.weight(1f).padding(start = 8.dp), color = c(Palette.textMuted), fontSize = 12.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
    }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = c(Palette.textMuted))

@Composable
private fun Video(ui: WatchingUi, watching: Watching) {
    val scope = rememberCoroutineScope()
    val view = ui.view ?: return
    val record = view.record
    if (view.state == WatchingState.STAGED && record != null) {
        key(record.videoID) { Staged(record, ui, watching, onNext = { scope.launch { watching.next(record) } }) }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.height(4.dp))
        ui.message?.let { Text(it, color = c(Palette.h5)) }
        if (view.state == WatchingState.CAUGHT_UP) {
            Text("You’re all caught up 🎉", color = c(Palette.textNormal))
        } else {
            Text("Fetching a video…", color = c(Palette.textNormal))
            Progress(ui.progress)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Staged(record: WatchRecord, ui: WatchingUi, watching: Watching, onNext: () -> Unit) {
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    val activityScope = LocalLifecycleOwner.current.lifecycleScope
    val pane = remember { watching.notesPane(activityScope) }
    val notes by pane.state.collectAsState()

    // 05.11 (D20): while Notes is open the player sits above the scrolling column,
    // so it stays on screen. movableContentOf moves it without restarting the video.
    val player = remember {
        movableContentOf { pauseSignal: Int, compact: Boolean, full: Boolean, modifier: Modifier ->
            VideoPlayer(
                hls = record.hlsURL.ifEmpty { null }?.let(watching::media),
                mp4 = watching.media(record.videoURL),
                poster = watching.media(record.thumbnailURL),
                modifier = modifier,
                pauseSignal = pauseSignal,
                compact = compact,
                fullScreen = full,
                onFullScreen = watching.fullScreen::set,
                // Read live, not from the last recomposition: sensor events come faster (05.16 A).
                fullScreenNow = { watching.fullScreen.state.value },
                // 05.16.02: carry on from, and save to, the server's position. The
                // activity's scope, so a save as the video leaves still finishes.
                resumeAt = record.resumeAt,
                onPosition = { seconds -> activityScope.launch { watching.savePosition(record.videoID, seconds) } },
            )
        }
    }
    // 05.15 (D44, D45): full screen asks the activity for landscape without bars;
    // leaving the video (Next, or another section) puts the window back.
    val full by watching.fullScreen.state.collectAsState()
    FullScreenWindow(full)
    DisposableEffect(Unit) { onDispose { watching.fullScreen.set(false) } }
    if (full) {
        player(notes.pauseVideo, false, true, Modifier.fillMaxSize())
        return
    }
    val compact = ui.compact(WindowInsets.isImeVisible)
    // imePadding: the scrolling notes end above the keyboard, so the editor can scroll into view.
    Column(Modifier.fillMaxSize().imePadding()) {
        if (notes.expanded) {
            Spacer(Modifier.height(4.dp))
            player(notes.pauseVideo, compact, false, Modifier)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            ui.message?.let { Text(it, color = c(Palette.h5)) }
            if (!notes.expanded) player(notes.pauseVideo, compact, false, Modifier)
            StagedDetails(record, ui, onNext, onTag = { picking = true })
            NotesPaneView(pane, watching)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (picking) {
        EmojiDialog(
            current = record.emoji,
            onResult = { chosen ->
                picking = false
                if (chosen != null) scope.launch { watching.setEmoji(record, chosen) }
            },
        )
    }
}

@Composable
private fun StagedDetails(record: WatchRecord, ui: WatchingUi, onNext: () -> Unit, onTag: () -> Unit) {
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Meta("Title", record.title)
        Row {
            Text("YouTube", Modifier.width(META_LABEL), color = c(Palette.textMuted), fontSize = 14.sp)
            Text(record.youtubeURL, Modifier.clickable { uri.openUri(record.youtubeURL) }, color = c(Palette.cyan), fontSize = 14.sp)
        }
        Meta("Downloaded", record.downloadedAt)
        Meta("Uploaded", record.uploadedAt)
        Meta("Playlist rank", record.playlistRank.toString())
    }
    OutlinedButton(onClick = onTag) { Text(record.emoji.ifEmpty { "+ Tag as watched" }) }
    Progress(ui.progress)
    val next = NextButton.of(record)
    Button(enabled = next.enabled && !ui.polling, onClick = onNext) { Text(next.label) }
}

private val META_LABEL = 130.dp

@Composable
private fun Meta(label: String, value: String) = Row {
    Text(label, Modifier.width(META_LABEL), color = c(Palette.textMuted), fontSize = 14.sp)
    Text(value, color = c(Palette.textNormal), fontSize = 14.sp)
}

/** The web's progress bar: a percentage fills it; "Starting…" and "Error: …" are labels only. */
@Composable
private fun Progress(label: String?) {
    label ?: return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val percent = label.removeSuffix("%").toIntOrNull()
        if (percent != null) {
            LinearProgressIndicator(progress = { percent / 100f }, Modifier.fillMaxWidth())
        } else if (!label.startsWith("Error: ")) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Text(label, color = if (label.startsWith("Error: ")) c(Palette.h5) else c(Palette.textMuted), fontSize = 13.sp)
    }
}

/** As static/emoji-picker.js: the field is both the search and the answer; a tile fills it. Clear → "", Cancel → null. */
@Composable
private fun EmojiDialog(current: String, onResult: (String?) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = { onResult(null) },
        containerColor = c(Palette.bgSecondary),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    placeholder = { Text("Search or paste emoji...") }, modifier = Modifier.fillMaxWidth(),
                )
                LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.heightIn(max = 320.dp)) {
                    // The web list repeats ⚽, so tiles are keyed by position.
                    itemsIndexed(Emojis.search(text)) { _, entry ->
                        Text(entry.emoji, Modifier.padding(6.dp).clickable { text = entry.emoji }, fontSize = 26.sp)
                    }
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onResult("") }) { Text("Clear") }
                TextButton(onClick = { onResult(null) }) { Text("Cancel") }
            }
        },
        confirmButton = { Button(onClick = { onResult(text.trim()) }) { Text("OK") } },
    )
}

@Composable
private fun History(ui: WatchingUi, onPick: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(ui.history, key = { it.videoID }) { row ->
            Row(Modifier.fillMaxWidth().clickable { onPick(row.videoID) }.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(row.date, color = c(Palette.textMuted), fontSize = 13.sp)
                Text(row.label, color = c(Palette.cyan))
            }
            HorizontalDivider(color = c(Palette.border))
        }
    }
}
