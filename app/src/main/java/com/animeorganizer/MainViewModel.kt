package com.animeorganizer

import android.app.Application
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.Candidate
import com.animeorganizer.data.DuplicateKind
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.MoveReport
import com.animeorganizer.data.ScanProgress
import com.animeorganizer.data.ScanSummary
import com.animeorganizer.data.SettingsStore
import com.animeorganizer.ml.Tagger
import com.animeorganizer.scan.ScanEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ModelStatus {
    data object Loading : ModelStatus
    data object Ready : ModelStatus
    data class Failed(val message: String) : ModelStatus
}

data class UiState(
    val model: ModelStatus = ModelStatus.Loading,
    val settings: AppSettings = AppSettings(),
    val scanning: Boolean = false,
    val progress: ScanProgress? = null,
    val summary: ScanSummary? = null,
    val candidates: List<Candidate> = emptyList(),
    val selected: Set<Uri> = emptySet(),
    val moving: Boolean = false,
    val moveReport: MoveReport? = null,
    val message: String? = null,
) {
    val selectedCandidates: List<Candidate>
        get() = candidates.filter { it.image.uri in selected }
}

/**
 * Estado de toda la app. Vive mientras la app esté abierta, así que el escaneo
 * continúa aunque se gire la pantalla o se cambie de pestaña.
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val _state = MutableStateFlow(UiState(settings = store.load()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var tagger: Tagger? = null
    private var scanJob: Job? = null
    private var pendingMove: List<Candidate> = emptyList()

    init {
        loadModel()
    }

    fun loadModel() {
        if (tagger != null) return
        _state.update { it.copy(model = ModelStatus.Loading) }
        viewModelScope.launch {
            try {
                tagger = withContext(Dispatchers.IO) { Tagger.load(getApplication<Application>()) }
                _state.update { it.copy(model = ModelStatus.Ready) }
            } catch (e: Throwable) {
                _state.update { it.copy(model = ModelStatus.Failed(e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    fun startScan() {
        val t = tagger ?: return showMessage("El reconocimiento todavía no está listo.")
        if (scanJob?.isActive == true) return
        val settings = _state.value.settings
        if (settings.enabled.isEmpty()) return showMessage("Activá al menos un personaje en Configurar.")

        _state.update {
            it.copy(
                scanning = true, candidates = emptyList(), selected = emptySet(),
                summary = null, moveReport = null, progress = ScanProgress("Buscando imágenes…", 0, 0, 0),
            )
        }
        scanJob = viewModelScope.launch {
            try {
                val summary = ScanEngine(getApplication<Application>(), t).run(
                    settings,
                    onProgress = { p -> _state.update { it.copy(progress = p) } },
                    onFound = { c ->
                        _state.update {
                            it.copy(
                                candidates = it.candidates + c,
                                // Los duplicados aparecen, pero sin marcar.
                                selected = if (c.duplicate == DuplicateKind.NONE) it.selected + c.image.uri else it.selected,
                            )
                        }
                    },
                )
                _state.update { it.copy(scanning = false, progress = null, summary = summary) }
            } catch (e: CancellationException) {
                _state.update {
                    it.copy(
                        scanning = false, progress = null,
                        summary = ScanSummary(it.progress?.done ?: 0, it.candidates.size, 0, 0, cancelled = true),
                    )
                }
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(scanning = false, progress = null, message = "Error al escanear: ${e.message}") }
            }
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
    }

    fun toggle(uri: Uri) = _state.update {
        it.copy(selected = if (uri in it.selected) it.selected - uri else it.selected + uri)
    }

    fun select(candidates: List<Candidate>, value: Boolean) = _state.update { s ->
        val uris = candidates.map { it.image.uri }.toSet()
        s.copy(selected = if (value) s.selected + uris else s.selected - uris)
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _state.update { it.copy(settings = transform(it.settings)) }
        store.save(_state.value.settings)
    }

    /** Prepara el diálogo del sistema que pide permiso para mover las imágenes. */
    fun prepareMove(): IntentSenderRequest? {
        val items = _state.value.selectedCandidates
        if (items.isEmpty()) {
            showMessage("No hay imágenes seleccionadas.")
            return null
        }
        if (items.size > MAX_MOVE_BATCH) {
            showMessage("Seleccioná hasta $MAX_MOVE_BATCH imágenes por vez.")
            return null
        }
        pendingMove = items
        val request = MediaStore.createWriteRequest(
            getApplication<Application>().contentResolver, items.map { it.image.uri },
        )
        return IntentSenderRequest.Builder(request.intentSender).build()
    }

    fun onWriteResult(granted: Boolean) {
        val items = pendingMove
        pendingMove = emptyList()
        if (!granted || items.isEmpty()) return showMessage("No se movió ninguna imagen.")

        _state.update { it.copy(moving = true, moveReport = null) }
        viewModelScope.launch {
            val moved = HashSet<Uri>()
            withContext(Dispatchers.IO) {
                for (c in items) {
                    if (MediaRepository.moveToTarget(getApplication<Application>(), c.image)) moved += c.image.uri
                }
            }
            _state.update {
                it.copy(
                    moving = false,
                    moveReport = MoveReport(moved = moved.size, failed = items.size - moved.size),
                    candidates = it.candidates.filterNot { c -> c.image.uri in moved },
                    selected = it.selected - moved,
                )
            }
        }
    }

    fun showMessage(text: String) = _state.update { it.copy(message = text) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        scanJob?.cancel()
        tagger?.close()
    }

    private companion object {
        const val MAX_MOVE_BATCH = 1000
    }
}
