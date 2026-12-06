package com.animeorganizer.data

import android.content.Context
import com.animeorganizer.ml.TrackedTags
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Memoria de escaneo: guarda lo que el modelo vio en cada imagen. Así, al volver
 * a escanear solo se analizan las imágenes nuevas o modificadas, y cambiar la
 * sensibilidad no obliga a repetir el análisis.
 */
class ScanCache(context: Context) {

    class Entry(
        val tags: FloatArray,
        /**
         * Fotogramas analizados por la IA. 0 = no se analizó (solo huellas de duplicados);
         * [FILTERED] = descartada por el filtro de color, sin usar la IA;
         * [BROKEN] = dañada (cerró la app al procesarla).
         */
        val frames: Int,
        val cropsDone: Boolean,
        val dHash: Long,
        val sha: String?,
    ) {
        val analyzed: Boolean get() = frames > 0
        val filtered: Boolean get() = frames == FILTERED
        /** La imagen cerró la app al procesarla: no se vuelve a intentar. */
        val broken: Boolean get() = frames == BROKEN

        companion object {
            const val FILTERED = -1
            const val BROKEN = -2
        }
    }

    private val file = File(context.filesDir, "scan_cache.bin")
    private val tmp = File(context.filesDir, "scan_cache.tmp")

    /** Mapa seguro para usar desde varios hilos a la vez (preparación y análisis en paralelo). */
    fun load(): MutableMap<String, Entry> {
        val map = ConcurrentHashMap<String, Entry>()
        // Si la app se cerró justo al guardar, queda la copia nueva en el temporal.
        val source = if (file.exists()) file else tmp
        if (!source.exists()) return map
        try {
            DataInputStream(source.inputStream().buffered()).use { read(it, map) }
        } catch (e: Exception) {
            map.clear() // Archivo dañado: se empieza de cero.
        }
        return map
    }

    fun save(map: Map<String, Entry>) {
        try {
            tmp.outputStream().buffered().use { out -> write(DataOutputStream(out), map) }
            // renameTo reemplaza el archivo en un solo paso: nunca queda la memoria sin guardar.
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            tmp.delete()
        }
    }

    fun clear() {
        file.delete()
        tmp.delete()
    }

    /** Copia de la memoria comprimida (para guardarla fuera de la app). */
    fun export(map: Map<String, Entry>, out: OutputStream) {
        java.util.zip.GZIPOutputStream(out.buffered()).use { z ->
            DataOutputStream(z).let { write(it, map); it.flush() }
        }
    }

    /** Lee una copia y agrega a [map] las imágenes que no tenga. Devuelve cuántas agregó. */
    fun import(input: InputStream, map: MutableMap<String, Entry>): Int {
        val read = HashMap<String, Entry>()
        DataInputStream(java.util.zip.GZIPInputStream(input.buffered())).use { read(it, read) }
        if (read.isEmpty()) throw IOException("la copia está vacía o no es de Anime Organizer")
        var added = 0
        for ((key, e) in read) {
            if (map.putIfAbsent(key, e) == null) added++
        }
        return added
    }

    private fun write(out: DataOutputStream, map: Map<String, Entry>) {
        out.writeInt(VERSION)
        // Se guardan los nombres de las etiquetas: si una versión futura agrega o quita
        // rasgos, la memoria se adapta en vez de perderse.
        out.writeInt(TrackedTags.all.size)
        TrackedTags.all.forEach(out::writeUTF)
        out.writeInt(map.size)
        for ((key, e) in map) {
            out.writeUTF(key)
            e.tags.forEach(out::writeFloat)
            out.writeInt(e.frames)
            out.writeBoolean(e.cropsDone)
            out.writeLong(e.dHash)
            out.writeUTF(e.sha ?: "")
        }
    }

    private fun read(input: DataInputStream, map: MutableMap<String, Entry>) {
        val names: List<String> = when (input.readInt()) {
            VERSION -> List(input.readInt()) { input.readUTF() }
            4 -> input.readUTF().split(",") // Formato anterior: etiquetas en un solo texto.
            else -> return
        }
        // Posición de cada etiqueta guardada en la lista actual (-1 si ya no se usa).
        val position = TrackedTags.all.withIndex().associate { it.value to it.index }
        val target = IntArray(names.size) { position[names[it]] ?: -1 }
        val stored = names.toHashSet()
        val missing = TrackedTags.all.any { it !in stored }
        val count = TrackedTags.all.size
        repeat(input.readInt()) {
            val key = input.readUTF()
            val tags = FloatArray(count)
            for (i in names.indices) {
                val v = input.readFloat()
                if (target[i] >= 0) tags[target[i]] = v
            }
            val frames = input.readInt()
            val crops = input.readBoolean()
            val dHash = input.readLong()
            val sha = input.readUTF().ifEmpty { null }
            // Con etiquetas nuevas que la imagen no tiene medidas, se la vuelve a analizar, pero
            // solo si ya mostraba algún indicio de un personaje: así una actualización que agrega
            // etiquetas no obliga a repasar toda la galería.
            val recheck = missing && frames > 0 && TrackedTags.worthRecheck { tag ->
                position[tag]?.takeIf { tag in stored }?.let { tags[it] }
            }
            map[key] = Entry(tags, if (recheck) 0 else frames, crops && !recheck, dHash, sha)
        }
    }

    private companion object {
        const val VERSION = 5 // 5: nombres de etiquetas en la cabecera
    }
}
