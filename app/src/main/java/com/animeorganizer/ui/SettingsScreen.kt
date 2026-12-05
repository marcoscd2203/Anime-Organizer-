package com.animeorganizer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeorganizer.MainViewModel
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.Confidence
import com.animeorganizer.data.DeepMode
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel) {
    val s = state.settings
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Sensibilidad") {
            Text("Confianza mínima: ${(s.threshold * 100).roundToInt()} %", fontWeight = FontWeight.Medium)
            Slider(
                value = s.threshold,
                onValueChange = { v -> vm.updateSettings { it.copy(threshold = (v * 20).roundToInt() / 20f) } },
                valueRange = 0.20f..0.95f,
                steps = 14,
            )
            if (state.memoryCount > 0 && !state.scanning) {
                // Se recalcula al instante con lo que ya se analizó.
                Text(
                    "Con este valor: ${state.candidates.size.grouped()} resultados " +
                        "(${state.count(Confidence.SURE)} seguras · ${state.count(Confidence.LIKELY)} probables · " +
                        "${state.count(Confidence.DOUBTFUL)} dudosas)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Hint("Más bajo: encuentra más, con más errores. Más alto: solo imágenes muy claras. Recomendado: 50–70 %.")
        }

        SectionCard("Personajes") {
            AnimeCharacter.entries.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CharacterDot(c, 12)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.displayName)
                        Hint("Rasgos: ${c.traits.description}")
                    }
                    Switch(
                        checked = c in s.enabled,
                        onCheckedChange = { on ->
                            vm.updateSettings { it.copy(enabled = if (on) it.enabled + c else it.enabled - c) }
                        },
                    )
                }
            }
        }

        SectionCard("Reconocimiento inteligente") {
            SwitchRow(
                title = "Reconocer por rasgos",
                description = "Encuentra fan art, chibi y 3D aunque la IA no identifique al personaje por su nombre. " +
                    "Estas coincidencias se marcan con ≈ y nunca cuentan como seguras.",
                checked = s.useTraits,
                onChange = { on -> vm.updateSettings { it.copy(useTraits = on) } },
            )
            SwitchRow(
                title = "Mostrar dudosas",
                description = "Muestra aparte las imágenes que quedaron cerca del umbral, sin marcarlas.",
                checked = s.showDoubtful,
                onChange = { on -> vm.updateSettings { it.copy(showDoubtful = on) } },
            )
        }

        SectionCard("Análisis de recortes") {
            Hint("Ayuda a encontrar personajes pequeños o en grupos.")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                DeepMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = s.deepMode == mode,
                        onClick = { vm.updateSettings { it.copy(deepMode = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(index = i, count = DeepMode.entries.size),
                    ) { Text(mode.label) }
                }
            }
            Hint(s.deepMode.description)
            Text("Fotogramas por GIF: ${s.gifFrames}", fontWeight = FontWeight.Medium)
            Slider(
                value = s.gifFrames.toFloat(),
                onValueChange = { v -> vm.updateSettings { it.copy(gifFrames = v.roundToInt()) } },
                valueRange = 1f..12f,
                steps = 10,
            )
            Hint("Se analizan fotogramas repartidos a lo largo de la animación. Aplica a imágenes nuevas.")
        }

        SectionCard("Memoria de escaneo") {
            Text("${state.memoryCount.grouped()} imágenes analizadas guardadas")
            Hint("Gracias a esto, volver a escanear solo analiza las imágenes nuevas o modificadas.")
            OutlinedButton(onClick = vm::clearMemory, enabled = !state.scanning && state.memoryCount > 0) {
                Text("Borrar y analizar todo de nuevo")
            }
        }

        SectionCard("Acerca de") {
            Text("Anime Organizer 0.4.3")
            Hint(
                "IA: WD v1.4 ConvNext v2 (SmilingWolf, Apache-2.0), comprimida al compilar, con ONNX Runtime. Todo el análisis ocurre en " +
                    "el teléfono: la app no tiene permiso de Internet y ninguna imagen sale del dispositivo.",
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Hint(description)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
