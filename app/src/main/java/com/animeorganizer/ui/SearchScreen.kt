package com.animeorganizer.ui

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.MediaStore
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animeorganizer.AnimeOrganizerApp
import com.animeorganizer.ModelStatus
import com.animeorganizer.data.MediaImage
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.SystemBatches
import com.animeorganizer.search.SearchController
import com.animeorganizer.search.Term
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val EXAMPLES = listOf(
    "frieren", "hatsune miku", "chica de pelo rosa con paraguas", "orejas de gato",
    "ojos rojos y pelo blanco", "genshin impact", "lluvia de noche", "miku sin twintails",
)

/** Buscador: cualquier personaje o descripción, sobre lo que la IA ya vio en la galería. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as AnimeOrganizerApp
    val search = app.search
    val organizer = app.organizer
    val state by search.state.collectAsStateWithLifecycle()
    val org by organizer.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val focus = LocalFocusManager.current
    val tick = rememberTick()

    var text by rememberSaveable { mutableStateOf(state.query) }
    var selected by remember { mutableStateOf(emptySet<Uri>()) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var askFolder by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    BackHandler {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            else -> onClose()
        }
    }

    LaunchedEffect(Unit) { if (state.query.isEmpty()) focusRequester.requestFocus() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            search.consumeMessage()
        }
    }
    LaunchedEffect(org.message) {
        org.message?.let {
            snackbar.showSnackbar(it)
            organizer.consumeMessage()
        }
    }
    // Lo que ya no está en los resultados deja de estar marcado.
    LaunchedEffect(state.results) {
        val uris = state.results.orEmpty().mapTo(HashSet()) { it.image.uri }
        selected = selected.filterTo(HashSet()) { it in uris }
    }

    // Sugerencias para la última palabra (solo mientras se escribe algo distinto de lo buscado).
    val lastWord = text.substringAfterLast(' ')
    val suggestions by produceState(emptyList<String>(), lastWord, state.query) {
        value = if (text.trim() == state.query || lastWord.length < 2) {
            emptyList()
        } else {
            delay(150)
            search.suggest(lastWord)
        }
    }

    fun runSearch(q: String = text) {
        text = q
        focus.clearFocus()
        selected = emptySet()
        search.search(q)
    }

    // Mover: Android pide permiso en bloques (o lo aprueba solo con "Gestión de contenido multimedia").
    var pending by remember { mutableStateOf<Pair<String, SystemBatches<MediaImage>>?>(null) }
    var nextBatch by remember { mutableStateOf<IntentSenderRequest?>(null) }
    fun requestFor(b: SystemBatches<MediaImage>): IntentSenderRequest =
        IntentSenderRequest.Builder(MediaStore.createWriteRequest(context.contentResolver, b.current()!!).intentSender).build()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val (name, b) = pending ?: return@rememberLauncherForActivityResult
        if (b.onResult(res.resultCode == Activity.RESULT_OK)) {
            nextBatch = requestFor(b)
            return@rememberLauncherForActivityResult
        }
        pending = null
        if (b.granted.isEmpty()) {
            organizer.showMessage("Operación cancelada.")
        } else {
            search.move(b.granted.toList(), name)
            selected = emptySet()
        }
    }
    LaunchedEffect(nextBatch) {
        nextBatch?.let { launcher.launch(it) }
        nextBatch = null
    }

    if (askFolder) {
        AlertDialog(
            onDismissRequest = { askFolder = false },
            icon = { Icon(Icons.Filled.CreateNewFolder, null) },
            title = { Text("Mover ${selected.size} imágenes") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = folder,
                        onValueChange = { folder = it.take(60) },
                        label = { Text("Nombre de la carpeta") },
                        singleLine = true,
                    )
                    Hint("Se crea en ${MediaRepository.BASE_DISPLAY}/${search.cleanFolder(folder).ifEmpty { "…" }}")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = search.cleanFolder(folder).isNotEmpty(),
                    onClick = {
                        askFolder = false
                        val images = search.imagesFor(selected)
                        if (images.isEmpty()) return@TextButton
                        if (MediaRepository.canWriteAll(context)) {
                            search.move(images, folder)
                            selected = emptySet()
                            return@TextButton
                        }
                        val b = SystemBatches(images) { it.uri }
                        if (b.total > 1 && !MediaRepository.canManageMedia(context)) {
                            organizer.showMessage("Android va a pedir confirmación ${b.total} veces (de a ${SystemBatches.SIZE}).")
                        }
                        pending = folder to b
                        launcher.launch(requestFor(b))
                    },
                ) { Text("Mover") }
            },
            dismissButton = { TextButton(onClick = { askFolder = false }) { Text("Cancelar") } },
        )
    }

    val results = state.results
    viewing?.let { start ->
        if (results != null && start in results.indices) {
            SearchViewer(
                hits = results,
                startIndex = start,
                selected = selected,
                onToggle = { uri -> selected = if (uri in selected) selected - uri else selected + uri },
                onDismiss = { viewing = null },
            )
        } else {
            viewing = null
        }
    }

    Scaffold(
        topBar = {
            BrandHeader(
                subtitle = when {
                    selected.isNotEmpty() -> "${selected.size.grouped()} marcadas"
                    results != null -> "${results.size.grouped()} resultados"
                    else -> "Personajes, rasgos o cualquier descripción"
                },
                title = "Buscar",
                navigation = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = Color.White)
                    }
                },
            ) {
                if (!results.isNullOrEmpty()) {
                    TextButton(onClick = {
                        selected = if (selected.size == results.size) emptySet() else results.mapTo(HashSet()) { it.image.uri }
                    }) {
                        Text(if (selected.size == results.size) "Ninguna" else "Todas", color = Color.White)
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            val canOrganize = !results.isNullOrEmpty() && selected.isEmpty() && !state.moving && !state.busy
            if (canOrganize) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 12.dp,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                ) {
                    Column(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // Se marcan las que la IA reconoce; las parecidas (≈) se agregan a mano.
                        val sure = results.orEmpty().filter { !it.approx }.ifEmpty { results.orEmpty() }
                        Button(
                            onClick = {
                                selected = sure.mapTo(HashSet()) { it.image.uri }
                                folder = search.suggestedFolder()
                                askFolder = true
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Organizar ${sure.size.grouped()} en carpeta nueva")
                        }
                        if (state.analyzing || org.indexing) {
                            Hint("Todavía se están analizando imágenes: pueden aparecer más.")
                        }
                    }
                }
            } else if (selected.isNotEmpty() || state.moving) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 12.dp,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.moving) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text("Moviendo…", Modifier.weight(1f))
                        } else {
                            OutlinedButton(onClick = { selected = emptySet() }) { Text("Desmarcar") }
                            Button(
                                onClick = {
                                    folder = search.suggestedFolder()
                                    askFolder = true
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Mover ${selected.size.grouped()} a carpeta")
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "box") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        placeholder = { Text("Ej.: frieren, chica de pelo rosa con paraguas…") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = {
                            if (text.isNotEmpty()) {
                                IconButton(onClick = {
                                    text = ""
                                    search.clear()
                                    focusRequester.requestFocus()
                                }) { Icon(Icons.Filled.Close, contentDescription = "Borrar") }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    )
                    if (suggestions.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(suggestions) { s ->
                                AssistChip(
                                    onClick = { runSearch(text.dropLast(lastWord.length) + s) },
                                    label = { Text(s.replace('_', ' ')) },
                                )
                            }
                        }
                    }
                    if (state.busy) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            state.status?.let { Hint(it) }
                        }
                    }
                    if (state.chips.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.chips.forEachIndexed { i, chip -> TermChip(chip) { search.removeChip(i) } }
                        }
                    }
                    IndexStatus(
                        searching = results != null,
                        indexing = org.indexing,
                        progress = org.indexProgress,
                        pending = state.pending,
                        modelReady = org.model is ModelStatus.Ready,
                        scanning = org.scanning,
                        onStart = organizer::startIndexing,
                        onCancel = organizer::cancelIndexing,
                    )
                }
            }

            when {
                results == null -> item(span = { GridItemSpan(maxLineSpan) }, key = "help") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.recent.isNotEmpty()) {
                            RecentSearches(
                                recent = state.recent,
                                onPick = { runSearch(it) },
                                onForget = search::forgetRecent,
                                onClear = search::clearRecent,
                            )
                        }
                        SearchHelp(onExample = { runSearch(it) })
                    }
                }
                results.isEmpty() && !state.busy -> item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                    Box(Modifier.height(320.dp)) {
                        EmptyState(
                            "Sin resultados",
                            if (org.indexing || state.analyzing) {
                                "La IA está mirando tus imágenes; los resultados aparecen a medida que avanza."
                            } else if (state.pending > 0) {
                                "Quedan imágenes sin analizar: tocá «Seguir analizando»."
                            } else {
                                "Probá con menos condiciones o con otras palabras. Tocá una ficha para quitarla."
                            },
                            icon = Icons.Outlined.TravelExplore,
                        )
                    }
                }
                else -> itemsIndexed(results, key = { _, it -> it.image.uri.toString() }) { index, hit ->
                    ResultTile(
                        hit = hit,
                        checked = hit.image.uri in selected,
                        onClick = {
                            if (selected.isNotEmpty()) {
                                tick()
                                val uri = hit.image.uri
                                selected = if (uri in selected) selected - uri else selected + uri
                            } else {
                                viewing = index
                            }
                        },
                        onLongClick = {
                            tick()
                            val uri = hit.image.uri
                            selected = if (uri in selected) selected - uri else selected + uri
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TermChip(chip: SearchController.Chip, onRemove: () -> Unit) {
    val unknown = chip.kind == Term.Kind.UNKNOWN
    InputChip(
        selected = !unknown,
        onClick = onRemove,
        label = {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(
                    (if (chip.exclude) "sin " else "") + chip.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    chip.detail,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(200.dp),
                )
            }
        },
        leadingIcon = if (chip.online) {
            { Icon(Icons.Outlined.Public, contentDescription = "Encontrado por internet", Modifier.size(16.dp)) }
        } else {
            null
        },
        trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "Quitar", Modifier.size(16.dp)) },
        colors = if (unknown) {
            InputChipDefaults.inputChipColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                labelColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        } else if (chip.exclude) {
            InputChipDefaults.inputChipColors(selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer)
        } else {
            InputChipDefaults.inputChipColors()
        },
    )
}

@Composable
private fun IndexStatus(
    searching: Boolean,
    indexing: Boolean,
    progress: com.animeorganizer.data.ScanProgress?,
    pending: Int,
    modelReady: Boolean,
    scanning: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
) {
    when {
        indexing -> SectionCard(title = "Analizando tus imágenes", icon = Icons.Outlined.TravelExplore) {
            val p = progress
            if (p != null && p.total > 0) {
                LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                Hint(
                    "${p.done.grouped()} de ${p.total.grouped()} imágenes" +
                        (p.etaSeconds?.let { " · faltan ~${formatDuration(it)}" } ?: "") +
                        if (searching) ". Los resultados aparecen a medida que avanza." else ".",
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Hint(p?.phase ?: "Buscando imágenes…")
            }
            OutlinedButton(onClick = onCancel) { Text("Pausar") }
        }
        pending > 0 -> Banner(
            icon = Icons.Outlined.Info,
            text = if (searching) {
                "Faltan ${pending.grouped()} imágenes por analizar para esta búsqueda. Se hace en segundo plano y queda guardado."
            } else {
                "Hay ${pending.grouped()} imágenes sin analizar. Se analizan solas al buscar, o podés adelantarlo ahora."
            },
            action = {
                Button(onClick = onStart, enabled = modelReady && !scanning) {
                    Text(
                        when {
                            !modelReady -> "Cargando la IA…"
                            scanning -> "Esperá a que termine la búsqueda de Miku y Teto"
                            searching -> "Seguir analizando"
                            else -> "Analizar ahora"
                        },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentSearches(
    recent: List<String>,
    onPick: (String) -> Unit,
    onForget: (String) -> Unit,
    onClear: () -> Unit,
) {
    SectionCard(title = "Búsquedas recientes", icon = Icons.Outlined.History) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            recent.forEach { q ->
                InputChip(
                    selected = false,
                    onClick = { onPick(q) },
                    label = { Text(q, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Olvidar",
                            modifier = Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).clickable { onForget(q) },
                        )
                    },
                )
            }
        }
        TextButton(onClick = onClear) { Text("Borrar historial") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHelp(onExample: (String) -> Unit) {
    SectionCard(title = "¿Qué se puede buscar?", icon = Icons.Filled.Search) {
        Hint(
            "Escribí el nombre de un personaje o describí la imagen en español, como te salga: " +
                "las etiquetas se arman solas. Si un nombre no está en la IA, se busca por internet " +
                "cómo es el personaje (pelo, ojos, ropa) y se encuentran las imágenes que se le parecen (≈).",
        )
        Hint("Usá \"sin\" para excluir: \"miku sin sombrero\". También valen etiquetas en inglés: blue_hair.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EXAMPLES.forEach { ex -> AssistChip(onClick = { onExample(ex) }, label = { Text(ex) }) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultTile(hit: SearchController.Hit, checked: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(shape)
            .then(if (checked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Thumbnail(hit.image.uri, hit.image.name, Modifier.fillMaxSize(), alpha = if (checked) 0.75f else 1f)
        Text(
            (if (hit.approx) "≈" else "") + "${(hit.score * 100).roundToInt()}%",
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

/** Visor a pantalla completa de los resultados, con lo que la IA vio en cada imagen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchViewer(
    hits: List<SearchController.Hit>,
    startIndex: Int,
    selected: Set<Uri>,
    onToggle: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    val search = (LocalContext.current.applicationContext as AnimeOrganizerApp).search
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val pager = rememberPagerState(initialPage = startIndex) { hits.size }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pager,
                key = { hits[it].image.uri.toString() },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val image = rememberFullImage(hits[page].image.uri)
                Box(Modifier.fillMaxSize().padding(bottom = 220.dp), contentAlignment = Alignment.Center) {
                    if (image != null) ZoomableImage(image, hits[page].image.name)
                    else CircularProgressIndicator(color = Color.White)
                }
            }
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${pager.currentPage + 1} / ${hits.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
            val hit = hits[pager.currentPage.coerceIn(0, hits.size - 1)]
            val tags by produceState(emptyList<Pair<String, Float>>(), hit.image.cacheKey) {
                value = search.tagsOf(hit.image)
            }
            val isSelected = hit.image.uri in selected
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            ) {
                Column(Modifier.navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        hit.image.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Hint(
                        hit.image.relativePath.trimEnd('/') + " · coincide " +
                            (if (hit.approx) "≈" else "") + "${(hit.score * 100).roundToInt()}%" +
                            (if (hit.approx) " por rasgos" else "") + " · doble toque para ampliar",
                    )
                    if (tags.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            tags.forEach { (name, p) ->
                                Pill("$name ${(p * 100).roundToInt()}%", MaterialTheme.colorScheme.surfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    if (isSelected) {
                        OutlinedButton(onClick = { onToggle(hit.image.uri) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Quitar de la selección")
                        }
                    } else {
                        Button(onClick = { onToggle(hit.image.uri) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Check, contentDescription = null)
                            Text("  Marcar para mover")
                        }
                    }
                }
            }
        }
    }
}
