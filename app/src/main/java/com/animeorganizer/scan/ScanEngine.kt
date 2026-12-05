package com.animeorganizer.scan

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.Candidate
import com.animeorganizer.data.DuplicateKind
import com.animeorganizer.data.MediaImage
import com.animeorganizer.data.MediaRepository
import com.animeorganizer.data.ScanProgress
import com.animeorganizer.data.ScanSummary
import com.animeorganizer.ml.Tagger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max

/** Recorre las imágenes del teléfono y reporta las que contienen a los personajes elegidos. */
class ScanEngine(private val context: Context, private val tagger: Tagger) {

    private class Analysis(val scores: FloatArray, val thumbnail: Bitmap, val dHash: Long, val frames: Int)

    suspend fun run(
        settings: AppSettings,
        onProgress: (ScanProgress) -> Unit,
        onFound: (Candidate) -> Unit,
    ): ScanSummary = withContext(Dispatchers.Default) {
        val resolver = context.contentResolver
        onProgress(ScanProgress("Buscando imágenes…", 0, 0, 0))
        val all = MediaRepository.queryImages(context)
        val inTarget = all.filter(MediaRepository::isInTarget)
        val toScan = all.filterNot(MediaRepository::isInTarget)

        // Huellas de lo que ya está organizado, para no duplicarlo.
        val knownSha = HashMap<String, String>()
        val knownDHash = ArrayList<Pair<Long, String>>()
        inTarget.forEachIndexed { i, image ->
            ensureActive()
            onProgress(ScanProgress("Revisando la carpeta ${MediaRepository.TARGET_DISPLAY}", i, inTarget.size, 0))
            try {
                knownSha[ImageTools.sha256(resolver, image.uri)] = "${image.name} (ya organizada)"
                val bmp = ImageTools.decodeStill(resolver, image.uri, 256)
                knownDHash += ImageTools.dHash(bmp) to "${image.name} (ya organizada)"
                bmp.recycle()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Si una imagen del destino no se puede leer, simplemente no se compara.
            }
        }

        var found = 0
        var errors = 0
        toScan.forEachIndexed { i, image ->
            ensureActive()
            onProgress(ScanProgress("Analizando imágenes", i, toScan.size, found))
            try {
                val analysis = analyze(image, settings) ?: return@forEachIndexed

                val sha = runCatching { ImageTools.sha256(resolver, image.uri) }.getOrNull()
                var kind = DuplicateKind.NONE
                var duplicateOf: String? = null
                if (sha != null) {
                    knownSha[sha]?.let { kind = DuplicateKind.EXACT; duplicateOf = it }
                }
                if (kind == DuplicateKind.NONE) {
                    knownDHash.firstOrNull { ImageTools.hammingDistance(it.first, analysis.dHash) <= SIMILAR_BITS }
                        ?.let { kind = DuplicateKind.SIMILAR; duplicateOf = it.second }
                }
                if (sha != null) knownSha.putIfAbsent(sha, image.name)
                knownDHash += analysis.dHash to image.name

                found++
                onFound(
                    Candidate(
                        image = image,
                        scores = analysis.scores,
                        thumbnail = analysis.thumbnail.asImageBitmap(),
                        duplicate = kind,
                        duplicateOf = duplicateOf,
                        framesAnalyzed = analysis.frames,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errors++ // Archivo dañado, sin permiso o demasiado grande.
            }
        }
        onProgress(ScanProgress("Listo", toScan.size, toScan.size, found))
        ScanSummary(scanned = toScan.size, found = found, errors = errors, alreadyOrganized = inTarget.size)
    }

    /** Devuelve null si ningún personaje elegido supera el umbral. */
    private fun analyze(image: MediaImage, settings: AppSettings): Analysis? {
        val resolver = context.contentResolver
        val frames: List<Bitmap> = buildList {
            if (image.isGif && settings.gifFrames > 1) {
                addAll(
                    runCatching {
                        ImageTools.decodeGifFrames(resolver, image.uri, image.sizeBytes, settings.gifFrames, DECODE_SIDE)
                    }.getOrDefault(emptyList()),
                )
            }
            if (isEmpty()) add(ImageTools.decodeStill(resolver, image.uri, DECODE_SIDE))
        }
        try {
            val scores = FloatArray(AnimeCharacter.entries.size)
            fun absorb(bitmap: Bitmap) {
                val r = tagger.score(bitmap)
                for (k in scores.indices) scores[k] = max(scores[k], r[k])
            }
            fun best(): Float = settings.enabled.maxOfOrNull { scores[it.ordinal] } ?: 0f

            var analyzed = 0
            for (frame in frames) {
                absorb(frame)
                analyzed++
                if (best() >= CONFIDENT) break
            }
            if (settings.deepScan && best() < settings.threshold) {
                for (crop in ImageTools.crops(frames.first())) {
                    try {
                        absorb(crop)
                    } finally {
                        crop.recycle()
                    }
                    if (best() >= settings.threshold) break
                }
            }
            if (best() < settings.threshold) return null

            return Analysis(
                scores = scores,
                thumbnail = ImageTools.thumbnail(frames.first(), THUMB_SIDE),
                dHash = ImageTools.dHash(frames.first()),
                frames = analyzed,
            )
        } finally {
            frames.forEach { it.recycle() }
        }
    }

    private companion object {
        /** Tamaño de decodificación: suficiente para el modelo (448) y los recortes. */
        const val DECODE_SIDE = 672
        const val THUMB_SIDE = 200
        /** Con esta confianza no hace falta mirar más fotogramas. */
        const val CONFIDENT = 0.95f
        /** Diferencia máxima de bits del dHash para considerar dos imágenes "parecidas". */
        const val SIMILAR_BITS = 4
    }
}
