package com.animeorganizer.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

/**
 * Copia de la memoria de escaneo en Descargas/Anime Organizer. Sobrevive aunque se
 * desinstale la app: al reinstalarla se restaura desde Ajustes → Memoria de escaneo.
 */
class MemoryBackup(private val context: Context) {
    private val prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)

    /** Fecha de la última copia (0 si nunca se hizo). */
    val lastBackup: Long get() = prefs.getLong("time", 0)

    fun save(cache: ScanCache, map: Map<String, ScanCache.Entry>): Boolean = runCatching {
        val resolver = context.contentResolver
        // Se reescribe la misma copia; si se borró (o es de una instalación anterior), se crea otra.
        val existing = prefs.getString("uri", null)?.let(Uri::parse)
        val written = existing != null && runCatching {
            resolver.openOutputStream(existing, "wt")!!.use { cache.export(map, it) }
        }.isSuccess
        if (!written) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Anime Organizer")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            resolver.openOutputStream(uri, "wt")!!.use { cache.export(map, it) }
            prefs.edit().putString("uri", uri.toString()).apply()
        }
        prefs.edit().putLong("time", System.currentTimeMillis()).apply()
    }.isSuccess

    companion object {
        const val FILE_NAME = "memoria-de-escaneo.aomem"
    }
}
