package com.animeorganizer.ml

import android.content.Context

/**
 * Todas las etiquetas que conoce el modelo (archivo `selected_tags.csv`), en el mismo orden
 * que su salida: rasgos generales (pelo, ropa, objetos, lugares…), personajes y clasificación.
 */
class TagVocab private constructor(
    val names: List<String>,
    private val categories: ByteArray,
    /** Cuántas imágenes de Danbooru tienen la etiqueta: sirve para ordenar sugerencias. */
    val counts: IntArray,
) {
    val size: Int get() = names.size

    /** Cambia si cambia la lista de etiquetas (otro modelo): el índice guardado deja de valer. */
    val signature: Int = names.hashCode()

    private val position: Map<String, Int> = HashMap<String, Int>(names.size * 2).also { map ->
        names.forEachIndexed { i, n -> map[n] = i }
    }

    fun indexOf(name: String): Int = position[name] ?: -1

    fun category(i: Int): Int = categories[i].toInt()
    fun isCharacter(i: Int) = categories[i].toInt() == CHARACTER
    fun isRating(i: Int) = categories[i].toInt() == RATING

    companion object {
        const val GENERAL = 0
        const val CHARACTER = 4
        const val RATING = 9
        private const val ASSET = "selected_tags.csv"

        @Volatile
        private var cached: TagVocab? = null

        fun get(context: Context): TagVocab =
            cached ?: synchronized(this) { cached ?: read(context).also { cached = it } }

        private fun read(context: Context): TagVocab {
            val names = ArrayList<String>(9100)
            val cats = ArrayList<Byte>(9100)
            val counts = ArrayList<Int>(9100)
            context.assets.open(ASSET).bufferedReader().useLines { lines ->
                // Formato: tag_id,name,category,count
                lines.drop(1).forEach { line ->
                    val parts = line.split(',')
                    // El nombre puede (raramente) tener comas: categoría y cantidad son las últimas.
                    val name = if (parts.size > 4) parts.subList(1, parts.size - 2).joinToString(",") else parts.getOrElse(1) { "" }
                    names += name.trim('"')
                    cats += (parts.getOrNull(parts.size - 2)?.toIntOrNull() ?: GENERAL).toByte()
                    counts += parts.lastOrNull()?.toIntOrNull() ?: 0
                }
            }
            return TagVocab(names, cats.toByteArray(), counts.toIntArray())
        }
    }
}
