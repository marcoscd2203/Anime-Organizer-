package com.animeorganizer.search

import android.app.Application
import android.net.Uri
import com.animeorganizer.ModelStatus
import com.animeorganizer.cloud.CloudDest
import com.animeorganizer.cloud.CloudUploader
import com.animeorganizer.cloud.OneDriveAuth
import com.animeorganizer.Organizer
import com.animeorganizer.data.MediaImage
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.TagIndex
import com.animeorganizer.ml.EvidenceEngine
import com.animeorganizer.ml.TagVocab
import com.animeorganizer.ml.TrackedTags
import com.animeorganizer.scan.ColorFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * El buscador: entiende la consulta ([QueryResolver], con los datos de internet del personaje)
 * y la compara con el índice de etiquetas de la galería ([TagIndex]).
 *
 * No hace falta preparar nada antes: al buscar, si hay imágenes que la IA todavía no miró, se
 * analizan solas en segundo plano y los resultados aparecen a medida que avanza. Cada imagen se
 * analiza una sola vez; las búsquedas siguientes sobre lo ya analizado son instantáneas.
 */
class SearchController(private val app: Application, private val organizer: Organizer) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val online = OnlineLookup(app)
    private val setup = scope.async(Dispatchers.Default) {
        val vocab = TagVocab.get(app)
        vocab to QueryResolver(vocab, online)
    }

    /** Una condición tal como se muestra en pantalla. */
    data class Chip(
        val label: String,
        /** Qué etiquetas se usan ("pink hair", "rasgos: pointy ears, elf…"). */
        val detail: String,
        val kind: Term.Kind,
        val exclude: Boolean,
        val online: Boolean,
    )

    data class Hit(
        val image: MediaImage,
        val score: Float,
        /** Se encontró por los rasgos del personaje, no porque la IA lo reconociera. */
        val approx: Boolean,
    )

    data class State(
        val query: String = "",
        val busy: Boolean = false,
        val status: String? = null,
        val chips: List<Chip> = emptyList(),
        /** null: todavía no se buscó nada. */
        val results: List<Hit>? = null,
        /** Imágenes de la galería que todavía no se analizaron para el buscador. */
        val pending: Int = 0,
        val galleryCount: Int = 0,
        val moving: Boolean = false,
        val message: String? = null,
        /** Últimas búsquedas, la más nueva primero. */
        val recent: List<String> = emptyList(),
        /** La IA está analizando imágenes para esta búsqueda. */
        val analyzing: Boolean = false,
        /** Colores de pelo del filtro ("turquesa"): solo se analizan imágenes con esos colores. */
        val filterColors: List<String> = emptyList(),
        /** Subida directa a la nube en curso. */
        val upload: Upload? = null,
    )

    data class Upload(val dest: CloudDest, val done: Int, val total: Int)

    /**
     * Un personaje guardado en «Mis personajes»: se busca solo, como Miku y Teto.
     * Con sus rasgos de internet se arma el filtro de color y se analizan solas las imágenes
     * que tienen su color de pelo.
     */
    data class Tracked(
        /** Lo que se escribió para agregarlo (se vuelve a buscar con esto). */
        val query: String,
        val label: String,
        /** Colores de pelo del filtro; vacío: su pelo no se puede filtrar por color. */
        val colors: List<String> = emptyList(),
        /** Imágenes donde la IA lo reconoce (null: todavía no se contó). */
        val found: Int? = null,
        /** Parecidas por rasgos. */
        val similar: Int = 0,
        /** Imágenes con su color que faltan analizar. */
        val pending: Int = 0,
    )

    private val history = app.getSharedPreferences("search_history", android.content.Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State(recent = loadRecent()))
    val state: StateFlow<State> = _state.asStateFlow()

    private var terms: List<Term> = emptyList()
    private var searchJob: Job? = null
    private var gallery: List<MediaImage> = emptyList()
    private var galleryAt = 0L
    /** Una puntuación a la vez: la última pedida es la que queda en pantalla. */
    private val scoring = Mutex()
    /** Búsqueda que ya puso a analizar la galería (para no reanudar si se pausa a mano). */
    private var analyzedFor: String? = null
    /** Filtro de color de la búsqueda actual (null: se analiza todo). */
    private var filter: ColorFilter? = null
    private var uploadJob: Job? = null

    private val savedChars = app.getSharedPreferences("characters", android.content.Context.MODE_PRIVATE)
    private val _tracked = MutableStateFlow(loadTracked())
    /** «Mis personajes». */
    val tracked: StateFlow<List<Tracked>> = _tracked.asStateFlow()
    /** Condiciones de cada personaje guardado (resueltas una vez; internet queda en caché). */
    private val trackedTerms = HashMap<String, List<Term>>()
    /** Para no reanudar en bucle el análisis automático con lo mismo. */
    private var autoKey: String? = null
    private var autoPaused = false
    private var trackedAt = 0L
    /** Lo que se iba a subir a OneDrive mientras se iniciaba sesión. */
    private var waitingOneDrive: List<MediaImage>? = null

    init {
        // Volvió el inicio de sesión de Microsoft: se sube lo que estaba esperando.
        scope.launch {
            OneDriveAuth.logins.collect { ok ->
                val images = waitingOneDrive ?: return@collect
                waitingOneDrive = null
                if (ok) upload(CloudDest.ONEDRIVE, images) { OneDriveAuth.accessToken(app) }
                else _state.update { it.copy(message = "No se pudo iniciar sesión en OneDrive.") }
            }
        }
        // Cuando el índice suma imágenes (se está preparando el buscador), se recalcula.
        scope.launch {
            organizer.state.map { it.indexVersion }.distinctUntilChanged().collect {
                if (terms.isNotEmpty() || _state.value.results == null) rescore(refreshGallery = false)
                // Los contadores de «Mis personajes», a lo sumo cada tanto mientras se analiza.
                if (_tracked.value.isNotEmpty() && System.currentTimeMillis() - trackedAt > TRACKED_EVERY_MS) {
                    refreshTracked(auto = false)
                }
            }
        }
        // Si la IA todavía cargaba o estaba la búsqueda de Miku y Teto, se analiza cuando se libere.
        scope.launch {
            organizer.state.map { Triple(it.model is ModelStatus.Ready, it.scanning, it.indexing) }
                .distinctUntilChanged()
                .collect { (_, _, indexing) ->
                    val was = _state.value.analyzing
                    _state.update { it.copy(analyzing = indexing && analyzedFor != null) }
                    if (!indexing && organizer.indexCancelledByUser) autoPaused = true
                    if (was && !indexing) finishedAnalyzing() else maybeAnalyze()
                    // Al abrir la app y al terminar cada análisis: se cuentan los personajes
                    // guardados y se analizan las imágenes nuevas con su color.
                    if (!indexing) refreshTracked(auto = true)
                }
        }
    }

    /** Analiza las imágenes que faltan para la búsqueda actual (una vez por búsqueda). */
    private fun maybeAnalyze() {
        val s = _state.value
        if (terms.none { it.kind != Term.Kind.UNKNOWN && !it.exclude }) return
        if (s.pending == 0 || analyzedFor == s.query) return
        val o = organizer.state.value
        if (o.indexing || o.scanning || o.model !is ModelStatus.Ready) return
        analyzedFor = s.query
        _state.update { it.copy(analyzing = true) }
        organizer.startIndexing(quiet = true, filter = filter)
    }

    /** El botón «Seguir analizando» / «Analizar ahora». */
    fun analyzeNow() {
        autoPaused = false
        organizer.startIndexing(filter = if (terms.isEmpty()) null else filter)
    }

    // ---------- Mis personajes ----------

    private fun loadTracked(): List<Tracked> = runCatching {
        val arr = org.json.JSONArray(savedChars.getString(KEY_CHARS, null) ?: "[]")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Tracked(o.getString("q"), o.optString("label", o.getString("q")))
        }
    }.getOrDefault(emptyList())

    private fun saveTracked(list: List<Tracked>) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(org.json.JSONObject().put("q", it.query).put("label", it.label)) }
        savedChars.edit().putString(KEY_CHARS, arr.toString()).apply()
        _tracked.value = list
    }

    fun isTracked(query: String) = _tracked.value.any { it.query.equals(query.trim(), ignoreCase = true) }

    /**
     * Agrega un personaje a «Mis personajes»: busca sus rasgos en internet, arma el filtro con
     * su color de pelo y empieza a analizar solas las imágenes de ese color. No hace falta
     * analizar todo el teléfono antes.
     */
    fun addCharacter(name: String) {
        val q = name.trim()
        if (q.isEmpty()) return
        if (isTracked(q)) {
            _state.update { it.copy(message = "«$q» ya está en Mis personajes.") }
            return
        }
        scope.launch {
            _state.update { it.copy(busy = true, status = "Buscando a «$q» en internet…") }
            try {
                val (vocab, resolver) = setup.await()
                val found = resolver.resolve(q) { s -> _state.update { it.copy(status = s) } }
                    .filter { !it.exclude && it.kind != Term.Kind.UNKNOWN }
                if (found.none { it.kind == Term.Kind.CHARACTER || it.kind == Term.Kind.TRAITS }) {
                    _state.update {
                        it.copy(message = "No encontré a «$q» como personaje. Probá con su nombre en romaji o en inglés (ej.: frieren, rem).")
                    }
                    return@launch
                }
                trackedTerms[q.lowercase()] = found
                val label = found.joinToString(" ") { it.label }.replaceFirstChar { it.uppercase() }
                saveTracked(_tracked.value + Tracked(q, label))
                autoPaused = false
                val colors = filterFor(found, vocab)?.colors.orEmpty()
                _state.update {
                    it.copy(
                        message = if (colors.isEmpty()) {
                            "$label agregado. Su color de pelo no sirve para filtrar: se analiza todo cuando lo abras."
                        } else {
                            "$label agregado: se analizan solas las imágenes con pelo ${colors.joinToString(" y ")}."
                        },
                    )
                }
                refreshTracked(auto = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(message = "No se pudo agregar «$q»: ${e.message}") }
            } finally {
                _state.update { it.copy(busy = false, status = null) }
            }
        }
    }

    fun removeCharacter(query: String) {
        trackedTerms.remove(query.lowercase())
        saveTracked(_tracked.value.filterNot { it.query == query })
    }

    /**
     * Cuenta lo encontrado de cada personaje guardado y, con [auto], analiza las imágenes que
     * faltan y tienen el color de alguno (igual que la búsqueda de Miku y Teto al abrir la app).
     */
    private suspend fun refreshTracked(auto: Boolean) {
        val list = _tracked.value
        if (list.isEmpty()) return
        trackedAt = System.currentTimeMillis()
        val (vocab, resolver) = setup.await()
        for (t in list) {
            val k = t.query.lowercase()
            if (k in trackedTerms) continue
            val found = runCatching { resolver.resolve(t.query) }.getOrNull()
                ?.filter { !it.exclude && it.kind != Term.Kind.UNKNOWN }
            if (!found.isNullOrEmpty()) trackedTerms[k] = found
        }
        val index = organizer.awaitIndex()
        val colors = organizer.awaitColors()
        val excluded = organizer.state.value.settings.excludedFolders
        val images = scoring.withLock {
            val now = System.currentTimeMillis()
            if (gallery.isEmpty() || now - galleryAt > GALLERY_TTL_MS) {
                gallery = withContext(Dispatchers.IO) { runCatching { MediaRepository.queryImages(app) }.getOrDefault(gallery) }
                galleryAt = now
            }
            gallery
        }
        val group = vocab.indexOf(TrackedTags.GROUP)
        val (updated, union, unionPending) = withContext(Dispatchers.Default) {
            val waiting = images.filter { img ->
                img.cacheKey !in index && (MediaRepository.isInTarget(img) || !MediaRepository.isExcluded(img, excluded))
            }
            val filters = ArrayList<ColorFilter>()
            val updated = list.map { t ->
                val ts = trackedTerms[t.query.lowercase()] ?: return@map t
                val f = filterFor(ts, vocab)
                if (f != null) filters += f
                val wanted = ts.filter { it.kind == Term.Kind.CHARACTER || it.kind == Term.Kind.SERIES }
                    .flatMapTo(HashSet()) { it.tags.toList() }
                var exact = 0
                var similar = 0
                for (img in images) {
                    val entry = index[img.cacheKey] ?: continue
                    if (entry.isEmpty()) continue
                    val (_, approx) = score(ts, entry, vocab, wanted, group) ?: continue
                    if (approx) similar++ else exact++
                }
                val pending = if (f == null) waiting.size else waiting.count { colors[it.cacheKey]?.let(f::passes) != false }
                t.copy(colors = f?.colors.orEmpty(), found = exact, similar = similar, pending = pending)
            }
            val union = ColorFilter.anyOf(filters)
            Triple(updated, union, if (union == null) 0 else waiting.count { colors[it.cacheKey]?.let(union::passes) != false })
        }
        // Puede haberse quitado o agregado uno mientras se contaba.
        _tracked.value = _tracked.value.map { cur -> updated.firstOrNull { it.query == cur.query } ?: cur }
        if (!auto || autoPaused || union == null || unionPending == 0) return
        val o = organizer.state.value
        if (o.indexing || o.scanning || o.model !is ModelStatus.Ready) return
        // Una búsqueda abierta con imágenes por analizar tiene prioridad.
        if (terms.isNotEmpty() && _state.value.pending > 0 && analyzedFor != _state.value.query) return
        val key = "${union.key}#$unionPending"
        if (key == autoKey) return
        autoKey = key
        organizer.startIndexing(quiet = true, filter = union)
    }

    /**
     * Filtro de color a partir de los colores de pelo de cada condición (los rasgos del
     * personaje traídos de internet, o "pink hair" escrito a mano). Las series no filtran:
     * cada personaje tiene otro color.
     */
    private fun filterFor(terms: List<Term>, vocab: TagVocab): ColorFilter? {
        val groups = terms.filter {
            !it.exclude && (it.kind == Term.Kind.CHARACTER || it.kind == Term.Kind.TAG || it.kind == Term.Kind.TRAITS)
        }.map { t -> (t.tags.toList() + t.profile.toList()).filter { it in vocab.names.indices }.map { vocab.names[it] } }
        return ColorFilter.from(groups, organizer.state.value.settings.searchMode)
    }

    private fun finishedAnalyzing() {
        scope.launch {
            rescore(refreshGallery = false)
            val s = _state.value
            val hits = s.results ?: return@launch
            if (s.pending > 0 || analyzedFor != s.query) return@launch
            _state.update {
                it.copy(
                    message = if (hits.isEmpty()) {
                        "Análisis terminado: no se encontró «${s.query}» en la galería."
                    } else {
                        "Análisis terminado: ${hits.size} imágenes de «${s.query}». Tocá «Organizar» para moverlas a una carpeta nueva."
                    },
                )
            }
        }
    }

    fun search(query: String) {
        val q = query.trim()
        analyzedFor = null
        _state.update { it.copy(query = q) }
        searchJob?.cancel()
        if (q.isEmpty()) {
            clear()
            return
        }
        lateinit var job: Job
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            _state.update { it.copy(busy = true, status = "Buscando los rasgos en internet…") }
            try {
                val (_, resolver) = setup.await()
                terms = resolver.resolve(q) { s -> _state.update { it.copy(status = s) } }
                _state.update { it.copy(chips = terms.map(::chipOf), status = "Buscando esas imágenes en el teléfono…") }
                if (terms.any { it.kind != Term.Kind.UNKNOWN }) addRecent(q)
                rescore(refreshGallery = true)
                maybeAnalyze()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(message = "No se pudo buscar: ${e.message}") }
            } finally {
                // Si ya empezó otra búsqueda, esa maneja el indicador.
                if (searchJob === job) _state.update { it.copy(busy = false, status = null) }
            }
        }
        searchJob = job
        job.start()
    }

    /** Quita una condición (la ficha con la X). */
    fun removeChip(index: Int) {
        if (index !in terms.indices) return
        terms = terms.filterIndexed { i, _ -> i != index }
        _state.update { it.copy(chips = terms.map(::chipOf), query = terms.joinToString(" ") { t -> (if (t.exclude) "sin " else "") + t.label }) }
        if (terms.isEmpty()) clear() else scope.launch { rescore(refreshGallery = false) }
    }

    fun clear() {
        searchJob?.cancel()
        terms = emptyList()
        _state.update { it.copy(query = "", chips = emptyList(), results = null, busy = false, status = null) }
        scope.launch { rescore(refreshGallery = false) }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    // ---------- Búsquedas recientes ----------

    private fun loadRecent(): List<String> = runCatching {
        val arr = org.json.JSONArray(history.getString(KEY_RECENT, null) ?: "[]")
        (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun saveRecent(list: List<String>) {
        history.edit().putString(KEY_RECENT, org.json.JSONArray(list).toString()).apply()
        _state.update { it.copy(recent = list) }
    }

    private fun addRecent(q: String) =
        saveRecent((listOf(q) + _state.value.recent.filterNot { it.equals(q, ignoreCase = true) }).take(MAX_RECENT))

    /** Quita una búsqueda de la lista de recientes. */
    fun forgetRecent(q: String) = saveRecent(_state.value.recent - q)

    fun clearRecent() = saveRecent(emptyList())

    /** Sugerencias de etiquetas para lo que se está escribiendo. */
    suspend fun suggest(prefix: String): List<String> {
        if (prefix.length < 2) return emptyList()
        val (_, resolver) = setup.await()
        return withContext(Dispatchers.Default) { resolver.suggest(prefix) }
    }

    /** Lo que la IA vio en una imagen (para el visor): etiquetas con su probabilidad. */
    suspend fun tagsOf(image: MediaImage, limit: Int = 14): List<Pair<String, Float>> {
        val (vocab, _) = setup.await()
        val entry = organizer.awaitIndex()[image.cacheKey] ?: return emptyList()
        return TagIndex.decode(entry)
            .filter { (i, p) -> !vocab.isRating(i) && p >= 0.35f }
            .take(limit)
            .map { (i, p) -> vocab.names[i].replace('_', ' ') to p }
    }

    // ---------- Puntuación ----------

    private suspend fun rescore(refreshGallery: Boolean) = scoring.withLock { rescoreLocked(refreshGallery) }

    private suspend fun rescoreLocked(refreshGallery: Boolean) {
        val index = organizer.awaitIndex()
        val now = System.currentTimeMillis()
        if (refreshGallery || gallery.isEmpty() || now - galleryAt > GALLERY_TTL_MS) {
            gallery = withContext(Dispatchers.IO) { runCatching { MediaRepository.queryImages(app) }.getOrDefault(gallery) }
            galleryAt = now
        }
        val excluded = organizer.state.value.settings.excludedFolders
        val current = terms
        val images = gallery
        val colors = organizer.awaitColors()
        val f = if (current.isEmpty()) null else filterFor(current, TagVocab.get(app))
        filter = f
        val (hits, pending) = withContext(Dispatchers.Default) {
            // Las que ya se sabe que no tienen el color buscado no hace falta analizarlas.
            val pending = images.count { img ->
                img.cacheKey !in index && (MediaRepository.isInTarget(img) || !MediaRepository.isExcluded(img, excluded)) &&
                    (f == null || colors[img.cacheKey]?.let(f::passes) != false)
            }
            val active = current.filter { it.kind != Term.Kind.UNKNOWN }
            val hits = if (active.isEmpty()) {
                emptyList()
            } else {
                val vocab = TagVocab.get(app)
                // Personajes pedidos: si aparece otro con más seguridad, es un parecido.
                val wanted = active.filter {
                    !it.exclude && (it.kind == Term.Kind.CHARACTER || it.kind == Term.Kind.SERIES)
                }.flatMapTo(HashSet()) { it.tags.toList() }
                val group = vocab.indexOf(TrackedTags.GROUP)
                images.mapNotNull { img ->
                    val entry = index[img.cacheKey] ?: return@mapNotNull null
                    if (entry.isEmpty()) return@mapNotNull null
                    score(active, entry, vocab, wanted, group)?.let { (s, approx) -> Hit(img, s, approx) }
                }
                    // Primero lo que la IA reconoce; después lo parecido por rasgos.
                    .sortedWith(compareBy<Hit> { it.approx }.thenByDescending { it.score })
            }
            hits to pending
        }
        _state.update {
            it.copy(
                results = if (current.isEmpty()) null else hits,
                pending = pending,
                galleryCount = images.size,
                filterColors = f?.colors.orEmpty(),
            )
        }
    }

    /**
     * Media geométrica de las condiciones: todas tienen que cumplirse bastante.
     *
     * Para que salga sobre todo el personaje pedido:
     * - Si la IA lo reconoce en la imagen, eso manda.
     * - Los rasgos (pelo, ojos, ropa) son solo un respaldo para cuando la IA no lo reconoce,
     *   y tienen que coincidir mucho: si no, aparecen personajes parecidos.
     * - Si la IA reconoce con seguridad a OTRO personaje, los rasgos no cuentan
     *   (es un parecido, no el pedido). Si ese otro se ve más claro que el pedido y al pedido
     *   lo ve con poca seguridad, la imagen no sale; si lo ve bien (imagen de grupo), baja.
     * - En imágenes con varias chicas los rasgos no cuentan: el color de pelo puede ser de una
     *   y el peinado de otra.
     */
    private fun score(
        terms: List<Term>,
        entry: ByteArray,
        vocab: TagVocab,
        wanted: Set<Int>,
        group: Int,
    ): Pair<Float, Boolean>? {
        val solo = if (group >= 0) EvidenceEngine.soloFactor(TagIndex.prob(entry, group)) else 1f
        // El otro personaje más claro de la imagen (solo importa si se busca un personaje).
        var other = 0f
        if (wanted.isNotEmpty() || terms.any { it.kind == Term.Kind.TRAITS && !it.exclude }) {
            var j = 0
            while (j + 2 < entry.size) {
                val tag = ((entry[j].toInt() and 0xFF) shl 8) or (entry[j + 1].toInt() and 0xFF)
                val p = (entry[j + 2].toInt() and 0xFF) / 255f
                if (p > other && tag < vocab.size && vocab.isCharacter(tag) && tag !in wanted) other = p
                j += 3
            }
        }
        var logSum = 0.0
        var approx = false
        for (t in terms) {
            var direct = 0f
            for (tag in t.tags) direct = max(direct, TagIndex.prob(entry, tag))
            var s = direct
            val character = t.kind == Term.Kind.CHARACTER || t.kind == Term.Kind.SERIES
            if (!t.exclude && character && direct >= DIRECT_MIN && other > direct) {
                // Hay otro personaje más claro. Si al pedido lo ve bien, es una imagen de grupo
                // y va más abajo; si apenas lo ve, es un parecido y no sale.
                s = if (direct >= DIRECT_SURE) direct * OTHER_PENALTY else 0f
            }
            if (t.profile.isNotEmpty() && (t.exclude || direct < DIRECT_MIN)) {
                var p = 0f
                for (j in t.profile.indices) p += t.weights[j] * TagIndex.prob(entry, t.profile[j])
                // Si la IA conoce al personaje y no lo ve, los rasgos solos cuentan menos.
                val traits = (if (t.tags.isEmpty()) p else p * TRAITS_FACTOR) * if (t.exclude) 1f else solo
                val usable = t.exclude || (traits >= MIN_TRAITS && other < OTHER_MAX)
                if (usable && traits > s) {
                    s = traits
                    if (!t.exclude) approx = true
                }
            }
            if (t.exclude) s = 1f - s
            if (s < MIN_TERM) return null
            logSum += ln(s.toDouble())
        }
        val total = exp(logSum / terms.size).toFloat()
        return if (total >= MIN_SCORE) total to approx else null
    }

    private fun chipOf(t: Term): Chip {
        val vocab = TagVocab.get(app)
        fun names(ids: IntArray, n: Int) = ids.take(n).joinToString(", ") { vocab.names[it].replace('_', ' ') } +
            if (ids.size > n) "…" else ""
        val detail = when (t.kind) {
            Term.Kind.UNKNOWN -> "no se entendió"
            Term.Kind.SERIES -> "${t.tags.size} personajes: ${names(t.tags, 3)}"
            Term.Kind.TRAITS -> "por rasgos: ${names(t.profile, 4)}"
            Term.Kind.CHARACTER -> names(t.tags, 1) + if (t.profile.isNotEmpty()) " (+ rasgos)" else ""
            Term.Kind.TAG -> names(t.tags, 3)
        }
        return Chip(t.label, detail, t.kind, t.exclude, t.online)
    }

    // ---------- Mover ----------

    /** Nombre de carpeta sugerido a partir de la búsqueda. */
    fun suggestedFolder(): String =
        terms.filter { !it.exclude && it.kind != Term.Kind.UNKNOWN }.joinToString(" ") { it.label }
            .ifBlank { _state.value.query }
            .let(::cleanFolder)
            .replaceFirstChar { it.uppercase() }

    fun cleanFolder(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim().take(60)

    /** Mueve a `<carpeta principal>/<carpeta>/` las imágenes ya autorizadas por Android. */
    fun move(images: List<MediaImage>, folder: String) {
        val name = cleanFolder(folder).ifEmpty { "Búsqueda" }
        val path = MediaRepository.base + "$name/"
        _state.update { it.copy(moving = true) }
        scope.launch {
            val moved = withContext(Dispatchers.IO) {
                images.count { MediaRepository.moveTo(app, it.uri, path, it.name) }
            }
            val failed = images.size - moved
            _state.update {
                it.copy(
                    moving = false,
                    message = "$moved imágenes movidas a ${MediaRepository.BASE_DISPLAY}/$name" +
                        if (failed > 0) " ($failed no se pudieron mover)." else ".",
                )
            }
            rescore(refreshGallery = true)
        }
    }

    // ---------- Nube ----------

    /** OneDrive: si falta iniciar sesión, la pantalla abre la página de Microsoft y esto queda esperando. */
    fun uploadOneDrive(images: List<MediaImage>): Boolean {
        if (!OneDriveAuth.signedIn(app)) {
            waitingOneDrive = images
            return false
        }
        upload(CloudDest.ONEDRIVE, images) { OneDriveAuth.accessToken(app) }
        return true
    }

    /** Sube a la nube, a una carpeta (o álbum) con el nombre de la búsqueda. */
    fun upload(dest: CloudDest, images: List<MediaImage>, token: suspend () -> String?) {
        if (images.isEmpty() || uploadJob?.isActive == true) return
        val folder = suggestedFolder().ifEmpty { "Búsqueda" }
        _state.update { it.copy(upload = Upload(dest, 0, images.size)) }
        uploadJob = scope.launch {
            try {
                val r = CloudUploader(app).upload(dest, images, folder, token) { n ->
                    _state.update { it.copy(upload = Upload(dest, n, images.size)) }
                }
                val where = if (dest == CloudDest.PHOTOS) "el álbum «Anime Organizer - $folder»" else "Anime Organizer/$folder"
                _state.update {
                    it.copy(
                        message = when {
                            r.uploaded == 0 -> "No se pudo subir a ${dest.label}" + (r.error?.let { e -> ": $e" } ?: ".")
                            r.failed == 0 -> "${r.uploaded} imágenes subidas a ${dest.label}, en $where."
                            else -> "${r.uploaded} imágenes subidas a ${dest.label} (${r.failed} fallaron" +
                                (r.error?.let { e -> ": $e" } ?: "") + ")."
                        },
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(message = "Subida cancelada.") }
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(message = "No se pudo subir a ${dest.label}: ${e.message}") }
            } finally {
                _state.update { it.copy(upload = null) }
            }
        }
    }

    fun cancelUpload() {
        uploadJob?.cancel()
    }

    /** Android ya las mandó a la papelera: se quitan de los resultados. */
    fun trashed(count: Int) {
        _state.update { it.copy(message = "$count imágenes enviadas a la papelera (se pueden recuperar unos 30 días).") }
        scope.launch { rescore(refreshGallery = true) }
    }

    fun imagesFor(uris: Set<Uri>): List<MediaImage> =
        _state.value.results.orEmpty().map { it.image }.filter { it.uri in uris }

    private companion object {
        const val MIN_TERM = 0.2f
        const val MIN_SCORE = 0.35f
        const val TRAITS_FACTOR = 0.6f
        /** Desde acá se toma como que la IA reconoce al personaje pedido. */
        const val DIRECT_MIN = 0.35f
        /** Desde acá la IA lo ve bien aunque haya otro personaje más claro (imagen de grupo). */
        const val DIRECT_SURE = 0.6f
        /** Coincidencia mínima de rasgos para mostrar un resultado aproximado. */
        const val MIN_TRAITS = 0.45f
        /** Si la IA ve a otro personaje con esta seguridad, los rasgos no cuentan. */
        const val OTHER_MAX = 0.5f
        /** Baja el puntaje cuando otro personaje se ve más claro que el pedido. */
        const val OTHER_PENALTY = 0.75f
        const val TRACKED_EVERY_MS = 20_000L
        const val KEY_CHARS = "list"
        const val GALLERY_TTL_MS = 60_000L
        const val MAX_RECENT = 10
        const val KEY_RECENT = "recent"
    }
}
