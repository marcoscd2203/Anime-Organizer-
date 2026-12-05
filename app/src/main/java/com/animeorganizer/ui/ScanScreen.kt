package com.animeorganizer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.animeorganizer.Organizer
import com.animeorganizer.data.AppSettings
import com.animeorganizer.ModelStatus
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.Confidence
import com.animeorganizer.data.ScanProgress
import com.animeorganizer.data.SearchMode
import com.animeorganizer.ui.theme.BrandGradient
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(state: UiState, vm: Organizer, onReview: (ReviewFilter) -> Unit) {
    val context = LocalContext.current

    // Permiso principal según la versión de Android.
    val fullPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE
    val requested = remember {
        if (Build.VERSION.SDK_INT >= 34) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else {
            arrayOf(fullPermission)
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        when {
            result[fullPermission] == true -> vm.startScan()
            result.values.any { it } -> {
                vm.showMessage("Acceso parcial: solo se analizan las imágenes que elegiste.")
                vm.startScan()
            }
            else -> vm.showMessage("Sin permiso para leer imágenes.")
        }
    }
    fun hasPermission() =
        ContextCompat.checkSelfPermission(context, fullPermission) == PackageManager.PERMISSION_GRANTED

    // Notificaciones: para ver el progreso con el teléfono bloqueado (opcional).
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    fun needsNotificationPermission() = Build.VERSION.SDK_INT >= 33 && !askedNotifications &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (hasPermission()) vm.startScan() else launcher.launch(requested)
    }

    fun begin() {
        when {
            needsNotificationPermission() -> {
                askedNotifications = true
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            hasPermission() -> vm.startScan()
            else -> launcher.launch(requested)
        }
    }

    // Sin restricciones de batería, Android no frena ni cierra la búsqueda en segundo plano.
    val power = remember { context.getSystemService(PowerManager::class.java) }
    var unrestricted by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
    }
    // Si ya hay permiso, se leen las carpetas para mostrar cuántas imágenes se van a revisar.
    LaunchedEffect(Unit) {
        if (state.folders == null && hasPermission()) vm.refreshFolders()
    }
    var showFolders by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Hero(state, onScan = { begin() }, onCancel = vm::cancelScan)

        if (state.model !is ModelStatus.Ready) ModelCard(state.model, onRetry = vm::loadModel)

        state.notice?.let { notice ->
            SectionCard("La app se había cerrado") {
                Text(notice)
                state.noticeDetails?.let { details ->
                    Hint("Si vuelve a pasar, copiá el detalle y pasámelo para corregirlo.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Anime Organizer", details))
                        }) { Text("Copiar detalle") }
                        TextButton(onClick = vm::dismissNotice) { Text("Entendido") }
                    }
                } ?: TextButton(onClick = vm::dismissNotice) { Text("Entendido") }
            }
        }

        if (!state.scanning) {
            SectionCard("Modo de búsqueda") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SearchMode.entries.forEachIndexed { i, mode ->
                        SegmentedButton(
                            selected = state.settings.searchMode == mode,
                            onClick = { vm.updateSettings { it.copy(searchMode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = SearchMode.entries.size),
                        ) { Text(mode.label) }
                    }
                }
                Hint(state.settings.searchMode.description)
                BatchSelector(state, vm)
            }

            SectionCard("Segundo plano") {
                if (unrestricted) {
                    Text("Listo: la búsqueda sigue aunque bloquees el teléfono o cierres la app.", fontWeight = FontWeight.Medium)
                    Hint("El progreso se ve en la notificación. Conviene dejar el celular cargando.")
                } else {
                    Text("Sigue con el teléfono bloqueado", fontWeight = FontWeight.Medium)
                    Hint(
                        "Para que Android no la frene ni la cierre (sobre todo en Samsung, Xiaomi o Motorola), " +
                            "permití que funcione sin restricciones de batería.",
                    )
                    Button(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                    .setData(Uri.parse("package:" + context.packageName)),
                            )
                        }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }) { Text("Permitir en segundo plano") }
                }
            }

            SectionCard("Dónde buscar") {
                val folders = state.folders
                if (folders == null) {
                    Hint("Todas las carpetas con imágenes, salvo las fotos de la cámara.")
                } else {
                    val excluded = folders.count { it.path in state.settings.excludedFolders }
                    Text(
                        "${(state.imagesToScan ?: 0).grouped()} imágenes en ${folders.size - excluded} carpetas",
                        fontWeight = FontWeight.Medium,
                    )
                    if (excluded > 0) Hint("$excluded carpetas excluidas. Menos carpetas = búsqueda más rápida.")
                }
                TextButton(onClick = {
                    if (state.folders == null) vm.refreshFolders()
                    if (hasPermission()) showFolders = true else launcher.launch(requested)
                }) { Text("Elegir carpetas") }
            }
        }

        // Recién encontradas
        AnimatedVisibility(state.candidates.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (state.scanning) "Recién encontradas" else "Encontradas",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                val recent = remember(state.candidates) { state.candidates.takeLast(20).reversed() }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(recent, key = { it.uri.toString() }) { c ->
                        Thumbnail(
                            c.uri, c.image.name,
                            Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onReview(ReviewFilter.ALL) },
                        )
                    }
                }
            }
        }

        // Resumen por confianza
        if (state.candidates.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Seguras", state.count(Confidence.SURE), confidenceColor(Confidence.SURE), Modifier.weight(1f)) {
                    onReview(ReviewFilter.ALL)
                }
                StatTile("Probables", state.count(Confidence.LIKELY), confidenceColor(Confidence.LIKELY), Modifier.weight(1f)) {
                    onReview(ReviewFilter.ALL)
                }
                StatTile("Dudosas", state.count(Confidence.DOUBTFUL), confidenceColor(Confidence.DOUBTFUL), Modifier.weight(1f)) {
                    onReview(ReviewFilter.ALL)
                }
                StatTile("Repetidas", state.duplicateCount, MaterialTheme.colorScheme.outline, Modifier.weight(1f)) {
                    onReview(ReviewFilter.DUPLICATES)
                }
            }
        }

        state.summary?.let { s ->
            SectionCard(if (s.cancelled) "Búsqueda cancelada" else "Última búsqueda") {
                if (s.cancelled) {
                    Text("Se conserva lo encontrado hasta ese momento.")
                } else {
                    Text("${s.scanned.grouped()} imágenes revisadas en ${formatDuration(s.seconds)}")
                    Hint("${s.analyzedByAi.grouped()} analizadas con la IA.")
                    if (s.skippedByFilter > 0) {
                        Hint("${s.skippedByFilter.grouped()} descartadas al instante por no tener los colores de los personajes.")
                    }
                    if (s.fromMemory > 0) {
                        Hint("${s.fromMemory.grouped()} ya estaban analizadas y se leyeron de memoria.")
                    }
                    if (s.excludedByFolder > 0) Hint("${s.excludedByFolder.grouped()} en carpetas excluidas.")
                    if (s.alreadyOrganized > 0) Hint("${s.alreadyOrganized.grouped()} ya estaban en la carpeta de destino.")
                    if (s.errors > 0) Hint("${s.errors.grouped()} no se pudieron leer.")
                }
                if (state.candidates.isNotEmpty()) {
                    Button(onClick = { onReview(ReviewFilter.ALL) }) { Text("Revisar resultados") }
                }
            }
        }

        // Qué se busca
        SectionCard("Qué se busca") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimeCharacter.entries.forEach { c ->
                    FilterChip(
                        selected = c in state.settings.enabled,
                        onClick = {
                            vm.updateSettings { s -> s.copy(enabled = if (c in s.enabled) s.enabled - c else s.enabled + c) }
                        },
                        label = { Text(c.displayName) },
                        leadingIcon = { CharacterDot(c, 10) },
                        enabled = !state.scanning,
                    )
                }
            }
            Hint(
                "Solas, juntas o con otros personajes. " +
                    (if (state.settings.useTraits) "También reconoce fan art, chibi y 3D por sus rasgos. " else "") +
                    "Confianza mínima: ${(state.settings.threshold * 100).roundToInt()} %.",
            )
        }
    }

    if (showFolders) {
        state.folders?.let { folders ->
            FolderDialog(
                folders = folders,
                excluded = state.settings.excludedFolders,
                onToggle = vm::setFolderIncluded,
                onAll = vm::setAllFoldersIncluded,
                onDismiss = { showFolders = false },
            )
        }
    }
}

