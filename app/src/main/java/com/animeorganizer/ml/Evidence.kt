package com.animeorganizer.ml

import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.AppSettings
import com.animeorganizer.data.Confidence
import com.animeorganizer.data.Evidence
import kotlin.math.max
import kotlin.math.sqrt

/** Etiquetas del modelo que la app sigue: personajes y sus rasgos. */
object TrackedTags {
    val all: List<String> = buildList {
        AnimeCharacter.entries.forEach { c ->
            add(c.tag)
            c.variants.forEach { add(it.tag) }
            addAll(c.traits.colors)
            addAll(c.traits.styles)
            addAll(c.traits.extras)
        }
        add(GROUP)
    }.distinct()

    private val index: Map<String, Int> = all.withIndex().associate { it.value to it.index }

    fun indexOf(tag: String): Int = index.getValue(tag)

    /** Hay varias chicas en la imagen: los rasgos pueden ser de personas distintas. */
    const val GROUP = "multiple_girls"

    /** Si cambia la lista, la memoria de escaneo deja de ser válida. */
    val signature: String = all.joinToString(",")

    /**
     * Etiquetas que indican que en la imagen puede haber un personaje: la del personaje, su color
     * de pelo y su peinado. Si una versión nueva agrega etiquetas, solo se vuelven a analizar las
     * imágenes con alguno de estos indicios; las demás no tienen nada que ganar.
     */
    private val hints: List<String> = AnimeCharacter.entries.flatMap { c ->
        listOf(c.tag) + c.traits.colors + c.traits.styles
    }.distinct()

    /** Desde esta probabilidad un indicio justifica volver a analizar la imagen. */
    const val RECHECK_HINT = 0.2f

    /**
     * [value] devuelve la probabilidad guardada de una etiqueta, o null si no se midió.
     * Sin ningún indicio medido, se vuelve a analizar por las dudas.
     */
    fun worthRecheck(value: (String) -> Float?): Boolean {
        val measured = hints.mapNotNull(value)
        return measured.isEmpty() || measured.any { it >= RECHECK_HINT }
    }
}

/**
 * Decide si una imagen contiene a cada personaje combinando dos fuentes:
 *  1. La etiqueta del personaje (la más confiable).
 *  2. Sus rasgos visuales (color de pelo + peinado + detalles), útil en fan art,
 *     chibi, 3D o estilos poco comunes. Como puede confundirse con personajes
 *     parecidos, su puntuación se limita para que nunca cuente como "segura".
 */
object EvidenceEngine {
    /** Puntuación máxima que puede dar la detección por rasgos. */
    const val TRAIT_CAP = 0.80f
    /** Desde esta puntuación (por etiqueta directa) una coincidencia es "segura". */
    const val SURE_SCORE = 0.85f
    /** Las dudosas son las que llegan a esta fracción del umbral. */
    const val DOUBTFUL_FRACTION = 0.6f
    /** Desde esta probabilidad se muestra qué versión del personaje es (Snow Miku…). */
    const val VARIANT_LABEL = 0.35f

    private fun p(tags: FloatArray, tag: String) = tags[TrackedTags.indexOf(tag)]

    fun evaluate(tags: FloatArray, character: AnimeCharacter, useTraits: Boolean): Evidence {
        // La etiqueta de una versión (Snow Miku, Sakura Miku…) cuenta como la del personaje.
        val strongest = character.variants.maxByOrNull { p(tags, it.tag) }
        val variantScore = strongest?.let { p(tags, it.tag) } ?: 0f
        val variant = strongest?.takeIf { variantScore >= VARIANT_LABEL }
        val direct = max(p(tags, character.tag), variantScore)
        if (!useTraits) return Evidence(direct, viaTraits = false, variant)
        val rule = character.traits
        val color = rule.colors.maxOf { p(tags, it) }
        val style = rule.styles.maxOf { p(tags, it) }
        // Promedio de los 3 detalles más fuertes: no exige que estén todos.
        val extras = rule.extras.map { p(tags, it) }.sortedDescending().take(3).average().toFloat()
        // En una imagen de grupo el color de pelo puede ser de una chica y el peinado de otra
        // (Roselia: pelo turquesa de una y coletas en tirabuzón de otra no es Miku ni Teto).
        val traits = (sqrt(color * style) * (0.7f + 0.3f * extras)).coerceAtMost(TRAIT_CAP) *
            soloFactor(p(tags, TrackedTags.GROUP))
        return if (traits > direct) Evidence(traits, viaTraits = true, variant) else Evidence(direct, viaTraits = false, variant)
    }

    /** 1 si hay una sola persona; baja hasta 0 cuando la IA está segura de que hay varias. */
    fun soloFactor(group: Float): Float =
        (1f - (group - GROUP_FROM) / (GROUP_TO - GROUP_FROM)).coerceIn(0f, 1f)

    /** Desde esta probabilidad de "varias chicas" los rasgos empiezan a contar menos… */
    private const val GROUP_FROM = 0.3f
    /** …y desde esta ya no cuentan. */
    private const val GROUP_TO = 0.7f

    fun evaluateAll(tags: FloatArray, useTraits: Boolean): Array<Evidence> =
        Array(AnimeCharacter.entries.size) { evaluate(tags, AnimeCharacter.entries[it], useTraits) }

    /** Mejor puntuación entre los personajes activados. */
    fun best(evidence: Array<Evidence>, settings: AppSettings): Evidence? =
        settings.enabled.map { evidence[it.ordinal] }.maxByOrNull { it.score }

    fun confidence(evidence: Array<Evidence>, settings: AppSettings): Confidence? {
        val best = best(evidence, settings) ?: return null
        val t = settings.threshold
        return when {
            best.score >= t && !best.viaTraits && best.score >= max(t, SURE_SCORE) -> Confidence.SURE
            best.score >= t -> Confidence.LIKELY
            settings.showDoubtful && best.score >= t * DOUBTFUL_FRACTION -> Confidence.DOUBTFUL
            else -> null
        }
    }

    /**
     * Se revisan recortes o más fotogramas solo si la imagen quedó "cerca":
     * hay algo del personaje (al menos [floor]), pero no alcanza el umbral.
     */
    fun nearMiss(evidence: Array<Evidence>, settings: AppSettings, floor: Float): Boolean {
        val score = best(evidence, settings)?.score ?: return false
        return score >= floor && score < settings.threshold
    }
}
