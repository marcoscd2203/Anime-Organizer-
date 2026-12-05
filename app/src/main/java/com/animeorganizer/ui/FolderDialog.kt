package com.animeorganizer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeorganizer.data.FolderInfo

/** Elegir en qué carpetas buscar. Menos carpetas = búsqueda más rápida. */
@Composable
fun FolderDialog(
    folders: List<FolderInfo>,
    excluded: Set<String>,
    onToggle: (String, Boolean) -> Unit,
    onAll: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val included = folders.filter { it.path !in excluded }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dónde buscar") },
        text = {
            Column {
                Hint(
                    "${included.sumOf { it.count }.grouped()} imágenes en ${included.size} de ${folders.size} carpetas. " +
                        "Las fotos de la cámara (DCIM) empiezan excluidas porque casi nunca tienen anime.",
                )
                Row {
                    TextButton(onClick = { onAll(true) }) { Text("Todas") }
                    TextButton(onClick = { onAll(false) }) { Text("Ninguna") }
                }
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(folders, key = { it.path }) { f ->
                        val on = f.path !in excluded
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onToggle(f.path, !on) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = { onToggle(f.path, it) })
                            Column(Modifier.weight(1f)) {
                                Text(f.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${f.count.grouped()} imágenes" + if (f.isCamera) " · cámara" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
}
