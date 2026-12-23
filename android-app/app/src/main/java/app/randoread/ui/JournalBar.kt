package app.randoread.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The oh-two bar on Daily (design doc 05.09.06, commit 5): text + 📎 + Send,
 * the status line, a photo thumbnail with ✕, and the confirm dialog. All the
 * behaviour lives in [Journal]; this only draws it. imePadding keeps it above
 * the keyboard (05.10, D11).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun JournalBar(journal: Journal, onApplied: suspend (heading: String) -> Unit) {
    val js by journal.state.collectAsState()
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val field = rememberTextFieldState()

    // Checked on showing and every 60 s, as the web does.
    LaunchedEffect(Unit) {
        while (true) {
            journal.refreshAvailability()
            delay(AVAILABILITY_RECHECK_MS)
        }
    }
    // The field is the UI's copy of journal.text: typing flows in, a clear after send flows out.
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect { journal.edit(it) } }
    LaunchedEffect(js.text) { if (field.text.toString() != js.text) field.setTextAndPlaceCursorAtEnd(js.text) }

    // A shared photo asks for its caption (05.12, D23): focus the box and raise the keyboard
    // once the bar is enabled, which may be after a login and the availability check.
    val caption = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(js.focusCaption, js.available) {
        if (js.available && js.focusCaption > journal.captionFocusedFor) {
            journal.captionFocusedFor = js.focusCaption
            caption.requestFocus()
            keyboard?.show()
        }
    }

    fun take(uris: List<Uri>) = scope.launch {
        val picked = withContext(Dispatchers.IO) { ImagePick.first(uris.map(resolver::imageItem)) }
        picked?.let(journal::attachPicked)
    }

    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> uri?.let { take(listOf(it)) } }

    Column(
        Modifier.fillMaxWidth().background(c(Palette.bgPrimary)).imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HorizontalDivider(color = c(Palette.border))
        js.image?.let { image ->
            Box {
                AsyncImage(image.bytes, "Attached photo", Modifier.size(64.dp), contentScale = ContentScale.Crop)
                Text(
                    "✕",
                    Modifier.align(Alignment.TopEnd).background(c(Palette.bgSecondary)).padding(horizontal = 6.dp)
                        .clickable { journal.clearImage() },
                    color = c(Palette.textNormal),
                )
            }
        }
        OutlinedTextField(
            state = field,
            enabled = js.available,
            placeholder = { Text(js.placeholder) },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { scope.launch { journal.send() } },
            modifier = Modifier.fillMaxWidth().focusRequester(caption).contentReceiver { content ->
                // A pasted image attaches like 📎 (05.08); anything else pastes as text.
                if (!content.hasMediaType(MediaType.Image)) return@contentReceiver content
                val uris = mutableListOf<Uri>()
                val rest = content.consume { item ->
                    val uri = item.uri
                    val isImage = uri != null && resolver.getType(uri)?.startsWith("image/") == true
                    if (isImage) uris += uri
                    isImage
                }
                if (uris.isNotEmpty()) take(uris)
                rest
            },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = js.available,
                onClick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            ) { Text("📎", fontSize = 20.sp) }
            Text(
                js.unavailableMessage ?: js.status,
                Modifier.weight(1f),
                color = c(Palette.textMuted),
                fontSize = 13.sp,
            )
            Button(enabled = js.canSend, onClick = { scope.launch { journal.send() } }) {
                Text(if (js.sending) "Sending…" else "Send to oh-two")
            }
        }
    }

    js.pending?.let { pending ->
        AlertDialog(
            onDismissRequest = { if (!js.applying) journal.cancel() },
            // A stray tap outside shouldn't throw the draft away.
            properties = DialogProperties(dismissOnClickOutside = false),
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(pending.message ?: pending.draft.reply, color = if (pending.message != null) c(Palette.h5) else c(Palette.textNormal))
                    Text(
                        pending.draft.insertionMarkdown,
                        Modifier.fillMaxWidth().background(c(Palette.bgPrimary)).padding(10.dp),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = c(Palette.textNormal),
                    )
                    if (pending.image != null) Text("📎 ${pending.image.name}", color = c(Palette.textMuted), fontSize = 13.sp)
                }
            },
            dismissButton = {
                TextButton(enabled = !js.applying, onClick = { journal.cancel() }) { Text("Don't update and close") }
            },
            confirmButton = {
                Button(enabled = !js.applying, onClick = {
                    scope.launch { journal.confirm()?.let { onApplied(it) } }
                }) { Text(if (js.applying) "Saving…" else "OK") }
            },
            containerColor = c(Palette.bgSecondary),
        )
    }
}

private const val AVAILABILITY_RECHECK_MS = 60_000L
