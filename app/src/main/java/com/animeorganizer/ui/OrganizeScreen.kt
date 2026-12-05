package com.animeorganizer.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeorganizer.MainViewModel
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.DuplicateKind
import com.animeorganizer.data.MediaRepository

@Composable
fun OrganizeScreen(state: UiState, vm: MainViewModel) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onWriteResult(it.resultCode == Activity.RESULT_OK)
    }
    val selected = state.selectedCandidates
    val threshold = state.settings.threshold
    val duplicates = selected.count { it.duplicate != DuplicateKind.NONE }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Destino") {
            Text(MediaRepository.TARGET_DISPLAY, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Se mueve el archivo original: no se copia ni se recomprime, así que conserva " +
                    "resolución, calidad y formato. Las imágenes desaparecen de su carpeta anterior.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard("Selección") {
            Text("${selected.size} imágenes marcadas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            AnimeCharacter.entries.forEach { c ->
                Text("Con ${c.shortName}: ${selected.count { it.score(c) >= threshold }}")
            }
            if (duplicates > 0) {
                Text(
                    "Atención: incluye $duplicates posibles duplicados.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Button(
            onClick = { vm.prepareMove()?.let { launcher.launch(it) } },
            enabled = selected.isNotEmpty() && !state.moving && !state.scanning,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().height(60.dp),
        ) {
            Text("Mover ${selected.size} imágenes", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "Android va a pedir tu confirmación antes de mover.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.moving) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.moveReport?.let { r ->
            SectionCard("Resultado") {
                Text("Movidas: ${r.moved}", fontWeight = FontWeight.Bold)
                if (r.failed > 0) Text("No se pudieron mover: ${r.failed}", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
