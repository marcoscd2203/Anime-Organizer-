package com.animeorganizer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeorganizer.Organizer
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.Confidence
import com.animeorganizer.data.DuplicateKind
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.SystemBatches

@Composable
fun OrganizeScreen(state: UiState, vm: Organizer, onReview: () -> Unit) {
    var nextBatch by remember { mutableStateOf<IntentSenderRequest?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        // Con muchas imágenes el permiso se pide en bloques: se abre el siguiente.
        nextBatch = vm.onWriteResult(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(nextBatch) {
        nextBatch?.let { launcher.launch(it) }
        nextBatch = null
    }
    val selected = state.selectedCandidates

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        state.moveReport?.let { r ->
            SectionCard(
                if (r.undone) "Movimiento deshecho" else "¡Listo!",
                icon = if (r.undone) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.CheckCircle,
                container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
            ) {
                Text(
                    if (r.undone) "${r.moved.grouped()} imágenes volvieron a su carpeta."
                    else "${r.moved.grouped()} imágenes movidas a ${MediaRepository.TARGET_DISPLAY}.",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (r.failed > 0) Text("No se pudieron mover: ${r.failed.grouped()}", color = MaterialTheme.colorScheme.error)
                if (state.canUndo) {
                    OutlinedButton(onClick = { vm.prepareUndo()?.let { launcher.launch(it) } }, enabled = !state.moving) {
                        Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Deshacer")
                    }
                }
            }
        }

        if (selected.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(420.dp)) {
                EmptyState(
                    "Nada marcado",
                    "Marcá en Revisar las imágenes que quieras reunir en ${MediaRepository.TARGET_DISPLAY}.",
                    icon = Icons.Outlined.FolderSpecial,
                ) {
                    Button(onClick = onReview) { Text("Ir a Revisar") }
                }
            }
        } else {
            SelectionDetails(state, vm, onMove = { vm.prepareMove()?.let { launcher.launch(it) } })
        }
    }
}

@Composable
private fun SelectionDetails(state: UiState, vm: Organizer, onMove: () -> Unit) {
    val selected = state.selectedCandidates
    val threshold = state.settings.threshold
    val duplicates = selected.count { it.duplicate != DuplicateKind.NONE }
    val doubtful = selected.count { it.confidence == Confidence.DOUBTFUL }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Vista previa de lo que se va a mover
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(selected.take(40), key = { it.uri.toString() }) { c ->
                Thumbnail(c.uri, c.image.name, Modifier.size(92.dp).clip(MaterialTheme.shapes.medium))
            }
        }

        SectionCard("${selected.size.grouped()} imágenes", icon = Icons.Outlined.PhotoLibrary, subtitle = "Listas para mover") {
            AnimeCharacter.entries.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CharacterDot(c, 10)
                    Text("  Con ${c.shortName}", Modifier.weight(1f))
                    Text(selected.count { it.score(c) >= threshold }.grouped(), fontWeight = FontWeight.SemiBold)
                }
            }
            Row {
                Text("Juntas", Modifier.weight(1f).padding(start = 18.dp))
                Text(
                    selected.count { s -> AnimeCharacter.entries.all { s.score(it) >= threshold } }.grouped(),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (duplicates > 0) {
                Banner(
                    Icons.Outlined.ContentCopy, "Incluye ${duplicates.grouped()} repetidas de imágenes que ya tenés.",
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            if (doubtful > 0) Banner(Icons.AutoMirrored.Outlined.HelpOutline, "Incluye ${doubtful.grouped()} dudosas: revisalas antes de mover.")
        }

        SectionCard("Destino", icon = Icons.Outlined.Folder, subtitle = MediaRepository.TARGET_DISPLAY) {
            DestinationPicker(state, vm)
            Hint(
                "Se mueve el archivo original: no se copia ni se recomprime, así que conserva resolución, " +
                    "calidad y formato. Si te arrepentís, podés deshacerlo.",
            )
        }

        Button(
            onClick = onMove,
            enabled = !state.moving && !state.scanning,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().height(60.dp),
        ) {
            Icon(Icons.Filled.FolderSpecial, null)
            Spacer(Modifier.width(10.dp))
            Text("Mover ${selected.size.grouped()} imágenes", style = MaterialTheme.typography.titleMedium)
        }
        if (state.moving) LinearProgressIndicator(Modifier.fillMaxWidth())
        val canManage = rememberCanManageMedia()
        MediaAccessBanner(canManage)
        Hint(
            if (canManage) {
                "Android permite mover sin pedir confirmación (gestión de contenido multimedia activada)."
            } else if (selected.size > SystemBatches.SIZE) {
                "Android te va a pedir confirmación antes de mover, de a ${SystemBatches.SIZE} imágenes: " +
                    "aceptá cada aviso y se mueven todas juntas al final."
            } else {
                "Android te va a pedir confirmación antes de mover."
            },
        )
    }
}
