package app.randoread.ui

import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.randoread.api.Section
import kotlinx.coroutines.launch

fun c(argb: Long) = Color(argb)

private val colors = darkColorScheme(
    background = c(Palette.bgPrimary),
    surface = c(Palette.bgSecondary),
    surfaceContainer = c(Palette.bgSecondary),
    onBackground = c(Palette.textNormal),
    onSurface = c(Palette.textNormal),
    onSurfaceVariant = c(Palette.textMuted),
    primary = c(Palette.h2),
    onPrimary = c(Palette.bgSecondary),
    secondaryContainer = c(Palette.border),
    onSecondaryContainer = c(Palette.textNormal),
    outline = c(Palette.border),
)

@Composable
fun App(model: AppModel, journal: Journal, watching: Watching) {
    val state by model.state.collectAsState()
    // 05.15 (D44): behind a full-screen video the camera-cutout strip is black, like the video's own bars.
    val videoFull by watching.fullScreen.state.collectAsState()
    MaterialTheme(colorScheme = colors) {
        Box(Modifier.fillMaxSize().background(if (videoFull) Color.Black else c(Palette.bgPrimary)).safeDrawingPadding()) {
            when (state.screen) {
                Screen.STARTING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                Screen.LOGIN -> LoginScreen(state, model)
                Screen.READING -> ReadingScreen(state, model, journal, watching)
            }
        }
    }
}

@Composable
private fun LoginScreen(state: AppState, model: AppModel) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().padding(24.dp).imePadding(),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("randoread", color = c(Palette.h1), fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Paste the login link (or just its token).", color = c(Palette.textMuted))
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            label = { Text("Login link or token") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { input = clipboard.getText()?.text.orEmpty() }) { Text("Paste") }
            Button(enabled = !state.busy, onClick = { scope.launch { model.login(input) } }) {
                Text(if (state.busy) "Checking…" else "Log in")
            }
        }
        state.loginError?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = c(Palette.h5))
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ReadingScreen(state: AppState, model: AppModel, journal: Journal, watching: Watching) {
    val scope = rememberCoroutineScope()
    // Back from the Clippings list returns to the note it was opened from.
    BackHandler(enabled = state.view == View.CLIPPINGS) { scope.launch { model.refresh() } }
    Column(Modifier.fillMaxSize()) {
        val watchingUi by watching.state.collectAsState()
        val videoFull by watching.fullScreen.state.collectAsState()
        // 05.11 (D22): the pills hide while the Watching notes editor has the keyboard,
        // and behind a full-screen video (05.15, D44).
        val watchingAlone = state.section == Section.WATCHING && (videoFull || watchingUi.compact(WindowInsets.isImeVisible))
        if (!watchingAlone) {
            Toolbar(state, model)
            HorizontalDivider(color = c(Palette.border))
        }
        // Watching It Later has its own title row and view (05.09.06, S3).
        if (state.section == Section.WATCHING) {
            WatchingScreen(watching)
            return@Column
        }
        TitleRow(state, model)
        Box(Modifier.weight(1f).fillMaxWidth().background(c(Palette.bgSecondary))) {
            when {
                state.loading -> Text("Loading…", Modifier.padding(16.dp), color = c(Palette.textMuted))
                state.error != null -> Column(Modifier.padding(16.dp)) {
                    Text(state.error, color = c(Palette.h5))
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { scope.launch { model.refresh() } }) { Text("Try again") }
                }
                state.view == View.CLIPPINGS -> ClippingsList(state, model)
                else -> NoteBody(state, model)
            }
        }
        // oh-two writes into today's note, so its bar is on Daily only (C12).
        if (state.section == Section.DAILY && state.view == View.NOTE) {
            JournalBar(journal, onApplied = { heading -> model.reloadDailyRevealing(heading) })
        }
    }
}

