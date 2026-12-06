package com.animeorganizer.scan

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.CrashGuard
import com.animeorganizer.data.Fingerprint
import com.animeorganizer.data.ImageResult
import com.animeorganizer.data.MediaImage
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.ScanCache
import com.animeorganizer.data.ScanProgress
import com.animeorganizer.data.ScanSummary
import com.animeorganizer.data.SearchMode
import com.animeorganizer.data.TagIndex
import com.animeorganizer.ml.EvidenceEngine
import com.animeorganizer.ml.Tagger
import com.animeorganizer.ml.TrackedTags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Recorre las imágenes del teléfono lo más rápido posible:
 *  - Lo ya analizado se toma de la memoria de escaneo.
 *  - Un filtro de color descarta en milisegundos las imágenes sin los colores
 *    de los personajes, sin usar la IA.
 *  - Se usan las miniaturas del sistema en lugar de abrir cada foto completa.
 *  - Mientras la IA analiza un lote de imágenes, otros hilos ya preparan las siguientes.
 *  - Recortes y fotogramas extra solo cuando una imagen queda cerca de coincidir.
 */
class ScanEngine(
    private val context: Context,
    private val tagger: Tagger,
    private val memory: MutableMap<String, ScanCache.Entry>,
    private val guard: CrashGuard,
    /** Índice del buscador: se completa con lo que la IA ya analiza en la búsqueda. */
    private val index: TagIndex? = null,
) {
    class Output(val summary: ScanSummary, val fingerprints: List<Fingerprint>)

    /** Una imagen lista para la IA (o resuelta sin ella). */
    private sealed interface Prepared {
        val image: MediaImage

        class FromMemory(override val image: MediaImage, val entry: ScanCache.Entry) : Prepared
        class Filtered(override val image: MediaImage) : Prepared
        class Failed(override val image: MediaImage) : Prepared
        class ToAnalyze(
            override val image: MediaImage,
            val frames: List<Bitmap>,
            val previous: ScanCache.Entry?,
        ) : Prepared
    }

    suspend fun run(
        settings: AppSettings,
        onProgress: (ScanProgress) -> Unit,
        onResult: (ImageResult) -> Unit,
        onCheckpoint: () -> Unit,
    ): Output = withContext(Dispatchers.Default) {
        val started = SystemClock.elapsedRealtime()
        val resolver = context.contentResolver
        onProgress(ScanProgress("Buscando imágenes…", 0, 0))
        val all = MediaRepository.queryImages(context)
        val inTarget = all.filter(MediaRepository::isInTarget)
        val candidates = all.filterNot(MediaRepository::isInTarget)
        val toScan = candidates.filterNot { MediaRepository.isExcluded(it, settings.excludedFolders) }
        val excludedByFolder = candidates.size - toScan.size

        // 1. Huellas de lo que ya está organizado, para detectar duplicados.
        val fingerprints = ArrayList<Fingerprint>()
        inTarget.forEachIndexed { i, image ->
            ensureActive()
            onProgress(ScanProgress("Revisando ${MediaRepository.TARGET_DISPLAY}", i, inTarget.size))
            try {
                val known = memory[image.cacheKey]
                val entry = if (known?.sha != null && known.dHash != 0L) known else {
                    val bmp = ImageTools.loadPreview(resolver, image.uri, 256)
                    val dHash = ImageTools.dHash(bmp)
                    bmp.recycle()
                    ScanCache.Entry(
                        tags = known?.tags ?: FloatArray(TrackedTags.all.size),
                        frames = known?.frames?.coerceAtLeast(0) ?: 0,
                        cropsDone = known?.cropsDone ?: false,
                        dHash = dHash,
                        sha = ImageTools.sha256(resolver, image.uri),
                    ).also { memory[image.cacheKey] = it }
                }
                fingerprints += Fingerprint(entry.sha, entry.dHash, image.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Si una imagen del destino no se puede leer, no se compara.
            }
        }

        // 2. Preparación en paralelo + análisis con la IA, de a varias imágenes por vez.
        // Las imágenes que se estaban procesando cuando la app se cerró van al final, de a una.
        guard.broken?.let { key ->
            memory[key] = ScanCache.Entry(FloatArray(TrackedTags.all.size), ScanCache.Entry.BROKEN, false, 0L, null)
        }
        val suspects = guard.suspects
        val (later, main) = toScan.partition { it.cacheKey in suspects }
        val batch = tagger.batch
        val queue = Channel<Prepared>(capacity = QUEUE_SIZE + batch * 2)
        val next = AtomicInteger(0)
        var done = 0
        var fromMemory = 0
        var filtered = 0
        var analyzedByAi = 0
        var errors = 0
        var sinceCheckpoint = 0
        var lastCheckpoint = SystemClock.elapsedRealtime()
        var lastProgress = 0L
        val scanStart = SystemClock.elapsedRealtime()

        fun afterItems() {
            val now = SystemClock.elapsedRealtime()
            // Guardado frecuente: si Android cierra la app, no se pierde lo analizado.
            if (sinceCheckpoint > 0 &&
                (sinceCheckpoint >= CHECKPOINT_EVERY || now - lastCheckpoint >= CHECKPOINT_MS)
            ) {
                sinceCheckpoint = 0
                lastCheckpoint = now
                onCheckpoint()
            }
            if (now - lastProgress >= PROGRESS_MS || done == toScan.size) {
                lastProgress = now
                val seconds = (now - scanStart) / 1000f
                val rate = if (seconds > 1f) done / seconds else null
                onProgress(
                    ScanProgress(
                        phase = "Analizando imágenes",
                        done = done,
                        total = toScan.size,
                        etaSeconds = rate?.let { ((toScan.size - done) / it).toLong() },
                        perSecond = rate,
                        analyzedByAi = analyzedByAi,
                        skippedByFilter = filtered,
                    ),
                )
            }
        }

        fun handle(item: Prepared) {
            when (item) {
                is Prepared.FromMemory -> {
                    fromMemory++
                    emit(item.image, item.entry, onResult)
                }
                is Prepared.Filtered -> {
                    filtered++
                    sinceCheckpoint++ // El filtro también se recuerda.
                }
                is Prepared.Failed -> errors++
                is Prepared.ToAnalyze -> error("se analiza en lote")
            }
            done++
        }

        /** Analiza un lote y registra los resultados. */
        fun flush(pending: MutableList<Prepared.ToAnalyze>, alone: Boolean = false) {
            if (pending.isEmpty()) return
            val keys = pending.map { it.image.cacheKey }
            guard.begin(keys, alone)
            try {
                val entries = analyzeBatch(pending, settings)
                pending.forEachIndexed { i, item ->
                    val entry = entries[i]
                    if (entry == null) {
                        errors++ // Archivo dañado, sin permiso o demasiado grande.
                    } else {
                        memory[item.image.cacheKey] = entry
                        analyzedByAi++
                        sinceCheckpoint++
                        emit(item.image, entry, onResult)
                    }
                    done++
                }
            } finally {
                guard.end(keys)
                pending.forEach { item -> item.frames.forEach { it.recycle() } }
                pending.clear()
            }
        }

        coroutineScope {
            val workers = List(PREP_WORKERS) {
                launch(Dispatchers.IO) {
                    while (true) {
                        val i = next.getAndIncrement()
                        if (i >= main.size) break
                        queue.send(prepare(main[i], settings))
                    }
                }
            }
            launch {
                workers.joinAll()
                queue.close()
            }

            val pending = ArrayList<Prepared.ToAnalyze>(batch)
            try {
                for (item in queue) {
                    ensureActive()
                    if (item is Prepared.ToAnalyze) {
                        pending += item
                        if (pending.size >= batch) flush(pending) // El último lote, incompleto, al final.
                    } else {
                        handle(item)
                    }
                    afterItems()
                }
                flush(pending)
                afterItems()
            } finally {
                pending.forEach { item -> item.frames.forEach { it.recycle() } }
                // Si se cancela, se liberan las imágenes que quedaron preparadas.
                while (true) {
                    val left = queue.tryReceive().getOrNull() ?: break
                    if (left is Prepared.ToAnalyze) left.frames.forEach { it.recycle() }
                }
            }
        }

        // 3. Las sospechosas de cerrar la app, de a una: si vuelve a pasar, se marca solo esa.
        for (image in later) {
            ensureActive()
            val item = prepare(image, settings, alone = true)
            if (item is Prepared.ToAnalyze) flush(mutableListOf(item), alone = true) else handle(item)
            afterItems()
        }

        Output(
            summary = ScanSummary(
                scanned = toScan.size,
                fromMemory = fromMemory,
                errors = errors,
                alreadyOrganized = inTarget.size,
                seconds = (SystemClock.elapsedRealtime() - started) / 1000,
                analyzedByAi = analyzedByAi,
                skippedByFilter = filtered,
                excludedByFolder = excludedByFolder,
            ),
            fingerprints = fingerprints,
        )
    }

    private fun emit(image: MediaImage, entry: ScanCache.Entry, onResult: (ImageResult) -> Unit) {
        onResult(ImageResult(image, entry.tags, entry.frames, entry.dHash, entry.sha))
    }

    /** Se ejecuta en los hilos de preparación: todo lo que no es la IA. */
    private fun prepare(image: MediaImage, settings: AppSettings, alone: Boolean = false): Prepared {
        val mode = settings.searchMode
        val key = image.cacheKey
        val cached = memory[key]
        if (cached != null && cached.analyzed && !needsMore(cached, settings)) {
            return Prepared.FromMemory(image, cached)
        }
        if (cached != null && cached.filtered && mode.colorFilter) return Prepared.Filtered(image)
        if (cached != null && cached.broken) return Prepared.Failed(image)
        // Se anota la imagen mientras se decodifica: si cierra la app, se sabe cuál fue.
        guard.begin(listOf(key), alone)
        try {
            return decodeAndFilter(image, settings, cached)
        } finally {
            guard.end(listOf(key))
        }
    }

    private fun decodeAndFilter(image: MediaImage, settings: AppSettings, cached: ScanCache.Entry?): Prepared {
        val mode = settings.searchMode
        val key = image.cacheKey
        try {

            val resolver = context.contentResolver
            val preview = ImageTools.loadPreview(resolver, image.uri, previewSide(mode))
            if (cached?.analyzed == true) {
                // Ya se analizó; solo faltan los recortes.
                return Prepared.ToAnalyze(image, listOf(preview), cached)
            }

            if (mode.colorFilter) {
                val colors = ImageTools.colorProfile(preview)
                val hasColor = colors.aqua >= mode.colorMin || colors.red >= mode.colorMin
                if (!hasColor && !(colors.grayscale && !mode.skipGrayscale)) {
                    preview.recycle()
                    // Se recuerda solo el descarte que vale en todos los modos con filtro
                    // (por debajo del umbral más permisivo, y no en blanco y negro).
                    val lenient = colors.aqua < COLOR_MIN_ANY_MODE && colors.red < COLOR_MIN_ANY_MODE
                    if (!colors.grayscale && lenient) {
                        memory[key] = ScanCache.Entry(
                            FloatArray(TrackedTags.all.size), ScanCache.Entry.FILTERED, false, 0L, null,
                        )
                    }
                    return Prepared.Filtered(image)
                }
            }

            if (image.isGif && mode.gifFrames > 1) {
                val frames = runCatching {
                    ImageTools.decodeGifFrames(resolver, image.uri, image.sizeBytes, mode.gifFrames, previewSide(mode))
                }.getOrDefault(emptyList())
                if (frames.isNotEmpty()) {
                    preview.recycle()
                    return Prepared.ToAnalyze(image, frames, null)
                }
            }
            return Prepared.ToAnalyze(image, listOf(preview), null)
        } catch (e: Throwable) {
            return Prepared.Failed(image)
        }
    }

    private fun needsMore(entry: ScanCache.Entry, settings: AppSettings): Boolean {
        val mode = settings.searchMode
        if (entry.cropsDone || mode.crops == 0) return false
        val evidence = EvidenceEngine.evaluateAll(entry.tags, settings.useTraits)
        return EvidenceEngine.nearMiss(evidence, settings, mode.nearMissFloor)
    }

    /**
     * Se ejecuta en el hilo de la IA. Las imágenes nuevas se analizan todas juntas en
     * una pasada; los fotogramas extra y recortes, solo para las que quedaron cerca.
     * Devuelve null para las imágenes que no se pudieron analizar.
     */
    private fun analyzeBatch(items: List<Prepared.ToAnalyze>, settings: AppSettings): List<ScanCache.Entry?> {
        val fresh = items.filter { it.previous == null }
        val firsts: Map<Prepared.ToAnalyze, FloatArray> = try {
            val scores = tagger.scoreAll(fresh.map { it.frames.first() }) { i, raw ->
                index?.put(fresh[i].image.cacheKey, raw)
            }
            fresh.zip(scores).toMap()
        } catch (e: Throwable) {
            emptyMap() // Si falla el lote completo, se prueba de a una.
        }
        return items.map { item ->
            try {
                analyze(item, settings, firsts[item])
            } catch (e: Throwable) {
                null
            }
        }
    }

    private fun analyze(item: Prepared.ToAnalyze, settings: AppSettings, first: FloatArray?): ScanCache.Entry {
        val mode = settings.searchMode
        val previous = item.previous
        val frames = item.frames
        val tags = previous?.tags?.copyOf() ?: FloatArray(TrackedTags.all.size)
        fun merge(r: FloatArray) {
            for (k in tags.indices) tags[k] = max(tags[k], r[k])
        }
        fun bestScore(): Float =
            EvidenceEngine.best(EvidenceEngine.evaluateAll(tags, settings.useTraits), settings)?.score ?: 0f

        var analyzed = previous?.frames ?: 0
        if (previous == null) {
            merge(
                first ?: tagger.scoreAll(listOf(frames.first())) { _, raw ->
                    index?.put(item.image.cacheKey, raw)
                }.first(),
            )
            analyzed = 1
            // Más fotogramas del GIF solo si hay indicios (en modo exhaustivo, siempre).
            for (k in 1 until frames.size) {
                val score = bestScore()
                if (score >= settings.threshold) break
                if (mode != SearchMode.THOROUGH && score < mode.nearMissFloor) break
                merge(tagger.score(frames[k]))
                analyzed++
            }
        }

        var cropsDone = previous?.cropsDone ?: false
        if (!cropsDone && mode.crops > 0) {
            val evidence = EvidenceEngine.evaluateAll(tags, settings.useTraits)
            if (EvidenceEngine.nearMiss(evidence, settings, mode.nearMissFloor)) {
                cropsDone = true
                val crops = ImageTools.crops(frames.first(), mode.crops)
                try {
                    tagger.scoreAll(crops).forEach(::merge) // Todos los recortes juntos.
                } finally {
                    crops.forEach { it.recycle() }
                }
            }
        }

        val interesting = bestScore() >= SHA_FLOOR
        val resolver = context.contentResolver
        return ScanCache.Entry(
            tags = tags,
            frames = analyzed,
            cropsDone = cropsDone,
            dHash = previous?.dHash?.takeIf { it != 0L } ?: ImageTools.dHash(frames.first()),
            sha = previous?.sha
                ?: if (interesting) runCatching { ImageTools.sha256(resolver, item.image.uri) }.getOrNull() else null,
        )
    }

    // Miniaturas apenas más grandes que lo que analiza la IA: decodificar menos es más rápido.
    private fun previewSide(mode: SearchMode) = when (mode) {
        SearchMode.FAST -> 448
        SearchMode.BALANCED -> 512
        SearchMode.THOROUGH -> 768
    }

    private companion object {
        /** Hilos que preparan imágenes mientras la IA trabaja. */
        const val PREP_WORKERS = 2
        const val QUEUE_SIZE = 6
        /** El umbral de color más permisivo entre los modos con filtro. */
        val COLOR_MIN_ANY_MODE = SearchMode.entries.filter { it.colorFilter }.minOf { it.colorMin }
        /** Solo se calcula el SHA-256 (lento) de imágenes que podrían interesar. */
        const val SHA_FLOOR = 0.2f
        const val CHECKPOINT_EVERY = 100
        const val CHECKPOINT_MS = 30_000L
        const val PROGRESS_MS = 500L
    }
}
