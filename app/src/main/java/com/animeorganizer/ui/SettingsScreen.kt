package com.animeorganizer.ui

import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.remember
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
import com.animeorganizer.Organizer
import com.animeorganizer.UiState
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.Confidence
import com.animeorganizer.data.SearchMode
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, vm: Organizer) {
    val s = state.settings
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Sensibilidad", icon = Icons.Outlined.Tune) {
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

        SectionCard("Personajes", icon = Icons.Outlined.Face) {
            AnimeCharacter.entries.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CharacterDot(c, 12)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.displayName)
                        Hint("Rasgos: ${c.traits.description}")
                        if (c.variants.isNotEmpty()) {
                            Hint("También reconoce: " + c.variants.joinToString(", ") { it.name })
                        }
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

        SectionCard("Reconocimiento inteligente", icon = Icons.Outlined.AutoAwesome) {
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

        SectionCard("Velocidad", icon = Icons.Outlined.Speed) {
            Text("Modo de búsqueda", fontWeight = FontWeight.Medium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SearchMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = s.searchMode == mode,
                        onClick = { vm.updateSettings { it.copy(searchMode = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(index = i, count = SearchMode.entries.size),
                    ) { Text(mode.label) }
                }
            }
            Hint(s.searchMode.description)
            BatchSelector(state, vm)
            state.engine?.let { engine ->
                Text("Motor de IA: $engine", fontWeight = FontWeight.Medium)
                Hint(
                    "Elegido automáticamente por ser el más rápido en este celular" +
                        (if (state.engineMs > 0) " (~${state.engineMs} ms por imagen, de a ${state.batch})." else ".") +
                        (if (state.engineThreads > 0) " Usa ${state.engineThreads} núcleos (${com.animeorganizer.ml.Cpu.describe()}) y analiza a ${state.engineSize} px." else ""),
                )
            }
        }

        SectionCard("Dónde se guardan", icon = Icons.Outlined.FolderOpen) {
            DestinationPicker(state, vm)
        }

        SectionCard("Memoria de escaneo", icon = Icons.Outlined.Memory) {
            Text(
                "${state.memoryCount.grouped()} imágenes analizadas guardadas",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Hint(
                "Gracias a esto, volver a escanear solo analiza las imágenes nuevas o modificadas. " +
                    "Se conserva al actualizar la app.",
            )
            val restore = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
            ) { uri -> uri?.let(vm::importMemory) }
            Hint(
                "Después de cada escaneo se guarda una copia en Descargas/Anime Organizer " +
                    "(memoria-de-escaneo.aomem). Si desinstalás la app, al volver a instalarla " +
                    "podés recuperar la memoria con \"Restaurar copia\".",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { restore.launch(arrayOf("*/*")) }, enabled = !state.scanning) {
                    Text("Restaurar copia")
                }
                OutlinedButton(onClick = vm::clearMemory, enabled = !state.scanning && state.memoryCount > 0) {
                    Text("Borrar memoria")
                }
            }
        }

        UpdatesCard()

        SectionCard("Acerca de", icon = Icons.Outlined.Info) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val version = remember {
                runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
            }
            Text("Anime Organizer ${version ?: ""}".trim())
            Hint(
                "IA: WD v1.4 ConvNext v2 (SmilingWolf, Apache-2.0), comprimida al compilar, con ONNX Runtime. Todo el análisis ocurre en " +
                    "el teléfono: ninguna imagen sale del dispositivo. Internet se usa solo para buscar actualizaciones en GitHub.",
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

/** Actualizaciones automáticas desde GitHub. */
@Composable
private fun UpdatesCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val updater = (context.applicationContext as com.animeorganizer.AnimeOrganizerApp).updater
    val u by updater.state.collectAsStateWithLifecycle()
    var canInstall by remember { androidx.compose.runtime.mutableStateOf(updater.canInstall()) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        canInstall = updater.canInstall()
    }
    // Progreso de la descarga (la hace Android en segundo plano).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            updater.pollProgress()
            kotlinx.coroutines.delay(1000)
        }
    }
    SectionCard("Actualizaciones", icon = Icons.Outlined.SystemUpdate, subtitle = "Versión instalada: ${updater.currentVersion}") {
        SwitchRow(
            title = "Actualizar sola",
            description = "Busca versiones nuevas en GitHub cada 30 minutos, las descarga y las instala. " +
                "Nunca durante una búsqueda.",
            checked = u.auto,
            onChange = updater::setAuto,
        )
        SwitchRow(
            title = "Solo con Wi-Fi",
            description = "La app pesa unos 220 MB: conviene no usar datos móviles.",
            checked = u.wifiOnly,
            onChange = updater::setWifiOnly,
        )
        if (!canInstall) {
            Banner(
                Icons.Outlined.Lock,
                "Android tiene que permitir que la app instale sus propias actualizaciones.",
            ) {
                TextButton(onClick = {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                            .setData(android.net.Uri.parse("package:${context.packageName}")),
                    )
                }) { Text("Permitir") }
            }
        }
        // Indicador: hay una versión nueva publicada y todavía no está lista para instalar.
        u.available?.takeIf { it != u.ready }?.let { version ->
            Banner(Icons.Outlined.SystemUpdate, "Versión $version disponible (tenés la ${updater.currentVersion}).") {
                if (!u.busy && !u.downloading) {
                    TextButton(onClick = updater::checkNow) { Text("Descargar") }
                }
            }
        }
        if (u.status.isNotBlank()) Text(u.status, style = MaterialTheme.typography.bodyMedium)
        u.progress?.let { p ->
            androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        }
        if (u.lastCheck > 0) {
            Hint(
                "Última revisión: " +
                    android.text.format.DateUtils.getRelativeTimeSpanString(u.lastCheck),
            )
        }
        u.ready?.let { version ->
            androidx.compose.material3.Button(
                onClick = { updater.installReady() },
                enabled = canInstall,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Instalar versión $version") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = updater::checkNow, enabled = !u.busy && !u.downloading) {
                Text(if (u.busy) "Buscando…" else "Buscar ahora")
            }
            if (u.downloading) {
                TextButton(onClick = updater::cancelDownload) { Text("Cancelar descarga") }
            }
        }
        Hint(
            "Solo instala versiones firmadas con la misma clave que esta. La instalación es la normal de " +
                "Android: se abre su pantalla de \"¿Querés actualizar esta app?\" y hay que tocar Actualizar.",
        )
    }
}
