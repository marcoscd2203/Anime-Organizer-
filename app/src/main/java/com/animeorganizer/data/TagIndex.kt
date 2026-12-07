package com.animeorganizer.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Índice del buscador: qué etiquetas del modelo (de las ~9000 que conoce) aparecen en cada
 * imagen de la galería. Con esto, buscar es instantáneo: no hace falta volver a usar la IA.
 *
 * Cada imagen ocupa unos pocos bytes: solo se guardan las etiquetas con probabilidad
 * mínima [MIN_PROB], como (índice de etiqueta: 2 bytes, probabilidad: 1 byte).
 * Las claves son [MediaImage.cacheKey], igual que la memoria de escaneo.
 */
class TagIndex(dir: File) {
    private val file = File(dir, "tag_index.bin")
    private val entries = ConcurrentHashMap<String, ByteArray>()
    private val saveLock = Any()

    /** Firma de la lista de etiquetas con la que se armó el índice. */
    private var signature = 0

    /** Cambia cada vez que se agregan imágenes: la búsqueda se recalcula. */
    @Volatile
    var version = 0
        private set

    @Volatile
    private var dirty = false

    val size: Int get() = entries.size

    operator fun contains(key: String) = entries.containsKey(key)
    operator fun get(key: String): ByteArray? = entries[key]

    /** Guarda las etiquetas de una imagen a partir de la salida completa del modelo. */
    fun put(key: String, raw: FloatArray) {
        entries[key] = encode(raw)
        touch()
    }

    /** Imagen que no se pudo analizar: se recuerda para no reintentarla siempre. */
    fun putEmpty(key: String) {
        entries[key] = EMPTY
        touch()
    }

    /** Quita las imágenes que ya no están en la galería. */
    fun retain(keys: Set<String>) {
        if (entries.keys.retainAll(keys)) touch()
    }

    private fun touch() {
        dirty = true
        version++
    }

    fun clear() {
        entries.clear()
        touch()
        file.delete()
    }

    /** Lee el índice guardado. Si se armó con otra lista de etiquetas, se descarta. */
    fun load(vocabSignature: Int) {
        signature = vocabSignature
        entries.clear()
        if (!file.exists()) return
        runCatching {
            DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16)).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != VERSION) return
                if (input.readInt() != vocabSignature) return
                val count = input.readInt()
                repeat(count) {
                    val key = input.readUTF()
                    val bytes = ByteArray(input.readUnsignedShort())
                    input.readFully(bytes)
                    entries[key] = if (bytes.isEmpty()) EMPTY else bytes
                }
            }
        }.onFailure { entries.clear() }
        version++
    }

    /** Guarda en disco (solo si cambió). Escribe a un temporal y lo renombra: nunca queda a medias. */
    fun save() {
        synchronized(saveLock) { saveLocked() }
    }

    private fun saveLocked() {
        if (!dirty) return
        dirty = false
        val tmp = File(file.parentFile, file.name + ".tmp")
        runCatching {
            DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { out ->
                val snapshot = entries.entries.toList()
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeInt(signature)
                out.writeInt(snapshot.size)
                for ((key, bytes) in snapshot) {
                    out.writeUTF(key)
                    out.writeShort(bytes.size)
                    out.write(bytes)
                }
            }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }.onFailure {
            tmp.delete()
            dirty = true
        }
    }

    /** Recorre las imágenes del índice. */
    fun forEach(action: (String, ByteArray) -> Unit) {
        for ((k, v) in entries) action(k, v)
    }

    companion object {
        private const val MAGIC = 0x41_4F_54_49 // "AOTI"
        private const val VERSION = 1
        /** Por debajo de esto la etiqueta no se guarda (la búsqueda pide bastante más). */
        const val MIN_PROB = 0.08f
        /** Máximo de etiquetas por imagen (las más probables). */
        private const val MAX_TAGS = 96
        private val EMPTY = ByteArray(0)

        fun encode(raw: FloatArray): ByteArray {
            var n = 0
            for (p in raw) if (p >= MIN_PROB) n++
            if (n == 0) return EMPTY
            var idx = IntArray(n)
            var k = 0
            for (i in raw.indices) if (raw[i] >= MIN_PROB) idx[k++] = i
            if (n > MAX_TAGS) {
                idx = idx.sortedByDescending { raw[it] }.take(MAX_TAGS).sorted().toIntArray()
                n = MAX_TAGS
            }
            val out = ByteArray(n * 3)
            for (j in 0 until n) {
                val i = idx[j]
                out[j * 3] = (i shr 8).toByte()
                out[j * 3 + 1] = i.toByte()
                out[j * 3 + 2] = (raw[i].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
            }
            return out
        }

        /** Probabilidad de la etiqueta [tag] en una imagen del índice (0 si no se guardó). */
        fun prob(entry: ByteArray, tag: Int): Float {
            var j = 0
            while (j < entry.size) {
                val i = ((entry[j].toInt() and 0xFF) shl 8) or (entry[j + 1].toInt() and 0xFF)
                if (i == tag) return (entry[j + 2].toInt() and 0xFF) / 255f
                if (i > tag) return 0f // Ordenadas por índice.
                j += 3
            }
            return 0f
        }

        /** Etiquetas de una imagen, de la más probable a la menos. */
        fun decode(entry: ByteArray): List<Pair<Int, Float>> =
            (0 until entry.size / 3).map { j ->
                val i = ((entry[j * 3].toInt() and 0xFF) shl 8) or (entry[j * 3 + 1].toInt() and 0xFF)
                i to (entry[j * 3 + 2].toInt() and 0xFF) / 255f
            }.sortedByDescending { it.second }
    }
}
