package com.animeorganizer.ui

import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.animeorganizer.Studio
import com.animeorganizer.StudioSort
import com.animeorganizer.StudioState

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StudioScreen(state: StudioState, studio: Studio) {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE
    fun hasPermission() =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) studio.load()
    }
    var nextBatch by remember { mutableStateOf<IntentSenderRequest?>(null) }
    val systemLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        // Con muchas imágenes el permiso se pide en bloques: se abre el siguiente.
        nextBatch = studio.onSystemResult(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(nextBatch) {
        nextBatch?.let { systemLauncher.launch(it) }
        nextBatch = null
    }
    var showSources by rememberSaveable { mutableStateOf(false) }
    val tick = rememberTick()
    var preview by remember { mutableStateOf<com.animeorganizer.data.MediaImage?>(null) }

    LaunchedEffect(Unit) {
        if (!state.loaded && hasPermission()) studio.load()
    }

    if (!state.loaded) {
        if (state.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            EmptyState(
                "Imágenes de Anime Studio",
                "Buscá, ordená, organizá o eliminá las imágenes creadas por Anime Studio. Necesito permiso para ver tus fotos.",
                icon = Icons.Outlined.AutoAwesome,
            ) {
                Button(onClick = { if (hasPermission()) studio.load() else permissionLauncher.launch(permission) }) {
                    Text("Buscar imágenes")
                }
            }
        }
        return
    }

    preview?.let { image ->
        StudioPreview(image, selected = image.uri in state.selected, onToggle = { studio.toggle(image.uri) }) {
            preview = null
        }
    }

    val visible = state.visible
    val detected = state.sources.filter { it.looksLikeAnimeStudio }

    Column(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(110.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SectionCard("Origen de las imágenes", icon = Icons.Outlined.Apps) {
                    val chosenLabels = state.sources.filter { it.id in state.chosen }.map { it.label }
                    Text(
                        when {
                            chosenLabels.isNotEmpty() -> chosenLabels.joinToString(" · ")
                            detected.isEmpty() -> "No encontré imágenes con el nombre \"Anime Studio\". Elegí a mano la app o carpeta donde se guardan."
                            else -> "Ninguna fuente elegida."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showSources = !showSources }) {
                            Icon(if (showSources) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (showSources) "Ocultar fuentes" else "Elegir fuentes")
                        }
                        TextButton(onClick = { studio.load() }) {
                            Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Actualizar")
                        }
                    }
                    if (showSources) {
                        state.sources.forEach { source ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .clickable { studio.toggleSource(source.id) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = source.id in state.chosen, onCheckedChange = { studio.toggleSource(source.id) })
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        source.label,
                                        fontWeight = if (source.looksLikeAnimeStudio) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        (if (source.looksLikeAnimeStudio) "Anime Studio · " else "") +
                                            "${source.detail} · ${source.count.grouped()} imágenes",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = studio::setQuery,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        placeholder = { Text("Buscar por nombre") },
                        supportingText = { Text("Tocá para marcar · mantené apretado para ver en grande") },
                        shape = RoundedCornerShape(16.dp),
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioSort.entries.forEach { sort ->
                            FilterChip(
                                selected = state.sort == sort,
                                onClick = { studio.setSort(sort) },
                                label = { Text(sort.label) },
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${visible.size.grouped()} imágenes · ${state.selected.size.grouped()} marcadas",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        val allSelected = visible.isNotEmpty() && visible.all { it.uri in state.selected }
                        TextButton(onClick = { studio.selectVisible(!allSelected) }, enabled = visible.isNotEmpty()) {
                            Text(if (allSelected) "Ninguna" else "Todas")
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        if (state.chosen.isEmpty()) "Elegí una fuente para ver sus imágenes."
                        else "No hay imágenes que coincidan.",
                        modifier = Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(visible, key = { it.uri.toString() }) { image ->
                val selected = image.uri in state.selected
                Column(
                    Modifier.clip(RoundedCornerShape(14.dp)).combinedClickable(
                        onClick = {
                            tick()
                            studio.toggle(image.uri)
                        },
                        onLongClick = { preview = image },
                    ),
                ) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)).then(
                            if (selected) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(14.dp))
                            else Modifier,
                        ),
                    ) {
                        Thumbnail(image.uri, image.name, Modifier.fillMaxSize(), alpha = if (selected) 0.75f else 1f)
                        if (selected) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = "Marcada",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
                                    .background(Color.White, CircleShape),
                            )
                        }
                    }
                    Text(
                        image.name,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                    Text(
                        DateFormat.getDateFormat(context).format(image.dateModified * 1000) + " · " +
                            Formatter.formatShortFileSize(context, image.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        if (state.selected.isNotEmpty() || state.working) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shadowElevation = 12.dp,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (state.working) "Moviendo…"
                        else "${state.selected.size.grouped()} marcadas · ${Formatter.formatShortFileSize(context, state.selectedBytes)}",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    MediaAccessBanner(rememberCanManageMedia())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { studio.prepareMove()?.let { systemLauncher.launch(it) } },
                            enabled = !state.working,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.FolderSpecial, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Mover a ${Studio.TARGET_DISPLAY}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = { studio.prepareTrash()?.let { systemLauncher.launch(it) } },
                            enabled = !state.working,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(" Eliminar")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioPreview(
    image: com.animeorganizer.data.MediaImage,
    selected: Boolean,
    onToggle: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding(), contentAlignment = Alignment.Center) {
                    val full = rememberFullImage(image.uri)
                    if (full != null) {
                        ZoomableImage(full, image.name)
                    } else {
                        CircularProgressIndicator()
                    }
                }
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        image.name, color = Color.White, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Button(onClick = onToggle) { Text(if (selected) "Desmarcar" else "Marcar") }
                    TextButton(onClick = onDismiss) { Text("Cerrar", color = Color.White) }
                }
            }
        }
    }
}
