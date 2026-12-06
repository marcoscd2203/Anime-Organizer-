package com.animeorganizer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeorganizer.Organizer
import com.animeorganizer.UiState
import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.MediaRepository

/**
 * Elegir la carpeta principal donde quedan todas las imágenes organizadas: adentro se crean
 * "Miku y Teto", "Anime Studio" y las carpetas del buscador.
 */
@Composable
fun DestinationPicker(state: UiState, vm: Organizer) {
    val base = state.settings.baseFolder
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val chosen = MediaRepository.baseFromTree(uri)
        if (chosen == null) {
            vm.showMessage("Android solo permite guardar imágenes dentro de Pictures o DCIM, en la memoria interna. Elegí una carpeta ahí.")
        } else if (chosen != base) {
            vm.updateSettings { it.copy(baseFolder = chosen) }
            vm.showMessage("Las imágenes organizadas van a quedar en ${chosen.trimEnd('/')}.")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Carpeta principal: ${base.trimEnd('/')}", fontWeight = FontWeight.Medium)
        Text(
            "Miku y Teto → ${base}Miku y Teto · Anime Studio → ${base}Anime Studio · " +
                "Buscador → ${base}<nombre que elijas>",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { runCatching { picker.launch(null) }.onFailure { vm.showMessage("No se pudo abrir el selector de carpetas.") } },
                enabled = !state.scanning && !state.moving,
            ) {
                Icon(Icons.Outlined.FolderOpen, null)
                Spacer(Modifier.width(8.dp))
                Text("Elegir carpeta")
            }
            if (base != AppSettings.DEFAULT_BASE) {
                TextButton(
                    onClick = { vm.updateSettings { it.copy(baseFolder = AppSettings.DEFAULT_BASE) } },
                    enabled = !state.scanning && !state.moving,
                ) { Text("Restablecer") }
            }
        }
        Hint("Las imágenes que ya moviste quedan donde están; las próximas van a la carpeta nueva.")
    }
}
