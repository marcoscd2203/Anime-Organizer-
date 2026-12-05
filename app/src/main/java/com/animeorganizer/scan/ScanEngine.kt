package com.animeorganizer.scan

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.DeepMode
import com.animeorganizer.data.Fingerprint
import com.animeorganizer.data.ImageResult
import com.animeorganizer.data.MediaImage
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.ScanCache
import com.animeorganizer.data.ScanProgress
import com.animeorganizer.data.ScanSummary
import com.animeorganizer.ml.EvidenceEngine
import com.animeorganizer.ml.Tagger
import com.animeorganizer.ml.TrackedTags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Recorre las imágenes del teléfono. Lo que ya se analizó antes se toma de la
 * memoria de escaneo; solo las imágenes nuevas o modificadas pasan por el modelo.
 */
class ScanEngine(
    private val context: Context,
    private val tagger: Tagger,
    private val memory: MutableMap<String, ScanCache.Entry>,
) {
    class Output(val summary: ScanSummary, val fingerprints: List<Fingerprint>)

    suspend fun run(
        settings: AppSettings,
        onProgress: (ScanProgress) -> Unit,
        onResult: (ImageResult) -> Unit,
    ): Output = withContext(Dispatchers.Default) {
        val started = SystemClock.elapsedRealtime()
        val resolver = context.contentResolver
        onProgress(ScanProgress("Buscando imágenes…", 0, 0))
        val all = MediaRepository.queryImages(context)
        val inTarget = all.filter(MediaRepository::isInTarget)
        val toScan = all.filterNot(MediaRepository::isInTarget)

        // 1. Huellas de lo que ya está organizado, para detectar duplicados.
        val fingerprints = ArrayList<Fingerprint>()
        inTarget.forEachIndexed { i, image ->
            ensureActive()
            onProgress(ScanProgress("Revisando ${MediaRepository.TARGET_DISPLAY}", i, inTarget.size))
            try {
                val known = memory[image.cacheKey]
                val entry = if (known?.sha != null) known else {
                    val bmp = ImageTools.decodeStill(resolver, image.uri, 256)
                    val dHash = ImageTools.dHash(bmp)
                    bmp.recycle()
                    ScanCache.Entry(
                        tags = known?.tags ?: FloatArray(TrackedTags.all.size),
                        frames = known?.frames ?: 0,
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

        // 2. Análisis (o lectura de memoria) del resto.
        var fromMemory = 0
        var errors = 0
        var analyzedNow = 0
        var analysisMillis = 0L
        toScan.forEachIndexed { i, image ->
            ensureActive()
            // Tiempo restante: velocidad del modelo × proporción de imágenes nuevas.
            val eta = if (analyzedNow >= 3) {
                val perImage = analysisMillis / analyzedNow
                val newShare = analyzedNow.toFloat() / i
                ((toScan.size - i) * newShare * perImage / 1000).toLong()
            } else {
                null
            }
            onProgress(ScanProgress("Analizando imágenes", i, toScan.size, eta))
            try {
                val cached = memory[image.cacheKey]?.takeIf { it.frames > 0 }
                val entry = if (cached != null && !needsCrops(cached, settings)) {
                    fromMemory++
                    cached
                } else {
                    val t0 = SystemClock.elapsedRealtime()
                    val fresh = analyze(image, settings, cached)
                    analysisMillis += SystemClock.elapsedRealtime() - t0
                    analyzedNow++
                    memory[image.cacheKey] = fresh
                    fresh
                }
                onResult(ImageResult(image, entry.tags, entry.frames, entry.dHash, entry.sha))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errors++ // Archivo dañado, sin permiso o demasiado grande.
            }
        }
        onProgress(ScanProgress("Listo", toScan.size, toScan.size))
        Output(
            summary = ScanSummary(
                scanned = toScan.size,
                fromMemory = fromMemory,
                errors = errors,
                alreadyOrganized = inTarget.size,
                seconds = (SystemClock.elapsedRealtime() - started) / 1000,
            ),
            fingerprints = fingerprints,
        )
    }

    private fun needsCrops(entry: ScanCache.Entry, settings: AppSettings): Boolean {
        if (entry.cropsDone) return false
        val evidence = EvidenceEngine.evaluateAll(entry.tags, settings.useTraits)
        return when (settings.deepMode) {
            DeepMode.NEVER -> false
            DeepMode.AUTO -> EvidenceEngine.nearMiss(evidence, settings)
            DeepMode.ALWAYS -> EvidenceEngine.confidence(evidence, settings.copy(showDoubtful = false)) == null
        }
    }

    /** Analiza la imagen. Si ya había un análisis sin recortes, solo agrega los recortes. */
    private fun analyze(image: MediaImage, settings: AppSettings, previous: ScanCache.Entry?): ScanCache.Entry {
        val resolver = context.contentResolver
        val frames: List<Bitmap> = buildList {
            if (previous == null && image.isGif && settings.gifFrames > 1) {
                addAll(
                    runCatching {
                        ImageTools.decodeGifFrames(resolver, image.uri, image.sizeBytes, settings.gifFrames, DECODE_SIDE)
                    }.getOrDefault(emptyList()),
                )
            }
            if (isEmpty()) add(ImageTools.decodeStill(resolver, image.uri, DECODE_SIDE))
        }
        try {
            val tags = previous?.tags?.copyOf() ?: FloatArray(TrackedTags.all.size)
            fun absorb(bitmap: Bitmap) {
                val r = tagger.score(bitmap)
                for (k in tags.indices) tags[k] = max(tags[k], r[k])
            }

            var analyzed = previous?.frames ?: 0
            if (previous == null) {
                for (frame in frames) {
                    absorb(frame)
                    analyzed++
                    val best = EvidenceEngine.best(EvidenceEngine.evaluateAll(tags, settings.useTraits), settings)
                    if ((best?.score ?: 0f) >= CONFIDENT) break
                }
            }

            val partial = ScanCache.Entry(tags, analyzed, false, 0L, null)
            var cropsDone = false
            if (needsCrops(partial, settings)) {
                cropsDone = true
                for (crop in ImageTools.crops(frames.first())) {
                    try {
                        absorb(crop)
                    } finally {
                        crop.recycle()
                    }
                    val evidence = EvidenceEngine.evaluateAll(tags, settings.useTraits)
                    if (EvidenceEngine.confidence(evidence, settings.copy(showDoubtful = false)) != null) break
                }
            }

            val evidence = EvidenceEngine.evaluateAll(tags, settings.useTraits)
            val interesting = (EvidenceEngine.best(evidence, settings)?.score ?: 0f) >= SHA_FLOOR
            return ScanCache.Entry(
                tags = tags,
                frames = analyzed,
                cropsDone = cropsDone || (previous?.cropsDone ?: false),
                dHash = previous?.dHash?.takeIf { it != 0L } ?: ImageTools.dHash(frames.first()),
                sha = previous?.sha ?: if (interesting) runCatching { ImageTools.sha256(resolver, image.uri) }.getOrNull() else null,
            )
        } finally {
            frames.forEach { it.recycle() }
        }
    }

    private companion object {
        /** Tamaño de decodificación: suficiente para el modelo (448) y los recortes. */
        const val DECODE_SIDE = 672
        /** Con esta confianza no hace falta mirar más fotogramas. */
        const val CONFIDENT = 0.95f
        /** Solo se calcula el SHA-256 (lento) de imágenes que podrían interesar. */
        const val SHA_FLOOR = 0.2f
    }
}
