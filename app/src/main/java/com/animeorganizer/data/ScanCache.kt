package com.animeorganizer.data

import android.content.Context
import com.animeorganizer.ml.TrackedTags
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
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
        if (!file.exists()) return map
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != VERSION) return map
                if (input.readUTF() != TrackedTags.signature) return map
                val tagCount = TrackedTags.all.size
                repeat(input.readInt()) {
                    val key = input.readUTF()
                    val tags = FloatArray(tagCount) { input.readFloat() }
                    val frames = input.readInt()
                    val crops = input.readBoolean()
                    val dHash = input.readLong()
                    val sha = input.readUTF().ifEmpty { null }
                    map[key] = Entry(tags, frames, crops, dHash, sha)
                }
            }
        } catch (e: Exception) {
            map.clear() // Archivo dañado: se empieza de cero.
        }
        return map
    }

    fun save(map: Map<String, Entry>) {
        try {
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(VERSION)
                out.writeUTF(TrackedTags.signature)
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
            file.delete()
            tmp.renameTo(file)
        } catch (e: Exception) {
            tmp.delete()
        }
    }

    fun clear() {
        file.delete()
        tmp.delete()
    }

    private companion object {
        const val VERSION = 4 // 4: clave por nombre + tamaño + fecha
    }
}
