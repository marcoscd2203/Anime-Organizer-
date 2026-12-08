package com.animeorganizer.scan

import android.graphics.Bitmap
import android.graphics.Color
import com.animeorganizer.data.SearchMode
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Filtro de color para buscar cualquier personaje como se busca a Miku y Teto: antes de usar
 * la IA se miran los colores de la miniatura (unos milisegundos) y solo se analizan las
 * imágenes que tienen el color de pelo del personaje.
 *
 * La huella de color de cada imagen ([signature]) se guarda en [com.animeorganizer.data.ColorIndex]:
 * para buscar otro personaje después no hace falta volver a abrir las imágenes.
 *
 * @param groups un grupo de tonos por cada condición con color: la imagen tiene que tener
 *   todos los grupos (por ejemplo, Miku y Teto juntas: turquesa y rojo).
 */
class ColorFilter(
    private val groups: List<IntArray>,
    /** Colores en palabras, para mostrar ("turquesa", "rojo"). */
    val colors: List<String>,
    private val min: Float,
    private val keepGrayscale: Boolean,
    /** Si no está vacío: pasa la imagen que cumple cualquiera de estos filtros. */
    private val alternatives: List<ColorFilter> = emptyList(),
) {
    fun passes(signature: ByteArray): Boolean {
        if (alternatives.isNotEmpty()) return alternatives.any { it.passes(signature) }
        if (signature.size != SIZE) return true
        if (signature[GRAY].toInt() != 0) return keepGrayscale
        val need = (min * PER).roundToInt()
        return groups.all { bins -> bins.sumOf { signature[it].toInt() and 0xFF } >= need }
    }

    /** Clave para saber si dos búsquedas usan el mismo filtro. */
    val key: String = if (alternatives.isNotEmpty()) {
        alternatives.joinToString(" || ") { it.key }
    } else {
        groups.joinToString("|") { it.joinToString(",") } + "/$min/$keepGrayscale"
    }

    companion object {
        /** 12 tonos de 30° (el 0 es el rojo) + si es en blanco y negro. */
        const val BINS = 12
        const val GRAY = 12
        const val SIZE = 13
        /** Las proporciones se guardan en milésimas (hasta 255 = 25,5 %). */
        private const val PER = 1000f

        /** Tonos de cada color de pelo de Danbooru. Negro, blanco, gris y castaño no se filtran. */
        private val HAIR = linkedMapOf(
            "red_hair" to (intArrayOf(11, 0) to "rojo"),
            "pink_hair" to (intArrayOf(10, 11, 0) to "rosa"),
            "orange_hair" to (intArrayOf(0, 1) to "naranja"),
            "blonde_hair" to (intArrayOf(1, 2) to "rubio"),
            "yellow_hair" to (intArrayOf(1, 2) to "amarillo"),
            "green_hair" to (intArrayOf(3, 4, 5) to "verde"),
            "aqua_hair" to (intArrayOf(5, 6, 7) to "turquesa"),
            "blue_hair" to (intArrayOf(6, 7, 8) to "azul"),
            "light_blue_hair" to (intArrayOf(6, 7) to "celeste"),
            "purple_hair" to (intArrayOf(8, 9, 10) to "violeta"),
        )

        /**
         * Arma el filtro a partir de las etiquetas de cada condición (las del personaje y sus
         * rasgos). Una condición sin color de pelo reconocible no filtra. Devuelve null si
         * ninguna filtra o si el modo de búsqueda analiza todo ("Exhaustivo").
         */
        fun from(termTags: List<List<String>>, mode: SearchMode): ColorFilter? {
            if (!mode.colorFilter) return null
            val groups = ArrayList<IntArray>()
            val colors = ArrayList<String>()
            for (tags in termTags) {
                val hair = tags.mapNotNull { HAIR[it] }
                if (hair.isEmpty()) continue
                groups += hair.flatMap { it.first.toList() }.distinct().sorted().toIntArray()
                colors += hair.joinToString(" o ") { it.second }
            }
            if (groups.isEmpty()) return null
            // Algo más permisivo que con Miku y Teto: cada personaje tiene más o menos pelo a la vista.
            return ColorFilter(groups, colors, minOf(mode.colorMin, 0.006f), keepGrayscale = !mode.skipGrayscale)
        }

        /** Imágenes que sirven para alguno de los filtros (los personajes guardados). */
        fun anyOf(filters: List<ColorFilter>): ColorFilter? = when (filters.size) {
            0 -> null
            1 -> filters[0]
            else -> ColorFilter(emptyList(), filters.flatMap { it.colors }.distinct(), 0f, false, filters)
        }

        /** Huella de color de una miniatura. */
        fun signature(source: Bitmap): ByteArray {
            val w = 96
            val h = max(1, source.height * w / max(1, source.width))
            val small = Bitmap.createScaledBitmap(source, w, h, false)
            val px = IntArray(w * h)
            small.getPixels(px, 0, w, 0, 0, w, h)
            if (small !== source) small.recycle()
            val hsv = FloatArray(3)
            val counts = IntArray(BINS)
            var satSum = 0f
            for (p in px) {
                Color.colorToHSV(p, hsv)
                satSum += hsv[1]
                if (hsv[1] < 0.22f || hsv[2] < 0.2f) continue
                counts[(((hsv[0] + 15f) / 30f).toInt()) % BINS]++
            }
            val n = px.size.toFloat()
            val out = ByteArray(SIZE)
            for (i in 0 until BINS) out[i] = (counts[i] / n * PER).roundToInt().coerceAtMost(255).toByte()
            out[GRAY] = if (satSum / n < 0.07f) 1 else 0
            return out
        }
    }
}
