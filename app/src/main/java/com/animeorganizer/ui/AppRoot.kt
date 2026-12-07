package com.animeorganizer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Process
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import com.animeorganizer.ScanService
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.MaterialTheme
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

enum class Tab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    SCAN("Escanear", Icons.Outlined.ImageSearch, Icons.Filled.ImageSearch),
    REVIEW("Revisar", Icons.Outlined.PhotoLibrary, Icons.Filled.PhotoLibrary),
    ORGANIZE("Organizar", Icons.Outlined.FolderSpecial, Icons.Filled.FolderSpecial),
    STUDIO("Studio", Icons.Outlined.AutoAwesome, Icons.Filled.AutoAwesome),
    SETTINGS("Ajustes", Icons.Outlined.Tune, Icons.Filled.Tune),
}

@Composable
fun AppRoot(
    /** Aumenta cada vez que se abre la app desde el acceso directo "Papelera". */
    trashRequests: Int = 0,
    vm: Organizer = (LocalContext.current.applicationContext as AnimeOrganizerApp).organizer,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val studio = (LocalContext.current.applicationContext as AnimeOrganizerApp).studio
    val studioState by studio.state.collectAsStateWithLifecycle()
    val updater = (LocalContext.current.applicationContext as AnimeOrganizerApp).updater
    val updates by updater.state.collectAsStateWithLifecycle()
    // Hay una versión nueva publicada: se avisa arriba y en la pestaña Ajustes.
    val newVersion = updates.available
    var tab by rememberSaveable { mutableStateOf(Tab.SCAN) }
    var reviewFilter by rememberSaveable { mutableStateOf(ReviewFilter.ALL) }
    val snackbar = remember { SnackbarHostState() }
    val selectedCount = state.selectedCandidates.size
    val context = LocalContext.current
    val exitScope = rememberCoroutineScope()
    var showTrash by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }

    LaunchedEffect(trashRequests) { if (trashRequests > 0) showTrash = true }

    if (confirmExit) {
        val busy = state.moving || studioState.working
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            icon = { Icon(Icons.Outlined.PowerSettingsNew, null) },
            title = { Text("¿Salir de Anime Organizer?") },
            text = {
                Text(
                    when {
                        busy -> "Se están moviendo imágenes: esperá a que termine antes de salir."
                        state.scanning -> "Hay una búsqueda en curso: se cancela y se guarda lo analizado " +
                            "(la próxima búsqueda sigue desde ahí). La app se cierra por completo."
                        else -> "La app se cierra por completo y deja de ocupar memoria."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && !exiting,
                    onClick = {
                        exiting = true
                        exitScope.launch {
                            exitApp(context, vm)
                        }
                    },
                ) { Text(if (exiting) "Cerrando…" else "Salir") }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Cancelar") } },
        )
    }

    if (showTrash) {
        TrashScreen(onClose = { showTrash = false }, onChanged = { studio.load() })
        return
    }
    if (showSearch) {
        SearchScreen(onClose = { showSearch = false })
        return
    }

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
        Tab.SETTINGS -> newVersion?.let { "Versión $it disponible · ver Actualizaciones" }
            ?: "Sensibilidad, velocidad y memoria"
    }

    Scaffold(
        topBar = {
            BrandHeader(subtitle) {
                if (newVersion != null) {
                    IconButton(onClick = { tab = Tab.SETTINGS }) {
                        BadgedBox(badge = { Badge() }) {
                            Icon(
                                Icons.Outlined.SystemUpdate,
                                contentDescription = "Versión $newVersion disponible",
                                tint = Color.White,
                            )
                        }
                    }
                }
                IconButton(onClick = { showSearch = true }) {
                    Icon(Icons.Outlined.Search, contentDescription = "Buscar", tint = Color.White)
                }
                IconButton(onClick = { showTrash = true }) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Papelera", tint = Color.White)
                }
                IconButton(onClick = { confirmExit = true }) {
                    Icon(Icons.Outlined.PowerSettingsNew, contentDescription = "Salir", tint = Color.White)
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        label = { Text(t.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        icon = {
                            val count = when (t) {
                                Tab.REVIEW -> state.candidates.size
                                Tab.ORGANIZE -> selectedCount
                                else -> 0
                            }
                            val dot = t == Tab.SETTINGS && newVersion != null
                            BadgedBox(
                                badge = {
                                    when {
                                        count > 0 -> Badge { Text(if (count > 999) "999+" else "$count") }
                                        dot -> Badge()
                                    }
                                },
                            ) {
                                Icon(if (tab == t) t.selectedIcon else t.icon, contentDescription = t.label)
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
                transitionSpec = {
                    // Se desliza hacia el lado de la pestaña elegida.
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally { it / 6 * dir } + fadeIn()) togetherWith
                        (slideOutHorizontally { -it / 6 * dir } + fadeOut())
                },
                label = "tab",
            ) { current ->
                when (current) {
                    Tab.SCAN -> ScanScreen(state, vm, onReview = { filter ->
                        reviewFilter = filter
                        tab = Tab.REVIEW
                    }, onSearch = { showSearch = true })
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

/** Cierra la app por completo: búsqueda, servicio, notificación, pantalla y proceso. */
private suspend fun exitApp(context: Context, vm: Organizer) {
    vm.shutdown()
    context.stopService(Intent(context, ScanService::class.java))
    (context.findActivity())?.finishAndRemoveTask()
    // Sin proceso no queda nada en memoria ni en "Recientes".
    Process.killProcess(Process.myPid())
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