@Composable
private fun Toolbar(state: AppState, model: AppModel) {
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Section.entries.forEach { section ->
                FilterChip(
                    selected = state.section == section,
                    // Tapping the current section again fetches it again, as on the web.
                    onClick = { scope.launch { model.select(section) } },
                    label = { Text(section.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = c(Palette.bgSecondary),
                        selectedLabelColor = c(Palette.textNormal),
                        labelColor = c(Palette.textMuted),
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true, selected = state.section == section,
                        borderColor = c(Palette.border), selectedBorderColor = Color.White,
                    ),
                )
            }
        }
        Box {
            TextButton(onClick = {
                menuOpen = !menuOpen
                if (menuOpen) scope.launch { model.refreshDropbox() }
            }) { Text("☰", fontSize = 22.sp, color = c(Palette.textNormal)) }
            Menu(menuOpen, { menuOpen = false }, state, model)
        }
    }
}

@Composable
private fun Menu(open: Boolean, dismiss: () -> Unit, state: AppState, model: AppModel) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    DropdownMenu(expanded = open, onDismissRequest = dismiss) {
        Text(state.dropbox, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = c(Palette.textMuted))
        when (state.dropboxConnected) {
            false -> DropdownMenuItem(text = { Text("Connect Dropbox") }, onClick = { uri.openUri(model.dropboxConnectUrl()); dismiss() })
            true -> DropdownMenuItem(text = { Text("Disconnect Dropbox") }, onClick = { scope.launch { model.disconnectDropbox() } })
            null -> {}
        }
        HorizontalDivider(color = c(Palette.border))
        DropdownMenuItem(text = { Text("Email this note") }, onClick = { scope.launch { model.email() } })
        state.emailStatus?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = c(Palette.textMuted)) }
    }
}

@Composable
private fun TitleRow(state: AppState, model: AppModel) {
    val scope = rememberCoroutineScope()
    var tipOpen by remember { mutableStateOf(false) }
    val title = state.note?.title ?: if (state.loading) "Loading…" else ""
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val tap = if (state.titleFolds) Modifier.clickable { model.toggleAllFromTitle() } else Modifier
            when {
                // "Clippings" is a link to the list; the article name after it stays plain (as on the web).
                state.view == View.CLIPPINGS || state.clippingsBreadcrumb -> {
                    val crumb = buildAnnotatedString {
                        withLink(LinkAnnotation.Clickable("clippings", TextLinkStyles(SpanStyle(color = c(Palette.cyan), textDecoration = TextDecoration.Underline))) {
                            scope.launch { model.openClippings() }
                        }) { append("Clippings") }
                        if (state.view == View.NOTE) append(" / " + title.removePrefix(AppState.CLIPPINGS_PREFIX))
                    }
                    Text(crumb, Modifier.weight(1f, fill = false), color = c(Palette.h2), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                else -> Text(title, tap.weight(1f, fill = false), color = c(Palette.h2), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            if (state.titleFolds) {
                Text("ℹ️", Modifier.padding(start = 8.dp).clickable { tipOpen = !tipOpen }, fontSize = 16.sp)
            }
        }
        if (tipOpen && state.titleFolds) {
            Text(
                "Tap the date to collapse or expand all sections.",
                Modifier.padding(top = 6.dp).clickable { tipOpen = false },
                color = c(Palette.textMuted), fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun NoteBody(state: AppState, model: AppModel) {
    val visible = state.folding.visibleIndices(state.blocks)
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // After an oh-two apply, bring the section that was written to into view, once.
    LaunchedEffect(state.scrollTo) {
        val target = state.scrollTo ?: return@LaunchedEffect
        val position = visible.indexOf(target)
        if (position >= 0) list.animateScrollToItem(position + 1) // +1: the top spacer
        model.scrolled()
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), state = list) {
        item { Spacer(Modifier.height(8.dp)) }
        state.notice?.let { notice ->
            item { Text(notice, Modifier.fillMaxWidth().clickable { model.clearNotice() }.padding(vertical = 8.dp), color = c(Palette.h5)) }
        }
        itemsIndexed(visible, key = { _, i -> i }) { _, i ->
            BlockView(
                state.blocks[i], folded = state.folding.isFolded(i), onHeadingTap = { model.toggleFold(i) },
                onTaskTick = if (state.section == Section.DAILY) { checked -> scope.launch { model.tickTask(i, checked) } } else null,
            )
        }
        item { Spacer(Modifier.height(48.dp)) }
    }
}
