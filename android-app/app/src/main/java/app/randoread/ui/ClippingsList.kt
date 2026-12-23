package app.randoread.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** The web's Clipped At / Title / Action table, as one row per clipping (design doc 05.09.06, S2). */
@Composable
fun ClippingsList(state: AppState, model: AppModel) {
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        items(state.clippings, key = { it.path }) { clipping ->
            Row(
                Modifier.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(clipping.title, color = c(Palette.textNormal))
                    Text(clipping.clippedAt, color = c(Palette.textMuted), fontSize = 13.sp)
                }
                val label = state.rm2Label(clipping)
                OutlinedButton(
                    enabled = clipping.path !in state.rm2,
                    onClick = { scope.launch { model.sendToRemarkable(clipping) } },
                ) { Text(label) }
            }
            HorizontalDivider(color = c(Palette.border))
        }
    }
}
