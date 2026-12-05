package com.animeorganizer.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animeorganizer.AnimeOrganizerApp
import com.animeorganizer.Organizer
import com.animeorganizer.data.MediaRepository

enum class Tab(val label: String, val icon: ImageVector) {
    SCAN("Escanear", Icons.Filled.Search),
    REVIEW("Revisar", Icons.Filled.Star),
    ORGANIZE("Organizar", Icons.Filled.Done),
    STUDIO("Studio", Icons.Filled.Face),
    SETTINGS("Configurar", Icons.Filled.Settings),
}

@Composable
fun AppRoot(
    vm: Organizer = (LocalContext.current.applicationContext as AnimeOrganizerApp).organizer,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val studio = (LocalContext.current.applicationContext as AnimeOrganizerApp).studio
    val studioState by studio.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.SCAN) }
    var reviewFilter by rememberSaveable { mutableStateOf(ReviewFilter.ALL) }
    val snackbar = remember { SnackbarHostState() }
    val selectedCount = state.selectedCandidates.size

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    LaunchedEffect(studioState.report) {
        studioState.report?.let {
            snackbar.showSnackbar(it)
            studio.consumeReport()
        }
    }

    val subtitle = when (tab) {
        Tab.SCAN -> "Encontrá a Miku y Teto en tu galería"
        Tab.REVIEW -> "${state.candidates.size.grouped()} resultados · ${selectedCount.grouped()} marcadas"
        Tab.ORGANIZE -> "Destino: ${MediaRepository.TARGET_DISPLAY}"
        Tab.STUDIO -> "Imágenes de Anime Studio · ${studioState.images.size.grouped()}"
        Tab.SETTINGS -> "Ajustes del reconocimiento"
    }

    Scaffold(
        topBar = { BrandHeader(subtitle) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        label = { Text(t.label) },
                        icon = {
                            val count = when (t) {
                                Tab.REVIEW -> state.candidates.size
                                Tab.ORGANIZE -> selectedCount
                                else -> 0
                            }
                            BadgedBox(badge = { if (count > 0) Badge { Text(if (count > 999) "999+" else "$count") } }) {
                                Icon(t.icon, contentDescription = t.label)
                            }
                        },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "tab",
            ) { current ->
                when (current) {
                    Tab.SCAN -> ScanScreen(state, vm, onReview = { filter ->
                        reviewFilter = filter
                        tab = Tab.REVIEW
                    })
                    Tab.REVIEW -> ReviewScreen(
                        state, vm,
                        filter = reviewFilter,
                        onFilter = { reviewFilter = it },
                        onOrganize = { tab = Tab.ORGANIZE },
                        onScan = { tab = Tab.SCAN },
                    )
                    Tab.ORGANIZE -> OrganizeScreen(state, vm, onReview = { tab = Tab.REVIEW })
                    Tab.STUDIO -> StudioScreen(studioState, studio)
                    Tab.SETTINGS -> SettingsScreen(state, vm)
                }
            }
        }
    }
}
