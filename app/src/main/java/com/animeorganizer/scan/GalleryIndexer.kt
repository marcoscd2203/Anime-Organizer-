package com.animeorganizer.scan

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.animeorganizer.data.ColorIndex
import com.animeorganizer.data.MediaImage
import com.animeorganizer.data.ScanProgress
import com.animeorganizer.data.TagIndex
import com.animeorganizer.ml.Tagger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Analiza con la IA las imágenes de la galería que todavía no están en el índice del buscador.
 *
 * Como la búsqueda de Miku y Teto, puede usar un filtro de color ([ColorFilter]): si se busca
 * un personaje de pelo turquesa, solo se analizan las imágenes con turquesa. La huella de color
 * de cada imagen queda guardada en [ColorIndex], así otro personaje se descarta sin abrirla.
 *
 * Igual que la búsqueda: mientras la IA analiza un lote, otros hilos preparan las siguientes
 * miniaturas; se guarda cada pocos segundos; y si una imagen cierra la app, al volver se
 * analiza sola al final y, si vuelve a fallar, se saltea.
 */
class GalleryIndexer(
    context: Context,
    private val tagger: Tagger,
    private val index: TagIndex,
    private val colors: ColorIndex,
    private val filter: ColorFilter? = null,
) {
    private val resolver = context.contentResolver
    private val inflightFile = File(context.filesDir, "index_inflight.txt")
    private val inflight = LinkedHashSet<String>()

    private class Item(val image: MediaImage, val bitmap: Bitmap?, val filtered: Boolean = false)

    /** Devuelve cuántas imágenes se agregaron al índice. */
    suspend fun run(
        images: List<MediaImage>,
        onProgress: (ScanProgress) -> Unit,
        onCheckpoint: () -> Unit,
    ): Int = withContext(Dispatchers.Default) {
        // Lo que quedó a medias si la app se cerró analizando.
        val previous = runCatching { inflightFile.readLines() }.getOrDefault(emptyList())
        val keys = previous.drop(1).filter { it.isNotBlank() }
        val suspects = if (previous.firstOrNull() == "solo" && keys.size == 1) {
            index.putEmpty(keys.first()) // Cerró la app estando sola: se saltea.
            emptySet()
        } else {
            keys.toSet()
        }

        // Las que ya se sabe que no tienen el color buscado ni se abren.
        val todo = images.filter { img ->
            img.cacheKey !in index && (filter == null || colors[img.cacheKey]?.let(filter::passes) != false)
        }
        val (later, main) = todo.partition { it.cacheKey in suspects }
        val total = todo.size
        val batch = tagger.batch
        val queue = Channel<Item>(capacity = QUEUE_SIZE + batch * 2)
        val next = AtomicInteger(0)
        var done = 0
        var added = 0
        var skipped = 0
        var sinceCheckpoint = 0
        val start = SystemClock.elapsedRealtime()
        var lastCheckpoint = start
        var lastProgress = 0L

        fun report(force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (sinceCheckpoint > 0 && (sinceCheckpoint >= CHECKPOINT_EVERY || now - lastCheckpoint >= CHECKPOINT_MS)) {
                sinceCheckpoint = 0
                lastCheckpoint = now
                onCheckpoint()
            }
            if (force || now - lastProgress >= PROGRESS_MS) {
                lastProgress = now
                val seconds = (now - start) / 1000f
                val rate = if (seconds > 2f && done > 0) done / seconds else null
                onProgress(
                    ScanProgress(
                        phase = "Analizando imágenes para el buscador",
                        done = done,
                        total = total,
                        etaSeconds = rate?.let { ((total - done) / it).toLong() },
                        perSecond = rate,
                        analyzedByAi = added,
                        skippedByFilter = skipped,
                    ),
                )
            }
        }

        fun analyze(items: List<Item>, alone: Boolean) {
            val ok = items.filter { it.bitmap != null }
            skipped += items.count { it.filtered }
            items.filter { it.bitmap == null && !it.filtered }.forEach { index.putEmpty(it.image.cacheKey) }
            if (ok.isNotEmpty()) {
                val keys = ok.map { it.image.cacheKey }
                begin(keys, alone)
                try {
                    tagger.scoreAll(ok.map { it.bitmap!! }) { i, raw -> index.put(keys[i], raw) }
                    added += ok.size
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    // Si falla el lote, se prueba de a una; la que falle sola se saltea.
                    for (item in ok) {
                        try {
                            tagger.scoreAll(listOf(item.bitmap!!)) { _, raw -> index.put(item.image.cacheKey, raw) }
                            added++
                        } catch (e2: Throwable) {
                            index.putEmpty(item.image.cacheKey)
                        }
                    }
                } finally {
                    end(keys)
                }
            }
            items.forEach { it.bitmap?.recycle() }
            done += items.size
            sinceCheckpoint += items.size
        }

        try {
            coroutineScope {
                val workers = List(PREP_WORKERS) {
                    launch(Dispatchers.IO) {
                        while (true) {
                            val i = next.getAndIncrement()
                            if (i >= main.size) break
                            queue.send(load(main[i]))
                        }
                    }
                }
                launch {
                    workers.joinAll()
                    queue.close()
                }
                val pending = ArrayList<Item>(batch)
                try {
                    for (item in queue) {
                        ensureActive()
                        pending += item
                        if (pending.size >= batch) {
                            analyze(pending.toList(), alone = false)
                            pending.clear()
                            report()
                        }
                    }
                    analyze(pending.toList(), alone = false)
                    pending.clear()
                } finally {
                    pending.forEach { it.bitmap?.recycle() }
                    while (true) {
                        val left = queue.tryReceive().getOrNull() ?: break
                        left.bitmap?.recycle()
                    }
                }
            }
            // Las que estaban en proceso cuando se cerró la app, de a una.
            for (image in later) {
                ensureActive()
                analyze(listOf(load(image, alone = true)), alone = true)
                report()
            }
            report(force = true)
        } finally {
            synchronized(inflight) { inflight.clear() }
            inflightFile.delete()
        }
        added
    }

    private fun load(image: MediaImage, alone: Boolean = false): Item {
        val key = listOf(image.cacheKey)
        begin(key, alone)
        return try {
            val bitmap = ImageTools.loadPreview(resolver, image.uri, PREVIEW_SIDE)
            val signature = runCatching { ColorFilter.signature(bitmap) }.getOrNull()
            if (signature != null) colors.put(image.cacheKey, signature)
            if (signature != null && filter != null && !filter.passes(signature)) {
                bitmap.recycle()
                Item(image, null, filtered = true) // No tiene el color buscado: la IA no la mira.
            } else {
                Item(image, bitmap)
            }
        } catch (e: Throwable) {
            Item(image, null) // Dañada, sin permiso o formato raro.
        } finally {
            end(key)
        }
    }

    private fun begin(keys: List<String>, alone: Boolean) = synchronized(inflight) {
        inflight.addAll(keys)
        write(alone)
    }

    private fun end(keys: List<String>) = synchronized(inflight) {
        inflight.removeAll(keys.toSet())
        write(false)
    }

    private fun write(alone: Boolean) {
        runCatching {
            inflightFile.writeText((if (alone) "solo" else "multi") + "\n" + inflight.joinToString("\n"))
        }
    }

    private companion object {
        const val PREVIEW_SIDE = 448
        const val PREP_WORKERS = 2
        const val QUEUE_SIZE = 6
        const val CHECKPOINT_EVERY = 200
        const val CHECKPOINT_MS = 20_000L
        const val PROGRESS_MS = 500L
    }
}
