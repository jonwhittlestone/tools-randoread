package app.randoread.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import app.randoread.render.Folding
import app.randoread.render.HtmlBlocks
import java.net.URLDecoder
import kotlinx.coroutines.launch

/**
 * The staged video's notes (design doc 05.09.06, S3 commit 6): draws
 * [NotesPane]'s state. The caller makes a fresh pane per video. A pending edit is saved
 * when the app goes to the background or the pane leaves the screen, as the
 * web's sendBeacon does on closing the tab.
 */
@Composable
fun NotesPaneView(pane: NotesPane, watching: Watching) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val activityScope = lifecycleOwner.lifecycleScope
    val ui by pane.state.collectAsState()
    val scope = rememberCoroutineScope()

    DisposableEffect(pane, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) activityScope.launch { pane.flush() } }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            activityScope.launch { pane.flush() }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = pane::toggle) {
            Text((if (ui.expanded) "▾" else "▸") + " Notes", color = c(Palette.textNormal), fontSize = 16.sp)
        }
        if (!ui.expanded) return@Column

        if (ui.main != null) {
            Breadcrumb(ui, onMain = pane::showMain, onRef = pane::openRelated)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (ui.editing) {
                    TextButton(onClick = { scope.launch { pane.done() } }) { Text("Done") }
                } else {
                    TextButton(onClick = pane::edit) { Text("✏️ Edit") }
                }
                TextButton(onClick = pane::togglePicker) { Text("🔗 Linking to existing note") }
            }
        }
        if (ui.picking) Picker(ui, onQuery = pane::query, onPick = pane::link)

        when {
            ui.loading -> Text("Loading…", color = c(Palette.textMuted))
            ui.error != null -> Text(ui.error!!, color = c(Palette.h5))
            ui.editing -> Editor(ui, onType = pane::type, onFocus = { focused ->
                if (focused) pane.editorFocused()
                watching.editorFocus(focused)
            })
            else -> ui.active?.let { note ->
                Body(
                    html = note.html,
                    baseUrl = watching.media(""),
                    references = ui.references.map { it.path },
                    onReference = pane::openRelated,
                    // Only the video's own note can persist a tick (as on the web).
                    onTick = if (ui.related == null) { i, checked -> scope.launch { pane.tick(i, checked) } } else null,
                )
            }
        }
        ui.tickError?.let { Text(it, color = c(Palette.h5), fontSize = 13.sp) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Breadcrumb(ui: NotesUi, onMain: () -> Unit, onRef: (String) -> Unit) {
    FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Crumb("main", active = ui.related == null, onClick = onMain)
        ui.references.forEach { ref ->
            Text(" | ", color = c(Palette.textMuted))
            Crumb(ref.title, active = ui.related?.path == ref.path, onClick = { onRef(ref.path) })
        }
    }
}

@Composable
private fun Crumb(label: String, active: Boolean, onClick: () -> Unit) = Text(
    label,
    Modifier.clickable(onClick = onClick),
    color = c(Palette.cyan),
    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
    textDecoration = TextDecoration.Underline,
)

@Composable
private fun Picker(ui: NotesUi, onQuery: (String) -> Unit, onPick: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { text = it; onQuery(it) }, singleLine = true,
            placeholder = { Text("Search vault notes…") }, modifier = Modifier.fillMaxWidth(),
        )
        ui.results.forEach { hit ->
            Text(hit.title, Modifier.fillMaxWidth().clickable { onPick(hit.path) }.padding(vertical = 8.dp), color = c(Palette.cyan))
        }
    }
}

@Composable
private fun Editor(ui: NotesUi, onType: (String) -> Unit, onFocus: (Boolean) -> Unit) {
    // Done removes the editor while it has focus; make sure the compact layout ends with it.
    DisposableEffect(Unit) { onDispose { onFocus(false) } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = ui.draft, onValueChange = onType,
            // 05.11 (D21): voice typing hears the video, so the editor's focus pauses it.
            modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp).onFocusChanged { onFocus(it.isFocused) },
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = c(Palette.textNormal)),
        )
        Text(ui.saveStatus, color = c(Palette.textMuted), fontSize = 13.sp)
    }
}

/** The rendered note, its headings foldable; links to the note's references open in place, the rest in the browser. */
@Composable
private fun Body(html: String, baseUrl: String, references: List<String>, onReference: (String) -> Unit, onTick: ((Int, Boolean) -> Unit)?) {
    val blocks = remember(html) { HtmlBlocks.parse(html, baseUrl) }
    var folding by remember(html) { mutableStateOf(Folding()) }
    val browser = LocalUriHandler.current
    val handler = remember(references, browser) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val path = URLDecoder.decode(java.net.URI(uri).rawPath ?: "", "UTF-8")
                val ref = references.firstOrNull { it == path }
                if (ref != null) onReference(ref) else browser.openUri(uri)
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler) {
        Column(Modifier.fillMaxWidth().background(c(Palette.bgPrimary)).padding(12.dp)) {
            folding.visibleIndices(blocks).forEach { i ->
                BlockView(blocks[i], folded = folding.isFolded(i), onHeadingTap = { folding = folding.toggle(i) }, onTick = onTick)
            }
        }
    }
    HorizontalDivider(color = c(Palette.border))
}
