package com.animeorganizer.ui

import android.app.Activity
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.SystemBatches
import com.animeorganizer.data.TrashedImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Papelera de Android: lo que la app (u otra app) mandó a la papelera. Se puede restaurar a su
 * carpeta o borrar para siempre; Android las borra solas cuando vence el plazo (~30 días).
 */
@Composable
fun TrashScreen(onClose: () -> Unit, onChanged: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var items by remember { mutableStateOf<List<TrashedImage>?>(null) }
    var selected by remember { mutableStateOf(emptySet<Uri>()) }
    var reload by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val tick = rememberTick()

    LaunchedEffect(reload) {
        val list = withContext(Dispatchers.IO) {
            runCatching { MediaRepository.queryTrashed(context) }.getOrDefault(emptyList())
        }
        items = list
        val uris = list.map { it.uri }.toSet()
        selected = selected.filter { it in uris }.toSet()
    }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            message = null
        }
    }

    // Restaurar o borrar: Android pide permiso en bloques (o lo aprueba solo con
    // "Gestión de contenido multimedia" activada).
    var pending by remember { mutableStateOf<Pair<Boolean, SystemBatches<TrashedImage>>?>(null) }
    var nextBatch by remember { mutableStateOf<IntentSenderRequest?>(null) }
    fun requestFor(restore: Boolean, b: SystemBatches<TrashedImage>): IntentSenderRequest {
        val request = MediaRepository.trashActionRequest(context, b.current()!!, restore)
        return IntentSenderRequest.Builder(request.intentSender).build()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val (restore, b) = pending ?: return@rememberLauncherForActivityResult
        if (b.onResult(res.resultCode == Activity.RESULT_OK)) {
            nextBatch = requestFor(restore, b)
            return@rememberLauncherForActivityResult
        }
        pending = null
        val n = b.granted.size
        message = when {
            n == 0 -> "Operación cancelada."
            restore -> "${n.grouped()} imágenes restauradas a su carpeta."
            else -> "${n.grouped()} imágenes eliminadas para siempre."
        }
        if (n > 0) {
            reload++
            onChanged()
        }
    }
    LaunchedEffect(nextBatch) {
        nextBatch?.let { launcher.launch(it) }
        nextBatch = null
    }
    fun start(restore: Boolean) {
        val chosen = items.orEmpty().filter { it.uri in selected }
        if (chosen.isEmpty()) return
        val b = SystemBatches(chosen) { it.uri }
        pending = restore to b
        launcher.launch(requestFor(restore, b))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Filled.DeleteForever, null) },
            title = { Text("¿Eliminar para siempre?") },
            text = { Text("Se borran ${selected.size.grouped()} imágenes del teléfono. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    start(restore = false)
                }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }

    val list = items
    val bytes = list.orEmpty().filter { it.uri in selected }.sumOf { it.sizeBytes }
    Scaffold(
        topBar = {
            BrandHeader(
                subtitle = when {
                    list == null -> "Cargando…"
                    selected.isNotEmpty() -> "${selected.size.grouped()} marcadas · ${Formatter.formatShortFileSize(context, bytes)}"
                    else -> "${list.size.grouped()} imágenes · se borran solas a los ~30 días"
                },
                title = "Papelera",
                navigation = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = Color.White)
                    }
                },
            ) {
                if (!list.isNullOrEmpty()) {
                    TextButton(onClick = {
                        selected = if (selected.size == list.size) emptySet() else list.map { it.uri }.toSet()
                    }) {
                        Text(if (selected.size == list.size) "Ninguna" else "Todas", color = Color.White)
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (selected.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 12.dp,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = { start(restore = true) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.RestoreFromTrash, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Restaurar")
                        }
                        Button(
                            onClick = { confirmDelete = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        ) {
                            Icon(Icons.Filled.DeleteForever, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Eliminar")
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> EmptyState(
                    "La papelera está vacía",
                    "Acá aparecen las imágenes enviadas a la papelera desde Revisar o Studio. " +
                        "Android las guarda unos 30 días antes de borrarlas.",
                    icon = Icons.Outlined.Delete,
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(108.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(list, key = { it.uri.toString() }) { item ->
                        TrashTile(item, item.uri in selected) {
                            tick()
                            selected = if (item.uri in selected) selected - item.uri else selected + item.uri
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashTile(item: TrashedImage, checked: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(shape)
            .then(if (checked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .clickable(onClick = onClick),
    ) {
        Thumbnail(item.uri, item.name, Modifier.fillMaxSize(), alpha = if (checked) 0.75f else 1f)
        val days = ((item.expiresAt * 1000 - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
        Text(
            if (days == 0L) "hoy" else "$days d",
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
        if (checked) {
            Icon(
                Icons.Filled.CheckCircle, null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .background(Color.White, RoundedCornerShape(50))
                    .size(22.dp),
            )
        }
    }
}