@Composable
private fun Hero(state: UiState, onScan: () -> Unit, onCancel: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(BrandGradient)
            .padding(22.dp),
    ) {
        val progress = state.progress
        if (state.scanning && progress != null) {
            ScanningHero(progress, found = state.candidates.size, onCancel = onCancel)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (state.memoryCount > 0) "¿Imágenes nuevas?" else "Encontrá a Miku y Teto",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    if (state.memoryCount > 0) {
                        "Ya hay ${state.memoryCount.grouped()} imágenes analizadas en memoria: solo se revisan las nuevas."
                    } else {
                        "La IA revisa tu galería en el teléfono, sin Internet. Vas a poder revisar todo antes de mover nada."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.9f),
                )
                Button(
                    onClick = onScan,
                    enabled = state.model == ModelStatus.Ready && !state.moving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) {
                    Text(
                        if (state.memoryCount > 0) "Buscar de nuevo" else "Escanear galería",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanningHero(p: ScanProgress, found: Int, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(contentAlignment = Alignment.Center) {
            if (p.total > 0) {
                CircularProgressIndicator(
                    progress = { p.done.toFloat() / p.total },
                    modifier = Modifier.size(156.dp),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.25f),
                    strokeWidth = 10.dp,
                    gapSize = 0.dp,
                )
            } else {
                CircularProgressIndicator(Modifier.size(156.dp), color = Color.White, strokeWidth = 10.dp)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    found.grouped(),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text("encontradas", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.9f))
            }
        }
        Text(p.phase, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
        if (p.total > 0) {
            Text(
                "${p.done.grouped()} de ${p.total.grouped()}" +
                    (p.etaSeconds?.let { " · faltan ~${formatDuration(it)}" } ?: ""),
                color = Color.White.copy(alpha = 0.9f),
                textAlign = TextAlign.Center,
            )
            p.perSecond?.let { rate ->
                Text(
                    "${"%.1f".format(rate)} imágenes/s · ${p.analyzedByAi.grouped()} con IA · " +
                        "${p.skippedByFilter.grouped()} descartadas por color",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                )
            }
        }
        OutlinedButton(
            onClick = onCancel,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        ) { Text("Cancelar") }
    }
}

@Composable
private fun ModelCard(status: ModelStatus, onRetry: () -> Unit) {
    SectionCard {
        when (status) {
            is ModelStatus.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("  ${status.message}")
            }
            ModelStatus.Ready -> Unit
            is ModelStatus.Failed -> {
                Text("No se pudo cargar la IA: ${status.message}", color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text("Reintentar") }
            }
        }
    }
}

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Cuántas imágenes analiza la IA juntas en cada pasada. */
@Composable
fun BatchSelector(state: UiState, vm: Organizer) {
    // El modelo actual no da resultados iguales analizando varias juntas: va de a una.
    if (!state.batchSupported) return
    val options = AppSettings.BATCH_OPTIONS
    Text("Imágenes por vez", fontWeight = FontWeight.Medium)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, n ->
            SegmentedButton(
                selected = state.settings.batchSize == n,
                onClick = { vm.updateSettings { it.copy(batchSize = n) } },
                enabled = !state.scanning && n <= state.batchLimit,
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
            ) { Text("$n") }
        }
    }
    Hint(
        buildString {
            append("La IA analiza varias imágenes juntas en cada pasada. ")
            if (state.batch < state.settings.batchSize) {
                append("Ahora usa ${state.batch} por vez")
                append(if (state.batchLimit < state.settings.batchSize) " (límite de memoria de este celular)." else " (se redujo tras un cierre por memoria).")
            } else {
                append("Más imágenes por vez usa más memoria; si la app se cierra, se reduce sola.")
            }
        },
    )
}
