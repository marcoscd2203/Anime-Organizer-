package com.animeorganizer

import android.app.Application
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.Candidate
import com.animeorganizer.data.Confidence
import com.animeorganizer.data.CrashGuard
import com.animeorganizer.data.DuplicateKind
import com.animeorganizer.data.Fingerprint
import com.animeorganizer.data.FolderInfo
import com.animeorganizer.data.ImageResult
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.MoveReport
import com.animeorganizer.data.MovedImage
import com.animeorganizer.data.ScanCache
import com.animeorganizer.ui.grouped
import com.animeorganizer.data.ScanProgress
import com.animeorganizer.data.ScanSummary
import com.animeorganizer.data.SettingsStore
import com.animeorganizer.data.SystemBatches
import com.animeorganizer.data.TagIndex
import com.animeorganizer.ml.TagVocab
import com.animeorganizer.scan.GalleryIndexer
import com.animeorganizer.ml.Tagger
import com.animeorganizer.scan.CandidateBuilder
import com.animeorganizer.scan.ScanEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ModelStatus {
    data class Loading(val message: String = "Preparando el modelo…") : ModelStatus
    data object Ready : ModelStatus
    data class Failed(val message: String) : ModelStatus
}

data class UiState(
    val model: ModelStatus = ModelStatus.Loading(),
    /** Motor de IA elegido para este celular y su velocidad medida. */
    val engine: String? = null,
    val engineMs: Long = 0,
    /** Carpetas con imágenes (null = todavía no se leyeron). */
    val folders: List<FolderInfo>? = null,
    val settings: AppSettings = AppSettings(),
    val scanning: Boolean = false,
    val progress: ScanProgress? = null,
    val summary: ScanSummary? = null,
    val candidates: List<Candidate> = emptyList(),
    /** Puede incluir imágenes que ahora no se muestran: se recuerda la elección. */
    val selected: Set<Uri> = emptySet(),
    /** Imágenes cuyo análisis está guardado en memoria. */
    val memoryCount: Int = 0,
    val moving: Boolean = false,
    val moveReport: MoveReport? = null,
    val canUndo: Boolean = false,
    val message: String? = null,
    /** Aviso de que la búsqueda anterior se cortó, con el motivo. */
    val notice: String? = null,
    /** Detalle técnico del corte, para informar el problema. */
    val noticeDetails: String? = null,
    /** Se va a retomar sola una búsqueda interrumpida cuando cargue el modelo. */
    val resuming: Boolean = false,
    /** Imágenes por vez que usa la IA de verdad (según ajuste, memoria y cortes previos). */
    val batch: Int = 1,
    /** Máximo de imágenes por vez que admite la memoria de este celular. */
    val batchLimit: Int = 10,
    /** El modelo incluido puede analizar varias imágenes por pasada. */
    val batchSupported: Boolean = false,
    /** Núcleos que usa la IA y resolución del análisis. */
    val engineThreads: Int = 0,
    val engineSize: Int = 0,
    /** Se está analizando la galería para el buscador. */
    val indexing: Boolean = false,
    val indexProgress: ScanProgress? = null,
    /** Imágenes que ya están en el índice del buscador. */
    val indexedCount: Int = 0,
    /** Cambia cuando el índice tiene imágenes nuevas (la búsqueda se recalcula). */
    val indexVersion: Int = 0,
) {
    val selectedCandidates: List<Candidate>
        get() = candidates.filter { it.uri in selected }

    fun count(confidence: Confidence) = candidates.count { it.confidence == confidence }

    /** Imágenes que se van a revisar con las carpetas elegidas. */
    val imagesToScan: Int?
        get() = folders?.filter { it.path !in settings.excludedFolders }?.sumOf { it.count }

    val duplicateCount: Int
        get() = candidates.count { it.duplicate != DuplicateKind.NONE }
}

/**
 * Estado y lógica de toda la app. Vive mientras viva el proceso (no la ventana):
 * el escaneo sigue aunque se cierre la app o se bloquee el teléfono, gracias a
 * [ScanService], que mantiene el proceso en primer plano.
 */
