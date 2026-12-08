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
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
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
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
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
import androidx.compose.material.icons.outlined.PersonAdd
import com.animeorganizer.AnimeOrganizerApp
import com.animeorganizer.ModelStatus
import com.animeorganizer.cloud.CloudDest
import com.animeorganizer.cloud.GoogleAuth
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
    val activity = context.findActivity()
    val app = context.applicationContext as AnimeOrganizerApp
    val search = app.search
    val organizer = app.organizer
    val state by search.state.collectAsStateWithLifecycle()
    val tracked by search.tracked.collectAsStateWithLifecycle()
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
    // Carpeta de destino, o null para mandar a la papelera.
    var pending by remember { mutableStateOf<Pair<String?, SystemBatches<MediaImage>>?>(null) }
    var nextBatch by remember { mutableStateOf<IntentSenderRequest?>(null) }
    var askTrash by remember { mutableStateOf(false) }
    fun requestFor(b: SystemBatches<MediaImage>, trash: Boolean): IntentSenderRequest {
        val uris = b.current()!!
        val request = if (trash) MediaRepository.trashRequest(context, uris)
        else MediaStore.createWriteRequest(context.contentResolver, uris)
        return IntentSenderRequest.Builder(request.intentSender).build()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val (name, b) = pending ?: return@rememberLauncherForActivityResult
        if (b.onResult(res.resultCode == Activity.RESULT_OK)) {
            nextBatch = requestFor(b, trash = name == null)
            return@rememberLauncherForActivityResult
        }
        pending = null
        if (b.granted.isEmpty()) {
            organizer.showMessage("Operación cancelada.")
        } else if (name == null) {
            // Android ya las mandó a la papelera al aceptar cada bloque.
            search.trashed(b.granted.size)
            selected = emptySet()
        } else {
            search.move(b.granted.toList(), name)
            selected = emptySet()
        }
    }
    fun startTrash() {
        val images = search.imagesFor(selected)
        if (images.isEmpty()) return
        val b = SystemBatches(images) { it.uri }
        if (b.total > 1 && !MediaRepository.canManageMedia(context)) {
            organizer.showMessage("Android va a pedir confirmación ${b.total} veces (de a ${SystemBatches.SIZE}).")
        }
        pending = null to b
        launcher.launch(requestFor(b, trash = true))
    }
    // Subida directa: Google pide permiso con su propia pantalla la primera vez.
    var askCloud by remember { mutableStateOf(false) }
    var googleFor by remember { mutableStateOf<Pair<CloudDest, List<MediaImage>>?>(null) }
    fun googleUpload(dest: CloudDest, images: List<MediaImage>, token: String) {
        search.upload(dest, images) { token }
        selected = emptySet()
    }
    val googleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val (dest, images) = googleFor ?: return@rememberLauncherForActivityResult
        googleFor = null
        val token = activity?.let { a -> runCatching { GoogleAuth.fromIntent(a, res.data).accessToken }.getOrNull() }
        if (res.resultCode != Activity.RESULT_OK || token == null) {
            organizer.showMessage("No se dio permiso para ${dest.label}.")
        } else {
            googleUpload(dest, images, token)
        }
    }
    // Otra nube: Android ofrece las apps instaladas (Dropbox, MEGA, Terabox…).
    // Con [app], va directo a esa app.
    fun shareToCloud(app: String? = null) {
        val uris = search.imagesFor(selected).map { it.uri }
        if (uris.isEmpty()) return
        if (uris.size > MAX_SHARE) {
            organizer.showMessage("Se pueden subir hasta $MAX_SHARE imágenes a la vez: marcá menos.")
            return
        }
        val send = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, ArrayList(uris))
            clipData = android.content.ClipData.newRawUri(null, uris.first()).also { clip ->
                uris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
            }
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (app != null) setPackage(app)
        }
        runCatching {
            context.startActivity(
                if (app != null) send else android.content.Intent.createChooser(send, "Subir ${uris.size} imágenes a la nube"),
            )
        }.onSuccess {
            if (app != null) selected = emptySet()
        }.onFailure {
            organizer.showMessage(
                if (app == ONEDRIVE_PACKAGE) "Instalá la app de OneDrive e iniciá sesión en ella para subir ahí."
                else "No hay ninguna app de nube instalada (Google Drive, Google Fotos, OneDrive…).",
            )
        }
    }
    fun uploadTo(dest: CloudDest) {
        val images = search.imagesFor(selected)
        if (images.isEmpty()) return
        val a = activity ?: return
        when (dest) {
            // OneDrive: se le entregan a su app, que ya tiene la cuenta abierta (no hace falta
            // registrar la app en Microsoft). Ahí se elige la carpeta.
            CloudDest.ONEDRIVE -> shareToCloud(ONEDRIVE_PACKAGE)
            else -> GoogleAuth.request(a, dest)
                .addOnSuccessListener { r ->
                    val pi = r.pendingIntent
                    val token = r.accessToken
                    if (r.hasResolution() && pi != null) {
                        googleFor = dest to images
                        googleLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    } else if (token != null) {
                        googleUpload(dest, images, token)
                    } else {
                        organizer.showMessage("Google no dio permiso para ${dest.label}.")
                    }
                }
                .addOnFailureListener { e ->
                    organizer.showMessage("No se pudo conectar con Google: ${e.message}")
                }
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
                        launcher.launch(requestFor(b, trash = false))
                    },
                ) { Text("Mover") }
            },
            dismissButton = { TextButton(onClick = { askFolder = false }) { Text("Cancelar") } },
        )
    }

    if (askCloud) {
        AlertDialog(
            onDismissRequest = { askCloud = false },
            icon = { Icon(Icons.Outlined.CloudUpload, null) },
            title = { Text("Subir ${selected.size.grouped()} imágenes") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Hint("Drive y Fotos: quedan en «Anime Organizer/${search.suggestedFolder().ifEmpty { "Búsqueda" }}». OneDrive: se abre su app para elegir la carpeta.")
                    CloudDest.entries.forEach { dest ->
                        TextButton(
                            onClick = {
                                askCloud = false
                                uploadTo(dest)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(dest.label, modifier = Modifier.fillMaxWidth()) }
                    }
                    TextButton(
                        onClick = {
                            askCloud = false
                            shareToCloud()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Otra app (Compartir)", modifier = Modifier.fillMaxWidth()) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { askCloud = false }) { Text("Cancelar") } },
        )
    }

    if (askTrash) {
        AlertDialog(
            onDismissRequest = { askTrash = false },
            icon = { Icon(Icons.Outlined.Delete, null) },
            title = { Text("Eliminar ${selected.size.grouped()} imágenes") },
            text = { Text("Van a la papelera de Android: se pueden recuperar unos 30 días.") },
            confirmButton = {
                TextButton(onClick = {
                    askTrash = false
                    startTrash()
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { askTrash = false }) { Text("Cancelar") } },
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    selected = sure.mapTo(HashSet()) { it.image.uri }
                                    folder = search.suggestedFolder()
                                    askFolder = true
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Organizar ${sure.size.grouped()}")
                            }
                            // Marcar para eliminar o subir a la nube.
                            OutlinedButton(onClick = { selected = sure.mapTo(HashSet()) { it.image.uri } }) {
                                Text("Marcar")
                            }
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
                            IconButton(onClick = { selected = emptySet() }) {
                                Icon(Icons.Filled.Close, contentDescription = "Desmarcar")
                            }
                            IconButton(onClick = { askTrash = true }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Eliminar")
                            }
                            IconButton(onClick = { askCloud = true }, enabled = state.upload == null) {
                                Icon(Icons.Outlined.CloudUpload, contentDescription = "Subir a la nube")
                            }
                            Button(
                                onClick = {
                                    folder = search.suggestedFolder()
                                    askFolder = true
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Mover ${selected.size.grouped()}")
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
                        val isCharacter = state.chips.any {
                            !it.exclude && (it.kind == Term.Kind.CHARACTER || it.kind == Term.Kind.TRAITS)
                        }
                        if (isCharacter && !state.busy && tracked.none { it.query.equals(state.query, ignoreCase = true) }) {
                            OutlinedButton(onClick = { search.addCharacter(state.query) }) {
                                Icon(Icons.Outlined.PersonAdd, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Agregar a Mis personajes")
                            }
                        }
                    }
                    state.upload?.let { u ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = { if (u.total == 0) 0f else u.done.toFloat() / u.total },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Subiendo a ${u.dest.label}: ${u.done.grouped()} de ${u.total.grouped()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = search::cancelUpload) { Text("Cancelar") }
                            }
                        }
                    }
                    IndexStatus(
                        searching = results != null,
                        indexing = org.indexing,
                        progress = org.indexProgress,
                        pending = state.pending,
                        filterColors = state.filterColors,
                        modelReady = org.model is ModelStatus.Ready,
                        scanning = org.scanning,
                        onStart = search::analyzeNow,
                        onCancel = organizer::cancelIndexing,
                    )
                }
            }

            when {
                results == null -> item(span = { GridItemSpan(maxLineSpan) }, key = "help") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MyCharacters(
                            tracked = tracked,
                            busy = state.busy,
                            onAdd = search::addCharacter,
                            onOpen = { runSearch(it) },
                            onRemove = search::removeCharacter,
                        )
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
                else -> resultItems(results) { index, hit ->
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

private const val MAX_SHARE = 500
private const val ONEDRIVE_PACKAGE = "com.microsoft.skydrive"

/**
 * Resultados en dos grupos, como en el escaneo de Miku y Teto: primero las que
 * la IA reconoce directamente y después las parecidas por rasgos. Los resultados
 * ya vienen ordenados así, por eso el índice coincide con el del visor.
 */
private fun LazyGridScope.resultItems(
    results: List<SearchController.Hit>,
    tile: @Composable (index: Int, hit: SearchController.Hit) -> Unit,
) {
    val exact = results.count { !it.approx }
    val similar = results.size - exact
    if (exact > 0) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "head-exact") {
            SectionHeader("La IA lo reconoce", exact)
        }
    }
    results.forEachIndexed { index, hit ->
        if (index == exact && similar > 0) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "head-similar") {
                SectionHeader("Parecidas por rasgos", similar)
            }
        }
        item(key = hit.image.uri.toString()) { tile(index, hit) }
    }
}

@Composable
private fun SectionHeader(title: String, count: Int) {
    Text(
        "$title (${count.grouped()})",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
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
    filterColors: List<String>,
    modelReady: Boolean,
    scanning: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
) {
    val colorNote = if (searching && filterColors.isNotEmpty()) {
        " Como con Miku y Teto, solo se miran las que tienen pelo " + filterColors.joinToString(" y ") + "."
    } else {
        ""
    }
    when {
        indexing -> SectionCard(title = "Analizando tus imágenes", icon = Icons.Outlined.TravelExplore) {
            val p = progress
            if (p != null && p.total > 0) {
                LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                Hint(
                    "${p.done.grouped()} de ${p.total.grouped()} imágenes" +
                        (p.etaSeconds?.let { " · faltan ~${formatDuration(it)}" } ?: "") +
                        (if (searching) ". Los resultados aparecen a medida que avanza." else ".") +
                        (if (p.skippedByFilter > 0) " ${p.skippedByFilter.grouped()} descartadas por color." else "") +
                        colorNote,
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
                "Faltan ${pending.grouped()} imágenes por analizar para esta búsqueda. Se hace en segundo plano y queda guardado." + colorNote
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

/**
 * «Mis personajes»: se agregan con el nombre; los rasgos y el color de pelo salen de internet
 * y la app analiza sola las imágenes con ese color, como hace con Miku y Teto.
 */
@Composable
private fun MyCharacters(
    tracked: List<SearchController.Tracked>,
    busy: Boolean,
    onAdd: (String) -> Unit,
    onOpen: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    SectionCard(
        title = "Mis personajes",
        icon = Icons.Outlined.PersonAdd,
        subtitle = "Se buscan solos, como Miku y Teto: con los rasgos de internet y su color de pelo",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Nombre (ej.: frieren)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (name.isNotBlank() && !busy) {
                            onAdd(name)
                            name = ""
                        }
                    }),
                )
                Button(
                    onClick = {
                        onAdd(name)
                        name = ""
                    },
                    enabled = name.isNotBlank() && !busy,
                ) { Text("Agregar") }
            }
            if (tracked.isEmpty()) {
                Hint(
                    "Escribí el nombre de un personaje: se buscan sus rasgos en internet, se arma el filtro " +
                        "con su color de pelo y se analizan solas las imágenes de ese color, sin analizar todo el teléfono.",
                )
            }
            tracked.forEach { t ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(t.query) }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(t.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        val found = t.found?.let { n ->
                            "${n.grouped()} reconocidas" + if (t.similar > 0) " · ${t.similar.grouped()} parecidas" else ""
                        } ?: "Contando…"
                        val color = if (t.colors.isEmpty()) "sin filtro de color" else "pelo " + t.colors.joinToString(" y ")
                        val pending = if (t.pending > 0) " · faltan ${t.pending.grouped()}" else ""
                        Text(
                            "$found · $color$pending",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onRemove(t.query) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Quitar de Mis personajes")
                    }
                }
            }
        }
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
