package com.animeorganizer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import kotlin.math.roundToInt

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
            Hint(
                "Más bajo: encuentra más imágenes, pero también más errores. " +
                    "Más alto: solo imágenes muy claras. Recomendado: 50–70 %.",
            )
        }

        SectionCard("Personajes") {
            AnimeCharacter.entries.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CharacterDot(c, 12)
                    Spacer(Modifier.width(10.dp))
                    Text(c.displayName, Modifier.weight(1f))
                    Switch(
                        checked = c in s.enabled,
                        onCheckedChange = { on ->
                            vm.updateSettings { it.copy(enabled = if (on) it.enabled + c else it.enabled - c) }
                        },
                    )
                }
            }
        }

        SectionCard("Análisis") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Análisis profundo", fontWeight = FontWeight.Medium)
                    Hint("Si no lo encuentra en la imagen completa, revisa 5 recortes. Mejor para grupos, hasta 6 veces más lento.")
                }
                Switch(checked = s.deepScan, onCheckedChange = { on -> vm.updateSettings { it.copy(deepScan = on) } })
            }
            Text("Fotogramas por GIF: ${s.gifFrames}", fontWeight = FontWeight.Medium)
            Slider(
                value = s.gifFrames.toFloat(),
                onValueChange = { v -> vm.updateSettings { it.copy(gifFrames = v.roundToInt()) } },
                valueRange = 1f..12f,
                steps = 10,
            )
            Hint("Se analizan fotogramas repartidos a lo largo de la animación.")
        }

        SectionCard("Acerca de") {
            Text("Anime Organizer 0.3")
            Hint(
                "Modelo: WD v1.4 ConvNext v2 (SmilingWolf, Apache-2.0) con ONNX Runtime. " +
                    "Todo el análisis ocurre en el teléfono: la app no tiene permiso de Internet " +
                    "y ninguna imagen sale del dispositivo.",
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
