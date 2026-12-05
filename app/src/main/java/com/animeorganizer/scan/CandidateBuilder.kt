package com.animeorganizer.scan

import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.Candidate
import com.animeorganizer.data.DuplicateKind
import com.animeorganizer.data.Fingerprint
import com.animeorganizer.data.ImageResult
import com.animeorganizer.ml.EvidenceEngine

/**
 * Aplica los ajustes a los resultados del modelo: decide qué imágenes son
 * candidatas, con qué confianza, y cuáles son duplicadas. Es rápido (no usa el
 * modelo), así que se vuelve a ejecutar cada vez que cambian los ajustes.
 */
class CandidateBuilder(private val settings: AppSettings, fingerprints: List<Fingerprint>) {
    private val knownSha = HashMap<String, String>()
    private val knownDHash = ArrayList<Pair<Long, String>>()

    init {
        fingerprints.forEach { f ->
            val label = "${f.name} (ya organizada)"
            f.sha?.let { knownSha.putIfAbsent(it, label) }
            if (f.dHash != 0L) knownDHash += f.dHash to label
        }
    }

    fun add(result: ImageResult): Candidate? {
        val evidence = EvidenceEngine.evaluateAll(result.tags, settings.useTraits)
        val confidence = EvidenceEngine.confidence(evidence, settings) ?: return null

        var kind = DuplicateKind.NONE
        var duplicateOf: String? = null
        result.sha?.let { sha -> knownSha[sha]?.let { kind = DuplicateKind.EXACT; duplicateOf = it } }
        if (kind == DuplicateKind.NONE && result.dHash != 0L) {
            knownDHash.firstOrNull { ImageTools.hammingDistance(it.first, result.dHash) <= SIMILAR_BITS }
                ?.let { kind = DuplicateKind.SIMILAR; duplicateOf = it.second }
        }
        result.sha?.let { knownSha.putIfAbsent(it, result.image.name) }
        if (result.dHash != 0L) knownDHash += result.dHash to result.image.name

        return Candidate(result, evidence, confidence, kind, duplicateOf)
    }

    private companion object {
        /** Diferencia máxima de bits del dHash para considerar dos imágenes "casi iguales". */
        const val SIMILAR_BITS = 4
    }
}