class Organizer(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = SettingsStore(app)
    private val cache = ScanCache(app)
    private val backup = com.animeorganizer.data.MemoryBackup(app)
    private val _state = MutableStateFlow(UiState(settings = store.load().also { MediaRepository.base = it.baseFolder }))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var tagger: Tagger? = null
    private val guard = CrashGuard(app)
    private var scanJob: Job? = null
    private var rebuildJob: Job? = null

    private val memoryLoad = scope.async(Dispatchers.IO) {
        cache.load().also { m -> _state.update { it.copy(memoryCount = m.count { e -> e.value.analyzed }) } }
    }

    /** Índice del buscador: etiquetas de cada imagen ya analizada. */
    private val tagIndex = TagIndex(app.filesDir)
    /** Huellas de color de las imágenes, para no analizar las que no tienen el color buscado. */
    private val colorIndex = com.animeorganizer.data.ColorIndex(app.filesDir)
    private val indexLoad = scope.async(Dispatchers.IO) {
        colorIndex.load()
        tagIndex.load(TagVocab.get(app).signature)
        publishIndex()
        tagIndex
    }
    private var indexJob: Job? = null

    /** El índice del buscador, cuando terminó de leerse del disco. */
    suspend fun awaitIndex(): TagIndex = indexLoad.await()

    /** Las huellas de color, cuando terminaron de leerse del disco. */
    suspend fun awaitColors(): com.animeorganizer.data.ColorIndex {
        indexLoad.await()
        return colorIndex
    }

    private fun publishIndex() =
        _state.update { it.copy(indexedCount = tagIndex.size, indexVersion = tagIndex.version) }

    // Resultados crudos de todas las imágenes analizadas en el último escaneo.
    private val lock = Any()
    private val results = ArrayList<ImageResult>()
    private var fingerprints: List<Fingerprint> = emptyList()
    private var builder: CandidateBuilder? = null
    /** Imágenes que ya aparecieron como candidatas: no se vuelven a marcar solas. */
    private val seen = HashSet<Uri>()

    private enum class WriteAction { MOVE, UNDO, TRASH }
    private var pendingAction: WriteAction? = null
    private var batches: SystemBatches<Candidate>? = null
    private var undoBatches: SystemBatches<MovedImage>? = null
    private var lastMoved: List<MovedImage> = emptyList()

    init {
        _state.update { it.copy(batchLimit = memoryBatchLimit()) }
        recoverFromInterruption()
        loadModel()
    }

    /**
     * Si la búsqueda anterior se cortó porque la app se cerró, se ajusta para que no
     * vuelva a pasar (menos imágenes por vez, otro motor de IA) y se retoma sola.
     */
    private fun recoverFromInterruption() {
        val cut = guard.check() ?: return
        guard.recordFailure()
        val failures = guard.consecutiveFailures
        if (cut.lowMemory) {
            val current = guard.batchCap.takeIf { it > 0 } ?: _state.value.settings.batchSize
            guard.batchCap = (current / 2).coerceAtLeast(1)
        }
        if (cut.nativeCrash) {
            val used = app.getSharedPreferences("engine", Application.MODE_PRIVATE).getString("backend", null)
            if (used != null && used != "CPU") guard.bannedBackends = guard.bannedBackends + used
        }
        val resume = failures <= MAX_AUTO_RESUMES && MediaRepository.canRead(app)
        _state.update {
            it.copy(
                resuming = resume,
                notice = "La búsqueda anterior se cortó: ${cut.reason}. " + if (resume) {
                    "Se retoma sola desde donde quedó" +
                        (if (cut.lowMemory) ", con menos imágenes por vez." else ".")
                } else {
                    "Se cortó varias veces seguidas; probá con menos imágenes por vez y tocá Escanear."
                },
                noticeDetails = cut.details.ifBlank { null },
            )
        }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null, noticeDetails = null) }

    /** Celulares con poca memoria analizan menos imágenes por vez. */
    private fun memoryBatchLimit(): Int {
        val info = android.app.ActivityManager.MemoryInfo()
        app.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
        val gb = info.totalMem / (1024.0 * 1024 * 1024)
        return when {
            gb >= 7.0 -> 10
            gb >= 5.0 -> 5
            gb >= 3.5 -> 2
            else -> 1
        }
    }

    private fun wantedBatch(settings: AppSettings = _state.value.settings): Int {
        val cap = guard.batchCap.takeIf { it > 0 } ?: Int.MAX_VALUE
        return minOf(settings.batchSize, _state.value.batchLimit, cap).coerceAtLeast(1)
    }

    fun loadModel() {
        if (tagger != null) return
        _state.update { it.copy(model = ModelStatus.Loading()) }
        scope.launch {
            try {
                val t = withContext(Dispatchers.IO) {
                    Tagger.load(app, wantedBatch(), guard.bannedBackends, _state.value.settings.searchMode.imageSize) { msg ->
                        _state.update { it.copy(model = ModelStatus.Loading(msg)) }
                    }
                }
                tagger = t
                _state.update {
                    it.copy(
                        model = ModelStatus.Ready, engine = t.backend.label, engineMs = t.msPerImage, batch = t.batch,
                        batchSupported = t.supportsBatch,
                        engineThreads = t.threads, engineSize = t.imageSize,
                    )
                }
                if (_state.value.resuming) {
                    startScan() // Marca "escaneando" antes de soltar "retomando".
                    _state.update { it.copy(resuming = false) }
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(resuming = false, model = ModelStatus.Failed(e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    /** Vuelve a cargar el modelo para usar otra cantidad de imágenes por vez. */
    private fun reloadModel() {
        if (_state.value.scanning || _state.value.indexing || _state.value.model is ModelStatus.Loading) return
        val t = tagger
        if (t != null && t.batch == wantedBatch() && t.imageSize == _state.value.settings.searchMode.imageSize) return
        tagger?.close()
        tagger = null
        loadModel()
    }

    // ---------- Escaneo ----------

    fun startScan() {
        val t = tagger ?: return showMessage("El reconocimiento todavía no está listo.")
        if (scanJob?.isActive == true) return
        if (indexJob?.isActive == true) return showMessage("Esperá a que termine el análisis del buscador (o pausalo).")
        val settings = _state.value.settings
        if (settings.enabled.isEmpty()) return showMessage("Activá al menos un personaje en Configurar.")

        rebuildJob?.cancel()
        synchronized(lock) {
            results.clear()
            seen.clear()
            fingerprints = emptyList()
            builder = CandidateBuilder(settings, emptyList())
        }
        _state.update {
            it.copy(
                scanning = true, candidates = emptyList(), summary = null, moveReport = null,
                progress = ScanProgress("Preparando…", 0, 0),
            )
        }
        // Servicio en primer plano: sigue trabajando con el teléfono bloqueado.
        runCatching { ScanService.start(app) }
        guard.scanStarted()
        scanJob = scope.launch {
            if (!settings.foldersInitialized) loadFolders()
            val settings = _state.value.settings
            val memory = memoryLoad.await()
            val index = runCatching { indexLoad.await() }.getOrNull()
            val engine = ScanEngine(app, t, memory, guard, index)
            try {
                val output = engine.run(
                    settings,
                    onProgress = { p -> _state.update { it.copy(progress = p) } },
                    onResult = ::onResult,
                    onCheckpoint = {
                        cache.save(memory)
                        index?.save()
                        _state.update { it.copy(memoryCount = memory.count { e -> e.value.analyzed }) }
                        if (index != null) publishIndex()
                    },
                )
                guard.scanEnded()
                synchronized(lock) { fingerprints = output.fingerprints }
                _state.update { it.copy(scanning = false, progress = null, summary = output.summary) }
                rebuild() // Ahora se conocen las huellas de la carpeta de destino.
                loadFolders()
            } catch (e: CancellationException) {
                guard.scanEnded()
                _state.update {
                    it.copy(
                        scanning = false, progress = null,
                        summary = ScanSummary(it.progress?.done ?: 0, 0, 0, 0, 0, cancelled = true),
                    )
                }
                throw e
            } catch (e: Throwable) {
                guard.scanEnded()
                _state.update { it.copy(scanning = false, progress = null, message = "Error al escanear: ${e.message}") }
            } finally {
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    index?.save()
                    cache.save(memory)
                    // Copia en Descargas: sobrevive aunque se desinstale la app.
                    if (memory.isNotEmpty()) backup.save(cache, memory)
                }
                _state.update { it.copy(memoryCount = memory.count { e -> e.value.analyzed }) }
                if (index != null) publishIndex()
            }
        }
    }

    // ---------- Buscador ----------

    /**
     * Analiza con la IA las imágenes que todavía no están en el índice del buscador
     * (todas las carpetas incluidas en Configurar, y la de Miku y Teto).
     *
     * Con [filter] (búsqueda de un personaje) solo se analizan las que tienen su color de pelo,
     * igual que la búsqueda de Miku y Teto.
     */
    fun startIndexing(quiet: Boolean = false, filter: com.animeorganizer.scan.ColorFilter? = null) {
        val t = tagger ?: return showMessage("El reconocimiento todavía no está listo.")
        if (indexJob?.isActive == true) return
        if (scanJob?.isActive == true) return showMessage("Esperá a que termine la búsqueda de Miku y Teto.")
        indexCancelledByUser = false
        _state.update { it.copy(indexing = true, indexProgress = ScanProgress("Buscando imágenes…", 0, 0)) }
        runCatching { ScanService.start(app) }
        indexJob = scope.launch {
            val index = indexLoad.await()
            try {
                val excluded = _state.value.settings.excludedFolders
                val images = withContext(Dispatchers.IO) { MediaRepository.queryImages(app) }
                // Lo borrado ya no ocupa lugar (si no se pudo leer la galería, no se toca nada).
                if (images.isNotEmpty()) {
                    val keys = images.mapTo(HashSet()) { it.cacheKey }
                    index.retain(keys)
                    colorIndex.retain(keys)
                }
                val wanted = images.filter { MediaRepository.isInTarget(it) || !MediaRepository.isExcluded(it, excluded) }
                val added = GalleryIndexer(app, t, index, colorIndex, filter).run(
                    wanted,
                    onProgress = { p -> _state.update { it.copy(indexProgress = p) } },
                    onCheckpoint = {
                        index.save()
                        colorIndex.save()
                        publishIndex()
                    },
                )
                if (!quiet) {
                    showMessage(
                        if (added == 0) "El buscador ya estaba al día." else "Buscador listo: ${added.grouped()} imágenes nuevas analizadas.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                showMessage("Error al analizar imágenes para el buscador: ${e.message}")
            } finally {
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    index.save()
                    colorIndex.save()
                }
                publishIndex()
                _state.update { it.copy(indexing = false, indexProgress = null) }
            }
        }
    }

    fun cancelIndexing() {
        if (indexJob?.isActive == true) indexCancelledByUser = true
        indexJob?.cancel()
    }

    /** El último análisis para el buscador lo pausó el usuario (no se reanuda solo). */
    @Volatile
    var indexCancelledByUser = false
        private set

    private fun onResult(result: ImageResult) {
        val candidate = synchronized(lock) {
            results += result
            builder?.add(result)
        } ?: return
        val isNew = synchronized(lock) { seen.add(candidate.uri) }
        _state.update {
            it.copy(
                candidates = it.candidates + candidate,
                selected = if (isNew && autoSelect(candidate)) it.selected + candidate.uri else it.selected,
            )
        }
    }

    private fun autoSelect(c: Candidate) =
        c.confidence != Confidence.DOUBTFUL && c.duplicate == DuplicateKind.NONE

    fun cancelScan() {
        scanJob?.cancel()
        indexJob?.cancel() // La notificación cancela lo que esté en curso.
    }

    /**
     * Para "Salir": cancela la búsqueda (si hay una) y espera a que termine de guardar la memoria
     * de escaneo, así al volver a abrir la app no se toma como un cierre inesperado.
     */
    suspend fun shutdown() {
        val jobs = listOfNotNull(scanJob, indexJob)
        jobs.forEach { it.cancel() }
        kotlinx.coroutines.withTimeoutOrNull(8_000) { jobs.forEach { it.join() } }
        // Si el modelo seguía analizando y no llegó a frenar, igual fue el usuario quien cerró:
        // no se toma como cierre inesperado (no se achica el lote ni se descarta el acelerador).
        // Lo analizado hasta el último guardado queda en la memoria.
        guard.scanEnded()
    }

    /** Vuelve a aplicar los ajustes a los resultados, sin usar el modelo. */
    private fun rebuild() {
        rebuildJob?.cancel()
        val settings = _state.value.settings
        rebuildJob = scope.launch(Dispatchers.Default) {
            val (list, newOnes) = synchronized(lock) {
                val b = CandidateBuilder(settings, fingerprints)
                builder = b
                val list = results.mapNotNull { b.add(it) }
                val newOnes = list.filter { seen.add(it.uri) && autoSelect(it) }.map { it.uri }
                list to newOnes
            }
            _state.update { it.copy(candidates = list, selected = it.selected + newOnes) }
        }
    }

    /** Restaura una copia de la memoria (Descargas/Anime Organizer/memoria-de-escaneo.aomem). */
    fun importMemory(uri: Uri) {
        if (_state.value.scanning) return
        scope.launch {
            val memory = memoryLoad.await()
            val added = withContext(Dispatchers.IO) {
                runCatching {
                    val n = app.contentResolver.openInputStream(uri)!!.use { cache.import(it, memory) }
                    cache.save(memory)
                    n
                }
            }
            added.onSuccess { n ->
                _state.update { it.copy(memoryCount = memory.count { e -> e.value.analyzed }) }
                showMessage(
                    if (n > 0) "Memoria restaurada: ${n.grouped()} imágenes que no se vuelven a analizar."
                    else "La copia no tenía imágenes nuevas: la memoria ya estaba al día.",
                )
            }.onFailure { e -> showMessage("No se pudo restaurar la memoria: ${e.message ?: "archivo inválido"}") }
        }
    }

    fun clearMemory() {
        if (_state.value.scanning) return
        scope.launch {
            val memory = memoryLoad.await()
            withContext(Dispatchers.IO) {
                memory.clear()
                cache.clear()
            }
            synchronized(lock) { results.clear() }
            _state.update { it.copy(memoryCount = 0, candidates = emptyList(), summary = null) }
            showMessage("Memoria borrada. El próximo escaneo analiza todo de nuevo.")
        }
    }

    // ---------- Carpetas ----------

    /** Lee las carpetas con imágenes (requiere permiso de lectura). */
    fun refreshFolders() {
        scope.launch { loadFolders() }
    }

    private suspend fun loadFolders() {
        val folders = withContext(Dispatchers.IO) {
            runCatching { MediaRepository.folders(MediaRepository.queryImages(app)) }
                .getOrNull()
        } ?: return
        _state.update { it.copy(folders = folders) }
        // La primera vez se excluyen las fotos de la cámara: casi nunca tienen anime.
        if (!_state.value.settings.foldersInitialized) {
            updateSettings { s ->
                s.copy(
                    excludedFolders = s.excludedFolders + folders.filter { it.isCamera }.map { it.path },
                    foldersInitialized = true,
                )
            }
        }
    }

    fun setFolderIncluded(path: String, included: Boolean) = updateSettings { s ->
        s.copy(excludedFolders = if (included) s.excludedFolders - path else s.excludedFolders + path)
    }

    fun setAllFoldersIncluded(included: Boolean) = updateSettings { s ->
        s.copy(excludedFolders = if (included) emptySet() else _state.value.folders.orEmpty().map { it.path }.toSet())
    }

    // ---------- Selección y ajustes ----------

    fun toggle(uri: Uri) = _state.update {
        it.copy(selected = if (uri in it.selected) it.selected - uri else it.selected + uri)
    }

    fun select(candidates: List<Candidate>, value: Boolean) = _state.update { s ->
        val uris = candidates.map { it.uri }.toSet()
        s.copy(selected = if (value) s.selected + uris else s.selected - uris)
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val before = _state.value.settings
        _state.update { it.copy(settings = transform(it.settings)) }
        val after = _state.value.settings
        store.save(after)
        MediaRepository.base = after.baseFolder
        val affectsResults = before.threshold != after.threshold || before.enabled != after.enabled ||
            before.useTraits != after.useTraits || before.showDoubtful != after.showDoubtful ||
            before.baseFolder != after.baseFolder
        if (affectsResults && !_state.value.scanning) rebuild()
        if (before.batchSize != after.batchSize) {
            guard.batchCap = 0 // El usuario eligió otra cantidad: se vuelve a intentar.
            reloadModel()
        } else if (before.searchMode.imageSize != after.searchMode.imageSize) {
            reloadModel() // Otra resolución de análisis.
        }
    }

    // ---------- Mover y deshacer ----------

    /** Prepara el diálogo del sistema que pide permiso para mover las imágenes. */
    fun prepareMove(): IntentSenderRequest? {
        val items = _state.value.selectedCandidates
        if (items.isEmpty()) {
            showMessage("No hay imágenes marcadas.")
            return null
        }
        return startBatches(WriteAction.MOVE, items)
    }

    /** Envía las marcadas a la papelera de Android (recuperables unos 30 días). */
    fun prepareTrash(): IntentSenderRequest? {
        val items = _state.value.selectedCandidates
        if (items.isEmpty()) {
            showMessage("No hay imágenes marcadas.")
            return null
        }
        return startBatches(WriteAction.TRASH, items)
    }

    fun prepareUndo(): IntentSenderRequest? {
        if (lastMoved.isEmpty()) return null
        val b = SystemBatches(lastMoved) { it.uri }
        if (MediaRepository.canWriteAll(app)) {
            b.grantAll()
            return finishBatches(WriteAction.UNDO, b)
        }
        pendingAction = WriteAction.UNDO
        undoBatches = b
        return requestFor(WriteAction.UNDO, b)
    }

    private fun startBatches(action: WriteAction, items: List<Candidate>): IntentSenderRequest? {
        val b = SystemBatches(items) { it.uri }
        if (action == WriteAction.MOVE && MediaRepository.canWriteAll(app)) {
            b.grantAll()
            return finishBatches(action, b)
        }
        pendingAction = action
        batches = b
        if (b.total > 1 && !MediaRepository.canManageMedia(app)) showMessage("Android va a pedir confirmación ${b.total} veces (de a ${SystemBatches.SIZE}).")
        return requestFor(action, b)
    }

    private fun requestFor(action: WriteAction, b: SystemBatches<*>): IntentSenderRequest {
        val uris = b.current()!!
        val request = if (action == WriteAction.TRASH) MediaRepository.trashRequest(app, uris)
        else MediaStore.createWriteRequest(app.contentResolver, uris)
        return IntentSenderRequest.Builder(request.intentSender).build()
    }

    /** Devuelve el siguiente diálogo del sistema si quedan bloques por confirmar. */
    fun onWriteResult(granted: Boolean): IntentSenderRequest? {
        val action = pendingAction ?: return null
        val b: SystemBatches<*> = (if (action == WriteAction.UNDO) undoBatches else batches) ?: return null
        if (b.onResult(granted)) return requestFor(action, b)
        pendingAction = null
        batches = null
        undoBatches = null
        return finishBatches(action, b)
    }

    /** Aplica lo que Android aceptó (o todo, si no hizo falta pedir permiso). */
    private fun finishBatches(action: WriteAction, b: SystemBatches<*>): IntentSenderRequest? {
        if (b.granted.isEmpty()) {
            showMessage("Operación cancelada.")
            return null
        }
        when (action) {
            WriteAction.MOVE -> performMove(b.granted.filterIsInstance<Candidate>())
            WriteAction.UNDO -> performUndo(b.granted.filterIsInstance<MovedImage>())
            WriteAction.TRASH -> {
                // El sistema ya las envió a la papelera al aceptar cada bloque.
                val uris = b.granted.filterIsInstance<Candidate>().map { it.uri }.toSet()
                synchronized(lock) { results.removeAll { it.image.uri in uris } }
                _state.update {
                    it.copy(
                        candidates = it.candidates.filterNot { c -> c.uri in uris },
                        selected = it.selected - uris,
                        message = "${uris.size} imágenes enviadas a la papelera (se pueden recuperar unos 30 días).",
                    )
                }
            }
        }
        return null
    }

    private fun performMove(items: List<Candidate>) {
        _state.update { it.copy(moving = true, moveReport = null, canUndo = false) }
        scope.launch {
            val moved = ArrayList<MovedImage>()
            withContext(Dispatchers.IO) {
                for (c in items) {
                    if (MediaRepository.moveToTarget(app, c.image)) {
                        moved += MovedImage(c.uri, c.image.relativePath, c.image.name)
                    }
                }
            }
            val movedUris = moved.map { it.uri }.toSet()
            synchronized(lock) {
                // Lo movido pasa a ser parte de la carpeta: sirve para detectar duplicados.
                fingerprints = fingerprints + results.filter { it.image.uri in movedUris }
                    .map { Fingerprint(it.sha, it.dHash, it.image.name) }
                results.removeAll { it.image.uri in movedUris }
            }
            lastMoved = moved
            _state.update {
                it.copy(
                    moving = false,
                    moveReport = MoveReport(moved = moved.size, failed = items.size - moved.size),
                    canUndo = moved.isNotEmpty(),
                    candidates = it.candidates.filterNot { c -> c.uri in movedUris },
                    selected = it.selected - movedUris,
                )
            }
        }
    }

    private fun performUndo(items: List<MovedImage>) {
        lastMoved = emptyList()
        _state.update { it.copy(moving = true, canUndo = false) }
        scope.launch {
            var restored = 0
            withContext(Dispatchers.IO) {
                for (m in items) {
                    if (MediaRepository.moveTo(app, m.uri, m.originalPath, m.originalName)) restored++
                }
            }
            _state.update {
                it.copy(moving = false, moveReport = MoveReport(restored, items.size - restored, undone = true))
            }
            showMessage("Se devolvieron $restored imágenes a su lugar. Escaneá de nuevo para verlas.")
        }
    }

    fun showMessage(text: String) = _state.update { it.copy(message = text) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private companion object {
        /** Reintentos automáticos seguidos tras cierres inesperados. */
        const val MAX_AUTO_RESUMES = 3
    }
}
