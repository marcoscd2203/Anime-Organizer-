package com.animeorganizer.data

import android.content.Context
import com.animeorganizer.ml.TrackedTags
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Memoria de escaneo: guarda lo que el modelo vio en cada imagen. Así, al volver
 * a escanear solo se analizan las imágenes nuevas o modificadas, y cambiar la
 * sensibilidad no obliga a repetir el análisis.
 */
class ScanCache(context: Context) {

    class Entry(
        val tags: FloatArray,
        /** 0 = no se analizó con el modelo (solo huellas de duplicados). */
        val frames: Int,
        val cropsDone: Boolean,
        val dHash: Long,
        val sha: String?,
    )

    private val file = File(context.filesDir, "scan_cache.bin")
    private val tmp = File(context.filesDir, "scan_cache.tmp")

    fun load(): MutableMap<String, Entry> {
        val map = HashMap<String, Entry>()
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
        const val VERSION = 3 // cambia con el modelo comprimido
    }
}
