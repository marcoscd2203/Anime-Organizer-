package com.animeorganizer.ui

import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.result.IntentSenderRequest
import android.app.Activity
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeorganizer.Organizer
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.Candidate
import com.animeorganizer.data.Confidence
import com.animeorganizer.data.DuplicateKind

enum class ReviewFilter(val label: String) {
    ALL("Todas"),
    MIKU("Miku"),
    TETO("Teto"),
    BOTH("Juntas"),
    DUPLICATES("Repetidas"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(
    state: UiState,
    vm: Organizer,
    filter: ReviewFilter,
    onFilter: (ReviewFilter) -> Unit,
    onOrganize: () -> Unit,
    onScan: () -> Unit,
) {
    if (state.candidates.isEmpty()) {
        if (state.scanning) {
            EmptyState("Buscando…", "Las coincidencias van a aparecer acá a medida que se encuentren.")
        } else {
            EmptyState("Sin resultados todavía", "Escaneá tu galería para encontrar a Miku y Teto.") {
                Button(onClick = onScan) { Text("Ir a Escanear") }
            }
        }
        return
    }

    val threshold = state.settings.threshold
    val visible = remember(state.candidates, filter, threshold) {
        state.candidates
            .filter { c ->
                val miku = c.score(AnimeCharacter.MIKU) >= threshold
                val teto = c.score(AnimeCharacter.TETO) >= threshold
                when (filter) {
                    ReviewFilter.ALL -> true
                    ReviewFilter.MIKU -> miku
                    ReviewFilter.TETO -> teto
                    ReviewFilter.BOTH -> miku && teto
                    ReviewFilter.DUPLICATES -> c.duplicate != DuplicateKind.NONE
                }
            }
            // Primero las más seguras.
            .sortedWith(compareBy<Candidate> { it.confidence.ordinal }.thenByDescending { best(it) })
    }
    val sections = remember(visible) { visible.groupBy { it.confidence } }
    val counts = remember(state.candidates, threshold) {
        ReviewFilter.entries.associateWith { f ->
            state.candidates.count { c ->
                val miku = c.score(AnimeCharacter.MIKU) >= threshold
                val teto = c.score(AnimeCharacter.TETO) >= threshold
                when (f) {
                    ReviewFilter.ALL -> true
                    ReviewFilter.MIKU -> miku
                    ReviewFilter.TETO -> teto
                    ReviewFilter.BOTH -> miku && teto
                    ReviewFilter.DUPLICATES -> c.duplicate != DuplicateKind.NONE
                }
            }
        }
    }
    val tick = rememberTick()
    var viewerStart by rememberSaveable { mutableStateOf<Int?>(null) }
    var nextBatch by remember { mutableStateOf<IntentSenderRequest?>(null) }
    val trashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        // Con muchas imágenes el permiso se pide en bloques: se abre el siguiente.
        nextBatch = vm.onWriteResult(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(nextBatch) {
        nextBatch?.let { trashLauncher.launch(it) }
        nextBatch = null
    }
    val selectedCount = state.selectedCandidates.size

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReviewFilter.entries.forEach { f ->
                    val dot = when (f) {
                        ReviewFilter.MIKU -> AnimeCharacter.MIKU
                        ReviewFilter.TETO -> AnimeCharacter.TETO
                        else -> null
                    }
                    val icon: (@Composable () -> Unit)? = dot?.let { ch -> @Composable { CharacterDot(ch, 8) } }
                    FilterChip(
                        selected = filter == f,
                        onClick = { onFilter(f) },
                        label = { Text("${f.label} · ${(counts[f] ?: 0).grouped()}") },
                        leadingIcon = icon,
                    )
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 112.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (visible.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Hint("No hay imágenes con este filtro.")
                    }
                } else if (filter == ReviewFilter.DUPLICATES) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Hint("Copias de imágenes que ya tenés. Marcalas y tocá Eliminar para mandarlas a la papelera.")
                    }
                }
                Confidence.entries.forEach { confidence ->
                    val items = sections[confidence].orEmpty()
                    if (items.isEmpty()) return@forEach
                    item(key = "header-${confidence.name}", span = { GridItemSpan(maxLineSpan) }) {
                        SectionHeader(
                            confidence, items.size,
                            allSelected = items.all { it.uri in state.selected },
                            onSelectAll = { value -> vm.select(items, value) },
                        )
                    }
                    items(items, key = { it.uri.toString() }) { c ->
                        CandidateCard(
                            c,
                            selected = c.uri in state.selected,
                            threshold = threshold,
                            onToggle = {
                                tick()
                                vm.toggle(c.uri)
                            },
                            onOpen = { viewerStart = visible.indexOf(c) },
                        )
                    }
                }
            }
        }

        // Barra flotante de selección
        AnimatedVisibility(
            visible = selectedCount > 0,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            ) {
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${selectedCount.grouped()} marcadas", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { vm.select(visible, false) }) {
                        Icon(Icons.Outlined.Close, "Desmarcar todo", tint = MaterialTheme.colorScheme.inverseOnSurface)
                    }
                    IconButton(onClick = { vm.prepareTrash()?.let { trashLauncher.launch(it) } }) {
                        Icon(Icons.Outlined.Delete, "Enviar a la papelera", tint = MaterialTheme.colorScheme.inverseOnSurface)
                    }
                    Button(onClick = onOrganize) {
                        Icon(Icons.Filled.FolderSpecial, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Organizar")
                    }
                }
            }
        }
    }

    viewerStart?.let { start ->
        ImageViewer(
            items = visible,
            startIndex = start.coerceIn(0, (visible.size - 1).coerceAtLeast(0)),
            selected = state.selected,
            threshold = threshold,
            onToggle = { uri: Uri -> vm.toggle(uri) },
            onDismiss = { viewerStart = null },
        )
    }
}

private fun best(c: Candidate) = AnimeCharacter.entries.maxOf { c.score(it) }

@Composable
private fun SectionHeader(confidence: Confidence, count: Int, allSelected: Boolean, onSelectAll: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(confidenceColor(confidence)))
                Text(
                    "${confidence.title} · ${count.grouped()}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Hint(confidence.description)
        }
        TextButton(onClick = { onSelectAll(!allSelected) }) {
            Text(if (allSelected) "Desmarcar" else "Marcar todas")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CandidateCard(
    c: Candidate,
    selected: Boolean,
    threshold: Float,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    Card(
        onClick = onOpen,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            if (selected) 3.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Box {
            Thumbnail(
                c.uri, c.image.name,
                Modifier.fillMaxWidth().aspectRatio(1f),
                alpha = if (selected) 1f else 0.82f,
            )
            // Casilla para marcar sin abrir el visor
            Surface(
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.35f),
                border = BorderStroke(2.dp, Color.White),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggle),
            ) {
                if (selected) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = "Marcada",
                        tint = Color.White,
                        modifier = Modifier.padding(4.dp),
                    )
                }
            }
            Column(
                Modifier.align(Alignment.BottomStart).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (c.duplicate) {
                    DuplicateKind.EXACT -> Pill("Repetida", MaterialTheme.colorScheme.tertiaryContainer)
                    DuplicateKind.SIMILAR -> Pill("Casi igual", MaterialTheme.colorScheme.tertiaryContainer)
                    DuplicateKind.NONE -> Unit
                }
                variantNames(c).forEach { Pill(it, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer) }
                if (c.image.isGif) Pill("GIF", MaterialTheme.colorScheme.surfaceContainerHigh)
            }
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            AnimeCharacter.entries.forEach { ch -> ScoreBar(ch, c.evidence(ch), threshold) }
            Text(
                c.image.name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
