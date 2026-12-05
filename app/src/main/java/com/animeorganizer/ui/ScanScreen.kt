package com.animeorganizer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.animeorganizer.MainViewModel
import com.animeorganizer.ModelStatus
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import kotlin.math.roundToInt

@Composable
fun ScanScreen(state: UiState, vm: MainViewModel, onReview: () -> Unit) {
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
                vm.showMessage("Acceso parcial: solo se analizarán las imágenes que elegiste.")
                vm.startScan()
            }
            else -> vm.showMessage("Sin permiso para leer imágenes.")
        }
    }
    fun begin() {
        val granted = ContextCompat.checkSelfPermission(context, fullPermission) == PackageManager.PERMISSION_GRANTED
        if (granted) vm.startScan() else launcher.launch(requested)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ModelCard(state.model, onRetry = vm::loadModel)

        SectionCard("Qué se busca") {
            AnimeCharacter.entries.forEach { c ->
                val on = c in state.settings.enabled
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CharacterDot(c, 12)
                    Spacer(Modifier.width(10.dp))
                    Text(c.displayName, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Text(
                        if (on) "Activada" else "Desactivada",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                "Solas, juntas o con otros personajes. Confianza mínima: " +
                    "${(state.settings.threshold * 100).roundToInt()} %" +
                    if (state.settings.deepScan) " · análisis profundo" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Button(
            onClick = { begin() },
            enabled = state.model == ModelStatus.Ready && !state.scanning && !state.moving,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().height(60.dp),
        ) {
            Text("Escanear imágenes", style = MaterialTheme.typography.titleMedium)
        }

        state.progress?.takeIf { state.scanning }?.let { p ->
            SectionCard(p.phase) {
                if (p.total > 0) {
                    LinearProgressIndicator(
                        progress = { p.done.toFloat() / p.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${p.done} de ${p.total} · ${p.found} encontradas")
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                OutlinedButton(onClick = vm::cancelScan) { Text("Cancelar") }
            }
        }

        state.summary?.let { s ->
            SectionCard(if (s.cancelled) "Escaneo cancelado" else "Escaneo terminado") {
                Text("Encontradas: ${s.found}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (!s.cancelled) {
                    Text("Imágenes analizadas: ${s.scanned}")
                    if (s.alreadyOrganized > 0) Text("Ya estaban en la carpeta: ${s.alreadyOrganized}")
                    if (s.errors > 0) Text("No se pudieron leer: ${s.errors}")
                }
                if (s.found > 0) Button(onClick = onReview) { Text("Revisar resultados") }
            }
        }
    }
}

@Composable
private fun ModelCard(status: ModelStatus, onRetry: () -> Unit) {
    SectionCard("Reconocimiento") {
        when (status) {
            ModelStatus.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Preparando el modelo… la primera vez puede tardar un minuto.")
            }
            ModelStatus.Ready -> Text("Listo. Todo se analiza en el teléfono, sin Internet.")
            is ModelStatus.Failed -> {
                Text("No se pudo cargar el modelo: ${status.message}", color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text("Reintentar") }
            }
        }
    }
}
