package com.animeorganizer

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import com.animeorganizer.data.MediaImage
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.SystemBatches
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** De dónde viene una imagen: la app que la creó o, si no se sabe, su carpeta. */
data class ImageSource(
    val id: String,
    val label: String,
    val detail: String,
    val count: Int,
    /** Parece ser Anime Studio por su nombre de app, carpeta o archivos. */
    val looksLikeAnimeStudio: Boolean,
)

enum class StudioSort(val label: String) {
    NEWEST("Más nuevas"),
    OLDEST("Más viejas"),
    LARGEST("Más pesadas"),
    NAME("Nombre"),
}

data class StudioState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val sources: List<ImageSource> = emptyList(),
    val chosen: Set<String> = emptySet(),
    /** Todas las imágenes de las fuentes elegidas. */
    val images: List<MediaImage> = emptyList(),
    val query: String = "",
    val sort: StudioSort = StudioSort.NEWEST,
    val selected: Set<Uri> = emptySet(),
    val working: Boolean = false,
    val report: String? = null,
) {
    /** Lo que se muestra: búsqueda por nombre + orden elegido. */
    val visible: List<MediaImage>
        get() {
            val q = query.trim()
            val filtered = if (q.isEmpty()) images else images.filter { it.name.contains(q, ignoreCase = true) }
            return when (sort) {
                StudioSort.NEWEST -> filtered.sortedByDescending { it.dateModified }
                StudioSort.OLDEST -> filtered.sortedBy { it.dateModified }
                StudioSort.LARGEST -> filtered.sortedByDescending { it.sizeBytes }
                StudioSort.NAME -> filtered.sortedBy { it.name.lowercase() }
            }
        }

    val selectedBytes: Long get() = images.filter { it.uri in selected }.sumOf { it.sizeBytes }
}

/**
 * Busca, ordena, organiza o elimina las imágenes creadas por Anime Studio (u otra
 * app o carpeta que el usuario elija). Android 11+ registra qué app creó cada
 * archivo; eso es lo que se usa para reconocerlas.
 */
