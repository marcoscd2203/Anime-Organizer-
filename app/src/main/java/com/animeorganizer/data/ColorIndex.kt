package com.animeorganizer.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Huellas de color de las imágenes ([com.animeorganizer.scan.ColorFilter.signature]): 13 bytes
 * por imagen. Con esto, buscar un personaje nuevo descarta al instante las imágenes que no
 * tienen su color de pelo, sin volver a abrirlas.
 */
class ColorIndex(dir: File) {
    private val file = File(dir, "color_index.bin")
    private val entries = ConcurrentHashMap<String, ByteArray>()
    private val saveLock = Any()

    @Volatile
    private var dirty = false

    operator fun get(key: String): ByteArray? = entries[key]

    fun put(key: String, signature: ByteArray) {
        entries[key] = signature
        dirty = true
    }

    /** Quita las imágenes que ya no están en la galería. */
    fun retain(keys: Set<String>) {
        if (entries.keys.retainAll(keys)) dirty = true
    }

    fun clear() {
        entries.clear()
        dirty = false
        file.delete()
    }

    fun load() {
        entries.clear()
        if (!file.exists()) return
        runCatching {
            DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16)).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != VERSION) return
                val size = input.readUnsignedByte()
                repeat(input.readInt()) {
                    val key = input.readUTF()
                    val bytes = ByteArray(size)
                    input.readFully(bytes)
                    entries[key] = bytes
                }
            }
        }.onFailure { entries.clear() }
    }

    /** Guarda en disco (solo si cambió), a un temporal que después se renombra. */
    fun save() = synchronized(saveLock) {
        if (!dirty) return@synchronized
        dirty = false
        val tmp = File(file.parentFile, file.name + ".tmp")
        runCatching {
            DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { out ->
                val snapshot = entries.entries.filter { it.value.size == SIZE }
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeByte(SIZE)
                out.writeInt(snapshot.size)
                for ((key, bytes) in snapshot) {
                    out.writeUTF(key)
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

    private companion object {
        const val MAGIC = 0x41_4F_43_49 // "AOCI"
        const val VERSION = 1
        const val SIZE = com.animeorganizer.scan.ColorFilter.SIZE
    }
}
