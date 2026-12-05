package com.animeorganizer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeorganizer.MainViewModel
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.Candidate
import com.animeorganizer.data.DuplicateKind

enum class ReviewFilter(val label: String) {
    ALL("Todas"),
    MIKU("Miku"),
    TETO("Teto"),
    BOTH("Juntas"),
    DUPLICATES("Duplicadas"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(state: UiState, vm: MainViewModel, onOrganize: () -> Unit) {
    if (state.candidates.isEmpty()) {
        EmptyState(
            if (state.scanning) "Buscando… las coincidencias van a aparecer acá."
            else "Todavía no hay resultados.\nEscaneá desde la pestaña Escanear.",
        )
        return
    }
    var filter by rememberSaveable { mutableStateOf(ReviewFilter.ALL) }
    val threshold = state.settings.threshold
    val visible = remember(state.candidates, filter, threshold) {
        state.candidates.filter { c ->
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
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReviewFilter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${state.selected.size} de ${state.candidates.size} marcadas",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.select(visible, true) }) { Text("Marcar todas") }
            TextButton(onClick = { vm.select(visible, false) }) { Text("Ninguna") }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 120.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(visible, key = { it.image.uri.toString() }) { c ->
                CandidateCard(c, selected = c.image.uri in state.selected, threshold = threshold) {
                    vm.toggle(c.image.uri)
                }
            }
        }
        if (state.selected.isNotEmpty()) {
            Button(
                onClick = onOrganize,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text("Continuar con ${state.selected.size} imágenes") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CandidateCard(c: Candidate, selected: Boolean, threshold: Float, onToggle: () -> Unit) {
    Card(
        onClick = onToggle,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(3.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Box {
            Image(
                bitmap = c.thumbnail,
                contentDescription = c.image.name,
                contentScale = ContentScale.Crop,
                alpha = if (selected) 1f else 0.55f,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            )
            if (selected) {
                Surface(shape = CircleShape, color = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = "Marcada",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (c.duplicate != DuplicateKind.NONE) {
                    Tag(if (c.duplicate == DuplicateKind.EXACT) "Duplicada" else "Muy parecida", MaterialTheme.colorScheme.tertiaryContainer)
                }
                if (c.image.isGif) Tag("GIF · ${c.framesAnalyzed} fotog.", MaterialTheme.colorScheme.surfaceContainerHigh)
            }
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            AnimeCharacter.entries.forEach { ch ->
                ScoreBar(ch, c.score(ch), highlighted = c.score(ch) >= threshold)
            }
            Spacer(Modifier.size(2.dp))
            Text(c.image.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            c.duplicateOf?.let {
                Text(
                    "Igual a: $it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Surface(color = color, shape = RoundedCornerShape(8.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}