class Studio(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = app.getSharedPreferences("studio", Application.MODE_PRIVATE)
    private val _state = MutableStateFlow(StudioState())
    val state: StateFlow<StudioState> = _state.asStateFlow()

    private var all: List<MediaImage> = emptyList()
    private var pending: Pair<Action, SystemBatches<MediaImage>>? = null

    private enum class Action { MOVE, TRASH }

    fun load() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true) }
        scope.launch {
            val (images, sources) = withContext(Dispatchers.IO) {
                val images = runCatching { MediaRepository.queryImages(app) }.getOrDefault(emptyList())
                images to buildSources(images)
            }
            all = images
            val saved = prefs.getStringSet("sources", null)
            val chosen = saved?.filter { id -> sources.any { it.id == id } }?.toSet()
                ?: sources.filter { it.looksLikeAnimeStudio }.map { it.id }.toSet()
            _state.update {
                it.copy(loading = false, loaded = true, sources = sources).withSources(chosen)
            }
        }
    }

    private fun StudioState.withSources(chosen: Set<String>): StudioState {
        val images = all.filter { sourceId(it) in chosen }
        val uris = images.map { it.uri }.toSet()
        return copy(chosen = chosen, images = images, selected = selected.filter { it in uris }.toSet())
    }

    fun toggleSource(id: String) {
        _state.update { s -> s.withSources(if (id in s.chosen) s.chosen - id else s.chosen + id) }
        prefs.edit().putStringSet("sources", _state.value.chosen).apply()
    }

    fun setQuery(q: String) = _state.update { it.copy(query = q) }
    fun setSort(sort: StudioSort) = _state.update { it.copy(sort = sort) }

    fun toggle(uri: Uri) = _state.update {
        it.copy(selected = if (uri in it.selected) it.selected - uri else it.selected + uri)
    }

    fun selectVisible(value: Boolean) = _state.update { s ->
        val uris = s.visible.map { it.uri }.toSet()
        s.copy(selected = if (value) s.selected + uris else s.selected - uris)
    }

    private fun selectedImages() = _state.value.images.filter { it.uri in _state.value.selected }

    /** Mover a Pictures/Anime Studio: pide permiso al sistema. */
    fun prepareMove(): IntentSenderRequest? {
        val items = selectedImages().filterNot { MediaRepository.normalize(it.relativePath) == TARGET }
        if (items.isEmpty()) return null.also { report("Las imágenes marcadas ya están en $TARGET_DISPLAY.") }
        return start(Action.MOVE, items)
    }

    /** Enviar a la papelera: Android pide confirmación y se pueden recuperar unos 30 días. */
    fun prepareTrash(): IntentSenderRequest? {
        val items = selectedImages()
        if (items.isEmpty()) return null
        return start(Action.TRASH, items)
    }

    /** Con muchas imágenes, Android pide confirmación en bloques ([SystemBatches]). */
    private fun start(action: Action, items: List<MediaImage>): IntentSenderRequest? {
        val batches = SystemBatches(items) { it.uri }
        pending = action to batches
        if (action == Action.MOVE && MediaRepository.canWriteAll(app)) {
            batches.grantAll()
            return onSystemResult(true)
        }
        return requestFor(action, batches)
    }

    private fun requestFor(action: Action, batches: SystemBatches<MediaImage>): IntentSenderRequest {
        val uris = batches.current()!!
        val request = if (action == Action.TRASH) MediaRepository.trashRequest(app, uris)
        else MediaStore.createWriteRequest(app.contentResolver, uris)
        return IntentSenderRequest.Builder(request.intentSender).build()
    }

    /** Devuelve el siguiente diálogo del sistema si quedan bloques por confirmar. */
    fun onSystemResult(granted: Boolean): IntentSenderRequest? {
        val (action, batches) = pending ?: return null
        if (batches.onResult(granted)) return requestFor(action, batches)
        pending = null
        val items: List<MediaImage> = batches.granted
        if (items.isEmpty()) return null.also { report("Operación cancelada.") }
        when (action) {
            // La papelera la aplica el propio sistema al aceptar.
            Action.TRASH -> {
                report("${items.size} imágenes enviadas a la papelera (se pueden recuperar unos 30 días).")
                reloadAfterChange()
            }
            Action.MOVE -> {
                _state.update { it.copy(working = true) }
                scope.launch {
                    val moved = withContext(Dispatchers.IO) {
                        items.count { MediaRepository.moveTo(app, it.uri, TARGET, it.name) }
                    }
                    _state.update { it.copy(working = false) }
                    report(
                        "$moved imágenes movidas a $TARGET_DISPLAY" +
                            if (moved < items.size) " (${items.size - moved} no se pudieron mover)." else ".",
                    )
                    reloadAfterChange()
                }
            }
        }
        return null
    }

    private fun reloadAfterChange() {
        _state.update { it.copy(selected = emptySet()) }
        load()
    }

    private fun report(text: String) = _state.update { it.copy(report = text) }

    fun consumeReport() = _state.update { it.copy(report = null) }

    private fun sourceId(image: MediaImage): String =
        image.ownerPackage?.let { "app:$it" } ?: "dir:${MediaRepository.normalize(image.relativePath)}"

    private fun buildSources(images: List<MediaImage>): List<ImageSource> {
        val pm = app.packageManager
        return images.groupBy(::sourceId).map { (id, list) ->
            val pkg = list.first().ownerPackage
            val folder = MediaRepository.normalize(list.first().relativePath).trimEnd('/')
            val label = if (pkg != null) appLabel(pm, pkg) ?: pkg else folder.ifEmpty { "(raíz)" }
            val detail = if (pkg != null) pkg else "Carpeta"
            val looks = looksLikeAnimeStudio(label) || looksLikeAnimeStudio(pkg ?: "") ||
                list.any { looksLikeAnimeStudio(it.relativePath) } ||
                list.count { looksLikeAnimeStudio(it.name) } * 2 > list.size
            ImageSource(id, label, detail, list.size, looks)
        }.sortedWith(compareByDescending<ImageSource> { it.looksLikeAnimeStudio }.thenByDescending { it.count })
    }

    private fun appLabel(pm: PackageManager, pkg: String): String? = runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    companion object {
        val TARGET: String get() = MediaRepository.base + "Anime Studio/"
        val TARGET_DISPLAY: String get() = TARGET.trimEnd('/')

        /** "Anime Studio", "AnimeStudio", "anime_studio", "com.x.animestudio"… */
        fun looksLikeAnimeStudio(text: String): Boolean =
            text.lowercase().filter { it in 'a'..'z' }.contains("animestudio")
    }
}
